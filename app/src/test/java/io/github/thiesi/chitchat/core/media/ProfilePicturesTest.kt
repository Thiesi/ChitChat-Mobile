package io.github.thiesi.chitchat.core.media

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/** Pictures beside names: asked for once when their place shows, quiet about failures, and gone with the session. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePicturesTest {
    private val session = MutableStateFlow(SessionState(phase = SessionPhase.AUTHENTICATED, generation = 1,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
    private val network = MutableStateFlow(NetworkState(online = true, metered = false))
    private val source = Source()
    private var clock = 0L

    private fun TestScope.store() = ProfilePictures(backgroundScope, session, network, source, { Picture(it[0].toInt()) }, { clock }, { 0L })
        .also { testScheduler.runCurrent() }
    /** Decoding is on another dispatcher, so wait for its result rather than for the test's clock. */
    private suspend fun ProfilePictures.settled(userId: Long) {
        withRealTime { while (picture(userId).value == null) Thread.sleep(1) }
    }
    private suspend fun withRealTime(block: () -> Unit) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        kotlinx.coroutines.withTimeout(5_000) { kotlinx.coroutines.runInterruptible(block = block) }
    }

    @Test fun aPictureIsAskedForOnceHoweverOftenItShows() = runTest {
        source.reply = PictureReply.Found(byteArrayOf(3), "\"a\"")
        val store = store()
        repeat(4) { store.shown(8) }
        testScheduler.runCurrent()
        assertEquals(listOf(8L to null), source.calls)
    }

    @Test fun nobodyWithoutAPictureIsAskedAboutAgainSoon() = runTest {
        val store = store()
        store.shown(8); testScheduler.runCurrent(); store.hidden(8)
        store.shown(8); testScheduler.runCurrent()
        assertEquals(1, source.calls.size)
        store.hidden(8); clock = ProfilePictures.FRESH_MILLIS
        store.shown(8); testScheduler.runCurrent()
        assertEquals(2, source.calls.size)
    }

    @Test fun aFailureIsQuietAndWaits() = runTest {
        source.failure = ApiFailure(FailureKind.NETWORK)
        val store = store()
        store.shown(8); testScheduler.runCurrent(); store.hidden(8); store.shown(8); testScheduler.runCurrent()
        assertEquals(1, source.calls.size)
        store.hidden(8); clock = ProfilePictures.RETRY_MILLIS; store.shown(8); testScheduler.runCurrent()
        assertEquals(2, source.calls.size)
    }

    @Test fun aBusyServerPausesEveryPictureForAsLongAsItSays() = runTest {
        source.hold = CompletableDeferred(); source.failure = ApiFailure(FailureKind.HTTP, 503, retryAfterSeconds = 90)
        val store = store()
        store.shown(8); store.shown(9); testScheduler.runCurrent()
        assertEquals(listOf(8L, 9L), source.calls.map { it.first })
        source.hold!!.complete(Unit); testScheduler.runCurrent()
        clock = 89_999; store.shown(10); store.shown(9); testScheduler.runCurrent()
        assertEquals("Nothing is asked for before the wait is over", 2, source.calls.size)
        clock = 90_000; source.failure = null; store.shown(9); testScheduler.runCurrent()
        assertEquals(listOf(8L, 9L, 9L), source.calls.map { it.first })
    }

    @Test fun nothingStartsOfflineOrWhileTheSessionRefreshesAndItCatchesUpAfterwards() = runTest {
        network.value = NetworkState(online = false, metered = false)
        val store = store()
        store.shown(8); testScheduler.runCurrent()
        assertEquals(0, source.calls.size)
        session.value = session.value.copy(busy = true); network.value = NetworkState(online = true, metered = true); testScheduler.runCurrent()
        assertEquals(0, source.calls.size)
        session.value = session.value.copy(busy = false); testScheduler.runCurrent()
        assertEquals(1, source.calls.size)
    }

    @Test fun anotherSignInAsksAgainAndOldAnswersAreDropped() = runTest {
        source.hold = CompletableDeferred()
        val store = store()
        store.shown(8); testScheduler.runCurrent()
        session.value = session.value.copy(generation = 2); testScheduler.runCurrent()
        assertEquals("What's on screen is asked for in the new session", listOf(8L to null, 8L to null), source.calls)
        session.value = SessionState(); testScheduler.runCurrent()
        source.reply = PictureReply.Found(byteArrayOf(3), null); source.hold!!.complete(Unit); testScheduler.runCurrent()
        assertNull(store.picture(8).value)
    }

    @Test fun aProfileThatWasJustReadDecides() = runTest {
        source.reply = PictureReply.Found(byteArrayOf(3), "\"a\"")
        val store = store()
        store.shown(8); testScheduler.runCurrent(); store.settled(8)
        store.known(8, null)
        assertNull(store.picture(8).value)
        store.known(8, 2); testScheduler.runCurrent()
        assertEquals(2, source.calls.size)
        store.known(8, 2); testScheduler.runCurrent()
        assertEquals("The same version again changes nothing", 2, source.calls.size)
    }

    @Test fun theServersAnswersAreReadAsTheyAre() = runTest {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        val clients = mutableListOf<SessionHttp>()
        val sessions = SessionRepository(Vault()) { SessionHttp(it, client).also(clients::add) }
        fun json(body: String, status: Int = 200, cookie: String? = null) = MockResponse.Builder().code(status)
            .addHeader("Content-Type", "application/json").body(body).apply { cookie?.let { addHeader("Set-Cookie", it) } }.build()
        fun file(bytes: ByteArray, type: String) = MockResponse.Builder().code(200).addHeader("Content-Type", type)
            .addHeader("ETag", "\"v1\"").body(Buffer().write(bytes)).build()
        fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        try {
            server.enqueue(json("""{"csrf_token":"${"a".repeat(64)}","user":null,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}}""",
                cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
            sessions.connect((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address); take()
            server.enqueue(json("""{"csrf_token":"${"b".repeat(64)}","user":{"id":7,"username":"Viewer","roles":["member"],"session_version":1,"guest":false},"mfa_required":false}""",
                cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
            sessions.signIn("Viewer", "fixture-password"); take()
            val state = sessions.state.value
            val pictures = SessionProfilePictures(sessions)

            server.enqueue(file(byteArrayOf(1, 2, 3), "image/webp"))
            val found = pictures.load(8, state, null) as PictureReply.Found
            assertArrayEquals(byteArrayOf(1, 2, 3), found.bytes); assertEquals("\"v1\"", found.etag)
            take().let { assertEquals("/api/v1/avatars/show.php?user_id=8", it.target); assertNull(it.headers["If-None-Match"]) }

            server.enqueue(MockResponse.Builder().code(304).build())
            assertEquals(PictureReply.NotModified, pictures.load(8, state, "\"v1\""))
            assertEquals("\"v1\"", take().headers["If-None-Match"])

            server.enqueue(MockResponse.Builder().code(404).build()) // The server sends no body with it.
            assertEquals(PictureReply.None, pictures.load(9, state, null)); take()

            for (bad in listOf(file(ByteArray(ProfilePictures.MAX_BYTES.toInt() + 1), "image/webp"), file(byteArrayOf(1), "text/html"))) {
                server.enqueue(bad)
                assertEquals(FailureKind.INCOMPATIBLE, failure { pictures.load(8, state, null) }.kind); take()
            }

            val own = io.github.thiesi.chitchat.feature.picture.SessionOwnPicture(sessions)
            server.enqueue(json("""{"avatar":{"has_avatar":true,"avatar_version":6}}"""))
            assertEquals(6L, own.upload(state, byteArrayOf(9, 9)))
            take().let { sent ->
                assertEquals("/api/v1/account/avatar/upload.php", sent.target); assertEquals("POST", sent.method)
                assertEquals("b".repeat(64), sent.headers["X-CSRF-Token"])
                val body = checkNotNull(sent.body).utf8()
                assertTrue(body, body.contains("name=\"avatar\"; filename=\"picture.jpg\"") && body.contains("image/jpeg"))
            }
            server.enqueue(json("""{"status":"removed"}"""))
            own.remove(state)
            take().let { sent -> assertEquals("/api/v1/account/avatar/remove.php", sent.target); assertEquals("{}", sent.body?.utf8()) }

            // The upload's own wait stays with the upload.
            server.enqueue(json("""{"error":{"code":"rate_limited","message":"x","retry_after_seconds":30}}""", 429))
            assertEquals(429, failure { own.upload(state, byteArrayOf(1)) }.status); take()
            assertEquals("The rest of the app isn't held up", 0L, sessions.state.value.retryAtMillis)
            // A busy proxy in front of the server: the pictures wait, the rest of the app doesn't.
            for (busy in listOf(429, 503)) {
                server.enqueue(MockResponse.Builder().code(busy).addHeader("Content-Type", "text/html").addHeader("Retry-After", "30").body("busy").build())
                failure { pictures.load(8, state, null) }.let { assertEquals(busy, it.status); assertEquals(30L, it.retryAfterSeconds) }; take()
                sessions.state.value.let { assertEquals(0L, it.retryAtMillis); assertNull(it.error); assertFalse(it.refreshRequired) }
            }

            // Last, because a redirect ends the session, as it does everywhere in the app.
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://elsewhere.example/").build())
            assertEquals("Never followed", FailureKind.REDIRECT, failure { pictures.load(8, state, null) }.kind)
        } finally { clients.forEach(SessionHttp::close); server.close() }
    }

    private suspend fun failure(block: suspend () -> Unit): ApiFailure =
        try { block(); throw AssertionError("Nothing failed") } catch (failure: ApiFailure) { failure }

    private class Source : ProfilePictureSource {
        val calls = mutableListOf<Pair<Long, String?>>()
        var reply: PictureReply = PictureReply.None
        var failure: ApiFailure? = null
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun load(userId: Long, expected: SessionState, ifNoneMatch: String?): PictureReply {
            calls += userId to ifNoneMatch; hold?.await(); failure?.let { throw it }; return reply
        }
    }

    private class Picture(val id: Int) : ImageBitmap {
        override val colorSpace = ColorSpaces.Srgb
        override val config = ImageBitmapConfig.Argb8888
        override val hasAlpha = false
        override val height = 1
        override val width = 1
        override fun prepareToDraw() = Unit
        override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit
    }

    private class Vault : SessionVault {
        private var saved: SavedSession? = null
        override suspend fun read() = saved
        override suspend fun save(session: SavedSession) { saved = session }
        override suspend fun clear() { saved = null }
    }
}
