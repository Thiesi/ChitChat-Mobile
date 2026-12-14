package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.feature.auth.registrationRefusalPlace
import io.github.thiesi.chitchat.core.media.AttachmentUpload
import io.github.thiesi.chitchat.core.media.PreparedAttachmentPayload
import io.github.thiesi.chitchat.core.media.AttachmentMemoryBudget
import io.github.thiesi.chitchat.core.media.AttachmentPreparation
import io.github.thiesi.chitchat.core.media.AttachmentPhotoPrivacy
import io.github.thiesi.chitchat.core.media.RetainedAttachmentPreparation
import io.github.thiesi.chitchat.core.media.SessionAttachmentRepository

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.realtime.RealtimeSignal
import io.github.thiesi.chitchat.core.realtime.SessionRealtimeRepository

import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SessionRepositoryTest {
    private val vault = MemoryVault()
    private val clock = TestClock()
    private val apis = mutableListOf<SessionHttp>()
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var serverTls: HandshakeCertificates
    private lateinit var sessions: SessionRepository
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val user = """{"id":7,"username":"Alice","roles":["member"],"session_version":2,"guest":false}"""

    @Before fun setUp() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory()); start() }
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        sessions = repository()
    }
    @After fun tearDown() { apis.forEach(SessionHttp::close); server.close() }
    /** Monotonic milliseconds for #323's rate gates, moved by hand. */
    private var elapsedNow = 1_000_000L
    private fun repository(push: PushTeardown = PushTeardown.NONE) =
        SessionRepository(vault, clock, push, elapsed = { elapsedNow }) { SessionHttp(it, client).also(apis::add) }
    private fun address() = (ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address
    private fun json(body: String, status: Int = 200, cookie: String? = null) = MockResponse.Builder()
        .code(status).body(body).addHeader("Content-Type", "application/json")
        .apply { cookie?.let { addHeader("Set-Cookie", it) } }.build()
    private fun bootstrapBody(user: String = "null", csrf: String = a) =
        """{"csrf_token":"$csrf","user":$user,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":true,"sign_in_providers":[],"lockdown":{"enabled":false}}"""
    private val attachmentPolicy = """{"max_bytes":17,"allowed_mime_types":["image/png"],"previewable_mime_types":["image/png"]}"""
    private fun attachmentBootstrap(person: String = user, policy: String = attachmentPolicy) =
        bootstrapBody(person).dropLast(1) + """, "attachments":$policy}"""
    private fun signedIn() = json("""{"csrf_token":"$b","user":$user,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/")
    private fun error(code: String, status: Int) = json("""{"error":{"code":"$code","message":"fixture failure"}}""", status)
    private suspend fun anonymous() {
        server.enqueue(json(bootstrapBody(), cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address())
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        server.takeRequest(5, TimeUnit.SECONDS)
    }
    private suspend fun login() {
        anonymous()
        server.enqueue(signedIn())
        sessions.signIn("Alice", "fixture-password")
        server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    private suspend fun directUploadReady() {
        login()
        val privacy = """{"direct_messages":{"end_to_end_encrypted":false,"admin_inspection_enabled":false,"admin_inspection_role":"admin","retention":"permanently","retention_days":0},"message_revisions":{"admin_review_enabled":false,"admin_review_role":"admin","reason_required":true,"audit_each_review":true,"participant_notification":true}}"""
        server.enqueue(json(bootstrapBody(user, b).dropLast(1) + """, "privacy":$privacy}"""))
        sessions.refresh()
        assertEquals("GET", server.takeRequest(5, TimeUnit.SECONDS)?.method)
        assertNotNull(sessions.state.value.privacy)
    }

    @Test fun anOutdatedServerKeepsTheSessionButStartsNothingNewUntilCheckAgain() = runTest {
        login()
        server.enqueue(json(bootstrapBody(user, b).replace("\"version\":\"3.10.0\"", "\"version\":\"3.9.0\"")))
        sessions.refresh(); server.takeRequest()
        assertTrue(sessions.state.value.updateRequired); assertEquals("3.9.0", sessions.state.value.reportedVersion)
        assertEquals("The session stays signed in", SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        val before = server.requestCount
        assertEquals("P-182: no new access", FailureKind.INCOMPATIBLE,
            (runCatching { sessions.openAccess() }.exceptionOrNull() as ApiFailure).kind)
        assertEquals("Nothing reached the server", before, server.requestCount)
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest() // Check again: one explicit GET.
        assertFalse(sessions.state.value.updateRequired); assertEquals("3.10.0", sessions.state.value.reportedVersion)
        sessions.openAccess()
    }

    @Test fun anAnonymousServerWithoutCapabilitiesNeedsTheUpdateAtSetup() = runTest {
        server.enqueue(json("""{"csrf_token":"$a","user":null,"registration_enabled":true,"sign_in_providers":[],"lockdown":{"enabled":false}}"""))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertTrue("No capabilities.schema_version: older than 3.3.0", sessions.state.value.updateRequired)
        assertNull(sessions.state.value.reportedVersion)
    }

    @Test fun onlyASuccessfulBootstrapMovesTheSequenceAndOnlyByOne() = runTest {
        login()
        val start = sessions.state.value.bootstrapSequence
        server.enqueue(json(bootstrapBody(user))); sessions.refresh(); server.takeRequest()
        assertEquals(start + 1, sessions.state.value.bootstrapSequence)
        server.enqueue(json("{}", 503)); sessions.refresh(); server.takeRequest()
        assertEquals("A failed revalidation never counts", start + 1, sessions.state.value.bootstrapSequence)
    }

    @Test fun attachmentPolicyRefreshReplacesRatherThanRetainsMissingOrNullFacts() = runTest {
        login()
        val before = server.requestCount
        server.enqueue(json(attachmentBootstrap())); sessions.refresh(); server.takeRequest()
        assertEquals(17L, (sessions.state.value.attachmentPolicy as
            io.github.thiesi.chitchat.core.media.AttachmentPolicy.Known).maxBytes)
        server.enqueue(json(attachmentBootstrap(policy = attachmentPolicy.replace(":17", ":0"))))
        sessions.refresh(); server.takeRequest()
        assertEquals(0L, (sessions.state.value.attachmentPolicy as
            io.github.thiesi.chitchat.core.media.AttachmentPolicy.Known).maxBytes)
        server.enqueue(json(bootstrapBody(user))); sessions.refresh(); server.takeRequest()
        assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Unknown, sessions.state.value.attachmentPolicy)
        server.enqueue(json(attachmentBootstrap(policy = "null"))); sessions.refresh(); server.takeRequest()
        assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Unavailable, sessions.state.value.attachmentPolicy)
        assertEquals(before + 4, server.requestCount) // No policy-specific request or replay.
    }

    // #496 (upload-trust.md): uploads_allowed is read from every bootstrap; only exactly true allows.
    private fun uploadsBody(value: String?, version: String = "3.24.0") =
        attachmentBootstrap().replace("\"3.10.0\"", "\"$version\"").dropLast(1) + (if (value == null) "}" else """, "uploads_allowed":$value}""")

    @Test fun uploadsAllowedFollowsEachBootstrapAndOnlyExactlyTrueAllows() = runTest {
        login()
        for ((reply, allowed) in listOf(uploadsBody("true") to true, uploadsBody("false") to false, uploadsBody("null") to false,
                uploadsBody("\"true\"") to false, uploadsBody(null) to false, uploadsBody(null, "3.23.9") to true,
                uploadsBody("false", "3.23.9") to false, uploadsBody("true") to true)) {
            server.enqueue(json(reply)); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals(reply, allowed, sessions.state.value.uploadsAllowed)
            assertFalse(sessions.state.value.updateRequired)
        }
    }

    @Test fun uploadsAreUnreadBeforeTheMembersSessionLoads() = runTest {
        login() // Its anonymous bootstrap read null (signed out), and the sign-in doesn't fill it in.
        assertNull("A sign-in whose session hasn't loaded: not read", sessions.state.value.uploadsAllowed)
        server.enqueue(json(uploadsBody("false"))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(false, sessions.state.value.uploadsAllowed)
    }

    @Test fun theServersUploadTrustRefusalClearsUploadsAndTheNextUploadIsRefusedBeforeAnyRequest() = runTest {
        login()
        server.enqueue(json(uploadsBody("true"))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(true, sessions.state.value.uploadsAllowed)
        val uploads = SessionAttachmentRepository(sessions)
        val (_, ready, retained) = retainedUploadFixture()
        try {
            server.enqueue(error("forbidden", 403))
            val other = runCatching { uploads.room(sessions.state.value, 42, retained, ready, "") }.exceptionOrNull() as ApiFailure
            assertEquals("forbidden", other.code); server.takeRequest(5, TimeUnit.SECONDS)
            withContext(Dispatchers.Default) { settled() }
            assertEquals("Another 403 leaves uploads as they were", true, sessions.state.value.uploadsAllowed)
            server.enqueue(error("upload_trust_required", 403))
            val refused = runCatching { uploads.room(sessions.state.value, 42, retained, ready, "") }.exceptionOrNull() as ApiFailure
            assertTrue(refused.isUploadTrustRefusal()); server.takeRequest(5, TimeUnit.SECONDS)
            withContext(Dispatchers.Default) { repeat(200) { if (sessions.state.value.uploadsAllowed != false) { kotlinx.coroutines.yield(); Thread.sleep(5) } } }
            assertEquals("The server's refusal is what a re-read would say", false, sessions.state.value.uploadsAllowed)
            assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
            assertFalse(sessions.state.value.refreshRequired)
            val before = server.requestCount
            val local = runCatching { uploads.room(sessions.state.value, 42, retained, ready, "") }.exceptionOrNull() as ApiFailure
            assertEquals(LocalRefusal.UPLOADS_NOT_ALLOWED, local.code); assertNull(local.status)
            assertEquals("Refused before any request", before, server.requestCount)
            server.enqueue(json(uploadsBody("true"))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals("A re-read that allows it again", true, sessions.state.value.uploadsAllowed)
        } finally { retained.close() }
    }

    @Test fun invalidPolicyReplacesKnownFactsWithoutBlockingTheAuthenticatedSession() = runTest {
        login()
        server.enqueue(json(attachmentBootstrap())); sessions.refresh(); server.takeRequest()
        assertTrue(sessions.state.value.attachmentPolicy is io.github.thiesi.chitchat.core.media.AttachmentPolicy.Known)
        val before = server.requestCount
        server.enqueue(json(attachmentBootstrap(policy = """{"max_bytes":"private-invalid-setting"}""")))
        sessions.refresh(); server.takeRequest()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertNotNull(sessions.state.value.user)
        assertFalse(sessions.state.value.busy)
        assertNull(sessions.state.value.error)
        assertFalse(sessions.state.value.refreshRequired)
        assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Invalid, sessions.state.value.attachmentPolicy)
        assertEquals(before + 1, server.requestCount)
        server.enqueue(json(attachmentBootstrap())); sessions.refresh(); server.takeRequest()
        assertTrue(sessions.state.value.attachmentPolicy is io.github.thiesi.chitchat.core.media.AttachmentPolicy.Known)
    }

    @Test fun anonymousAndGuestBootstrapCannotPublishMemberUploadPolicy() = runTest {
        for (person in listOf("null", user.replace("\"guest\":false", "\"guest\":true"))) {
            server.enqueue(json(attachmentBootstrap(person)))
            sessions.connect(address()); server.takeRequest()
            assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Unavailable, sessions.state.value.attachmentPolicy)
            sessions.connect(null)
        }
    }

    @Test fun delayedAttachmentBootstrapCannotRepopulateARetiredSession() = runTest {
        login()
        server.enqueue(json(attachmentBootstrap())); sessions.refresh(); server.takeRequest()
        assertTrue(sessions.state.value.attachmentPolicy is io.github.thiesi.chitchat.core.media.AttachmentPolicy.Known)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body(attachmentBootstrap()).bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val pending = async { runCatching { sessions.refresh() } }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Unknown, sessions.state.value.attachmentPolicy)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        pending.await()
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertSame(io.github.thiesi.chitchat.core.media.AttachmentPolicy.Unknown, sessions.state.value.attachmentPolicy)
        assertNull(vault.saved)
    }

    private fun sse(body: String) = MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
        .body(body).build()
    private fun event(id: Int = 41, type: String = "rooms_changed", payload: String = "[]") =
        "id: $id\nevent: $type\ndata: " +
            """{"id":$id,"type":"$type","room_id":null,"actor_user_id":7,"payload":$payload,"created_at":"2026-07-17 08:00:00+00"}""" + "\n\n"

    @Test fun persistentRealtimeLogoutRetiresTheCurrentSessionAndVault() = runTest {
        login()
        server.enqueue(sse(event(type = "forced_logout", payload = """{"session_version":3,"reason":"Private fixture"}""")))
        try { SessionRealtimeRepository(sessions).stream(0) {}; error("Expected cancellation") }
        catch (_: CancellationException) { }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase); assertNull(vault.saved)
        assertNull(sessions.state.value.user); assertNull(sessions.state.value.chatPolicy)
    }
    @Test fun unnumberedLogoutAfterNumberedEventAlsoClearsTheSession() = runTest {
        login()
        server.enqueue(sse(event() + "event: forced_logout\ndata: {\"reason\":\"session_invalidated\"}\n\n"))
        val seen = mutableListOf<Long>()
        try {
            SessionRealtimeRepository(sessions).stream(0) { if (it is RealtimeSignal.Event) seen.add(it.value.id) }
            error("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(listOf(41L), seen); assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
    }
    /** #431: removing this phone under signed-in sessions on the web (v3.22.1's session_revoked) signs it out. */
    @Test fun aRevokedSessionsUnnumberedLogoutClearsTheSession() = runTest {
        login()
        server.enqueue(sse("event: forced_logout\ndata: {\"reason\":\"session_revoked\"}\n\n"))
        try { SessionRealtimeRepository(sessions).stream(0) {}; error("Expected cancellation") }
        catch (_: CancellationException) { }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase); assertNull(vault.saved)
        assertEquals("It says who did it, as a 401 would", "session_revoked", sessions.state.value.error?.code)
    }
    /** #431 (a): a persistent logout with a malformed version is skipped, not a sign-out. A real revocation still ends the
     * session through the next stream connection's 401 (realtimeHttp401UsesTheExistingGlobalInvalidationPath). */
    @Test fun aPersistentLogoutWithAMalformedVersionIsSkippedNotASignOut() = runTest {
        login()
        val generation = sessions.state.value.generation
        server.enqueue(sse(event(type = "forced_logout", payload = """{"session_version":"3"}""") + event(42)))
        val seen = mutableListOf<RealtimeSignal>()
        SessionRealtimeRepository(sessions).stream(0) { if (it != RealtimeSignal.Opened) seen.add(it) }
        assertEquals(41L, (seen[0] as RealtimeSignal.Skipped).position); assertEquals(42L, (seen[1] as RealtimeSignal.Event).value.id)
        assertEquals(generation, sessions.state.value.generation)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase); assertNotNull(vault.saved)
    }
    @Test fun retainedLogoutForAnOlderVersionDoesNotUndoFreshSignIn() = runTest {
        login()
        val generation = sessions.state.value.generation
        server.enqueue(sse(event(type = "forced_logout", payload = """{"session_version":2}""")))
        val seen = mutableListOf<Long>()
        SessionRealtimeRepository(sessions).stream(0) { if (it is RealtimeSignal.Event) seen.add(it.value.id) }
        assertEquals(listOf(41L), seen); assertEquals(generation, sessions.state.value.generation)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase); assertNotNull(vault.saved)
    }
    @Test fun realtimeHttp401UsesTheExistingGlobalInvalidationPath() = runTest {
        login(); server.enqueue(error("authentication_required", 401))
        try { SessionRealtimeRepository(sessions).stream(0) {}; error("Expected failure") }
        catch (failure: ApiFailure) { assertEquals(401, failure.status) }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase); assertNull(vault.saved)
    }
    @Test fun logoutCancelsAnOpenStreamBeforeDelayedPrivateEventsCanRepopulateState() = runTest {
        login()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
            .body(event()).bodyDelay(300, TimeUnit.MILLISECONDS).build())
        val opened = CompletableDeferred<Unit>()
        val seen = mutableListOf<Long>()
        val stream = async {
            try { SessionRealtimeRepository(sessions).stream(0) {
                if (it == RealtimeSignal.Opened) opened.complete(Unit)
                if (it is RealtimeSignal.Event) seen.add(it.value.id)
            } } catch (_: CancellationException) { }
        }
        opened.await()
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut(); stream.await()
        assertTrue(seen.isEmpty()); assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(sessions.state.value.user); assertNull(vault.saved)
    }
    @Test fun failedConsumerDoesNotInventACursorOrAcknowledgeLaterEvents() = runTest {
        login()
        val realtime = SessionRealtimeRepository(sessions)
        server.enqueue(sse(event() + event(99)))
        val seen = mutableListOf<Long>()
        try { realtime.stream(0) {
            if (it is RealtimeSignal.Event) { seen.add(it.value.id); throw ApiFailure(FailureKind.INCOMPATIBLE) }
        }; error("Expected failure") } catch (_: ApiFailure) { }
        assertEquals(listOf(41L), seen)
        server.enqueue(sse(event()))
        realtime.stream(0) { if (it is RealtimeSignal.Event) seen.add(it.value.id) }
        assertEquals(listOf(41L, 41L), seen); assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun anonymousCookiesAreNotSaved() = runTest {
        anonymous()
        assertNull(vault.saved)
        assertNull(sessions.state.value.user)
    }

    @Test fun logoutUsesRotatedCookiesAndCsrfThenClearsLocally() = runTest {
        login()
        assertNotNull(vault.saved)
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut()
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("SITE=auth", request.headers["Cookie"])
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
        assertNull(sessions.state.value.user)
        assertFalse(sessions.state.value.logoutUnconfirmed)
    }

    /** #437: only a session the app finds gone has expired; one the server ends on purpose, or a sign-out, is over for push too. */
    @Test fun pushLearnsWhetherTheSessionExpiredOrWasEnded() = runTest {
        val calls = mutableListOf<String>()
        val push = object : PushTeardown {
            override fun retire(origin: String?, userId: Long?): Long? { calls += "over:$userId"; return null }
            override fun expired(origin: String, userId: Long?) { calls += "expired:$userId" }
            override fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?) {}
        }
        sessions = repository(push); login()
        server.enqueue(json(bootstrapBody("null", a))); sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertEquals(listOf("expired:7"), calls)
        calls.clear(); sessions = repository(push); login()
        assertTrue(sessions.invalidateFromRealtime(sessions.openAccess()))
        assertEquals(listOf("over:7"), calls)
        calls.clear(); sessions = repository(push); login()
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertEquals(listOf("over:7"), calls)
    }

    private class RecordingTeardown(private val id: Long?, private val vault: MemoryVault) : PushTeardown {
        val calls = mutableListOf<Pair<String?, Long?>>()
        val savedSessionAtCall = mutableListOf<Boolean>()
        var fail = false
        override fun retire(origin: String?, userId: Long?): Long? {
            calls += origin to userId
            savedSessionAtCall += vault.saved != null
            if (fail) throw IllegalStateException("fixture")
            return id
        }
        override fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?) {}
    }

    private fun drain() = generateSequence { server.takeRequest(500, TimeUnit.MILLISECONDS) }.toList()

    @Test fun signOutWipesPushLocallyAndRevokesWithTheRetiringCredentials() = runTest {
        val push = RecordingTeardown(5, vault)
        sessions = repository(push)
        login()
        drain()
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest) = when (request.url.encodedPath) {
                "/api/v1/push/revoke-device.php" -> json("""{"devices":[]}""")
                else -> json("""{"status":"logged_out"}""")
            }
        }
        sessions.signOut()
        assertEquals(listOf<Pair<String?, Long?>>(address().value to 7L), push.calls)
        assertEquals("Push cleanup runs before the saved session is cleared", listOf(true), push.savedSessionAtCall)
        val requests = drain().associateBy { it.url.encodedPath }
        val revoke = requests.getValue("/api/v1/push/revoke-device.php")
        assertEquals("""{"id":5}""", revoke.body!!.utf8())
        assertEquals("SITE=auth", revoke.headers["Cookie"])
        assertEquals(b, revoke.headers["X-CSRF-Token"])
        assertTrue("/api/v1/logout.php" in requests)
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertFalse(sessions.state.value.logoutUnconfirmed)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun aFailedLogoutNeverCancelsTheExplicitRevoke() = runTest {
        val push = RecordingTeardown(5, vault)
        sessions = repository(push)
        login()
        drain()
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest) = when (request.url.encodedPath) {
                "/api/v1/push/revoke-device.php" -> MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                    .body("""{"devices":[]}""").headersDelay(400, TimeUnit.MILLISECONDS).build()
                else -> error("server_error", 500)
            }
        }
        val started = System.nanoTime()
        sessions.signOut()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("Sign-out must wait for the revoke reply after logout failed (took ${elapsedMs}ms)", elapsedMs >= 350)
        assertTrue(sessions.state.value.logoutUnconfirmed)
        assertFalse(sessions.state.value.busy)
        assertEquals(setOf("/api/v1/push/revoke-device.php", "/api/v1/logout.php"), drain().map { it.url.encodedPath }.toSet())
    }

    @Test fun offlineSignOutStillCompletesPushCleanupLocally() = runTest {
        val push = RecordingTeardown(5, vault)
        sessions = repository(push)
        login()
        server.close()
        sessions.signOut()
        assertEquals(1, push.calls.size)
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertTrue(sessions.state.value.logoutUnconfirmed)
        assertFalse(sessions.state.value.busy)
        assertNull(vault.saved)
    }

    @Test fun failingPushCleanupNeverBlocksSignOut() = runTest {
        val push = RecordingTeardown(5, vault).apply { fail = true }
        sessions = repository(push)
        login()
        drain()
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut()
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
        assertEquals("No registration id, so no revoke", listOf("/api/v1/logout.php"), drain().map { it.url.encodedPath })
    }

    @Test fun endedSessionRetiresPushLocallyWithoutAnyRequest() = runTest {
        val push = RecordingTeardown(5, vault)
        sessions = repository(push)
        login()
        drain()
        server.enqueue(json(bootstrapBody("null", c)))
        sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertEquals(listOf<Pair<String?, Long?>>(address().value to 7L), push.calls)
        assertEquals(listOf("/api/v1/session.php"), drain().map { it.url.encodedPath })
    }

    @Test fun coldRestoreRevalidatesBeforeShowingAnAccount() = runTest {
        login()
        apis.forEach(SessionHttp::close)
        val restored = repository()
        assertNull(restored.state.value.user)
        server.enqueue(json(bootstrapBody(user, c)))
        restored.connect(address())
        assertEquals("SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        assertEquals(7L, restored.state.value.user!!.id)
        assertEquals(SessionPhase.AUTHENTICATED, restored.state.value.phase)
    }

    @Test fun expiredCredentialsAreNotSent() = runTest {
        vault.saved = SavedSession(address().value, 7, listOf("SITE=old; Secure; HttpOnly; Path=/"),
            clock.millis() - 31L * 86_400_000, clock.millis())
        server.enqueue(json(bootstrapBody()))
        sessions.connect(address())
        assertNull(server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        assertNull(vault.saved)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
    }

    @Test fun authenticated401ClearsIdentityAndSavedCredentials() = runTest {
        login()
        val generation = sessions.state.value.generation
        server.enqueue(error("authentication_required", 401))
        sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.generation > generation)
        assertNull(sessions.state.value.user)
        assertNull(vault.saved)
    }

    @Test fun anonymous200AfterLoginAlsoInvalidatesTheAccount() = runTest {
        login()
        server.enqueue(json(bootstrapBody(csrf = c)))
        sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
        assertNull(sessions.state.value.user)
    }

    @Test fun resource403DoesNotPretendTheWholeSessionExpired() = runTest {
        login()
        server.enqueue(error("forbidden", 403))
        sessions.refresh()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertNotNull(vault.saved)
        assertEquals("forbidden", sessions.state.value.error!!.code)
    }

    @Test fun csrfFailureRequiresExplicitRefreshAndNeverReplaysTheWrite() = runTest {
        anonymous()
        server.enqueue(error("csrf_failed", 403))
        sessions.signIn("Alice", "fixture-password")
        assertTrue(sessions.state.value.refreshRequired)
        val count = server.requestCount
        sessions.signIn("Alice", "fixture-password")
        assertEquals(count, server.requestCount)
        server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(csrf = c)))
        sessions.refresh()
        server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(signedIn())
        sessions.signIn("Alice", "fixture-password")
        assertEquals(c, server.takeRequest(5, TimeUnit.SECONDS)!!.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    // #323: a policy limiter's own 429 stays with its RateBudget; everything else keeps the session-wide path.
    private fun limited(seconds: Int?) = json("""{"error":{"code":"rate_limited","message":"x"""" +
        (seconds?.let { ""","retry_after_seconds":$it""" } ?: "") + "}}", 429)
    private suspend fun budgeted(access: SessionAccess, budget: RateBudget): ApiFailure? =
        try { sessions.authorized(access, budget) { verificationMethods() }; null } catch (failure: ApiFailure) { failure }

    private suspend fun broadcastSend(access: SessionAccess): ApiFailure? = try {
        sessions.authorized(access, RateBudget.ROOM_BROADCAST_MENTION, RateBudget.ROOM_SEND) { verificationMethods() }; null
    } catch (failure: ApiFailure) { failure }

    /**
     * #323b3: a broadcast send's 429 gates only further broadcast sends (a plain send still reaches the server, never
     * over-gated); during a known room_send wait a broadcast send is refused under room_send, which takes precedence.
     */
    @Test fun aBroadcastWaitGatesOnlyBroadcastSendsAndASendWaitGatesBoth() = runTest {
        login(); val access = sessions.openAccess()
        server.enqueue(limited(60)); assertEquals(429, broadcastSend(access)?.status); server.takeRequest()
        var count = server.requestCount
        server.enqueue(error("validation_error", 400))
        assertEquals("A plain send still goes to the server", 400, budgeted(access, RateBudget.ROOM_SEND)?.status)
        assertEquals(count + 1, server.requestCount); server.takeRequest()
        count = server.requestCount
        val gated = checkNotNull(broadcastSend(access))
        assertTrue(gated.localGate); assertEquals(RateBudget.ROOM_BROADCAST_MENTION, gated.gatedBudget)
        assertEquals("No request during the broadcast wait", count, server.requestCount)
        // A known room_send wait gates the broadcast send too, named as room_send (its line takes precedence, PL).
        server.enqueue(limited(30)); budgeted(access, RateBudget.ROOM_SEND); server.takeRequest()
        count = server.requestCount
        val first = checkNotNull(broadcastSend(access))
        assertEquals(RateBudget.ROOM_SEND, first.gatedBudget); assertEquals(30L, first.retryAfterSeconds)
        assertEquals(count, server.requestCount)
        assertEquals(0L, sessions.state.value.retryAtMillis)
    }

    @Test fun aBudgetedRateLimitGatesOnlyItsOwnPolicyAndNeverTheSession() = runTest {
        login(); val access = sessions.openAccess()
        server.enqueue(limited(30))
        val first = checkNotNull(budgeted(access, RateBudget.PERSONAL_DATA_EXPORT)); server.takeRequest()
        assertEquals(429, first.status); assertEquals(30L, first.retryAfterSeconds); assertFalse("The server's own refusal", first.localGate)
        assertEquals("No session-wide wait", 0L, sessions.state.value.retryAtMillis)
        assertNull("No session-wide error", sessions.state.value.error)
        // Another policy and an unbudgeted read still reach the server.
        server.enqueue(error("validation_error", 400)); var count = server.requestCount
        assertEquals(400, budgeted(access, RateBudget.ATTACHMENT_UPLOAD)?.status); assertEquals(count + 1, server.requestCount); server.takeRequest()
        server.enqueue(error("validation_error", 400)); count = server.requestCount
        try { sessions.authorized(access) { verificationMethods() }; fail() } catch (_: ApiFailure) { }
        assertEquals(count + 1, server.requestCount); server.takeRequest()
        // The same policy is refused locally, typed and distinguishable, with no request.
        elapsedNow += 10_500; count = server.requestCount
        val gated = checkNotNull(budgeted(access, RateBudget.PERSONAL_DATA_EXPORT))
        assertEquals(count, server.requestCount)
        assertTrue(gated.localGate); assertEquals(429, gated.status); assertEquals("rate_limited", gated.code)
        assertEquals("The remaining wait, rounded up", 20L, gated.retryAfterSeconds)
        assertEquals(0L, sessions.state.value.retryAtMillis); assertNull(sessions.state.value.error)
        // Wall-clock jumps don't matter; the monotonic deadline does.
        clock.now += 3_600_000
        assertTrue(checkNotNull(budgeted(access, RateBudget.PERSONAL_DATA_EXPORT)).localGate); assertEquals(count, server.requestCount)
        elapsedNow += 19_500
        server.enqueue(error("validation_error", 400))
        assertEquals("At the deadline the next press goes to the server", 400, budgeted(access, RateBudget.PERSONAL_DATA_EXPORT)?.status)
        assertEquals(count + 1, server.requestCount)
    }

    /** #323b: the known deadline is mirrored into the state for display, fenced, and gone with the wait or the session. */
    @Test fun aKnownBudgetWaitIsMirroredForDisplayAndClearedWithIt() = runTest {
        login(); val access = sessions.openAccess()
        assertNull(sessions.state.value.rateWaitMillis(RateBudget.ROOM_SEND, elapsedNow))
        server.enqueue(limited(30)); budgeted(access, RateBudget.ROOM_SEND); server.takeRequest()
        assertEquals(30_000L, sessions.state.value.rateWaitMillis(RateBudget.ROOM_SEND, elapsedNow))
        assertNull("Only that budget", sessions.state.value.rateWaitMillis(RateBudget.ROOM_PING, elapsedNow))
        assertEquals(10_000L, sessions.state.value.rateWaitMillis(RateBudget.ROOM_SEND, elapsedNow + 20_000))
        assertNull("Another account sees nothing", sessions.state.value.copy(user = sessions.state.value.user?.copy(id = 99))
            .rateWaitMillis(RateBudget.ROOM_SEND, elapsedNow))
        elapsedNow += 30_000
        assertNull("Over at the deadline", sessions.state.value.rateWaitMillis(RateBudget.ROOM_SEND, elapsedNow))
        server.enqueue(error("validation_error", 400)); budgeted(access, RateBudget.ROOM_SEND); server.takeRequest()
        assertFalse("The next press drops the expired entry", RateBudget.ROOM_SEND in sessions.state.value.rateWaits)
        server.enqueue(limited(30)); budgeted(access, RateBudget.TYPING); server.takeRequest()
        assertTrue(RateBudget.TYPING in sessions.state.value.rateWaits)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut(); server.takeRequest()
        assertTrue("Sign-out drops every wait", sessions.state.value.rateWaits.isEmpty())
    }

    @Test fun aBudgetGateUsesRetryAfterFirstAndTheCap() = runTest {
        login(); val access = sessions.openAccess()
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "45").addHeader("Content-Type", "application/json")
            .body("""{"error":{"code":"rate_limited","message":"x","retry_after_seconds":30}}""").build())
        budgeted(access, RateBudget.MFA_RECOVERY); server.takeRequest()
        assertEquals("Retry-After takes precedence", 45L, budgeted(access, RateBudget.MFA_RECOVERY)?.retryAfterSeconds)
        server.enqueue(limited(200_000))
        budgeted(access, RateBudget.RECOVERY_KEY_MANAGEMENT); server.takeRequest()
        val capped = checkNotNull(budgeted(access, RateBudget.RECOVERY_KEY_MANAGEMENT))
        assertTrue(capped.localGate); assertEquals("The 86,400 s cap", 86_400L, capped.retryAfterSeconds)
    }

    @Test fun anUnknownWaitSetsNoGateAndTheNextPressGoesToTheServer() = runTest {
        login(); val access = sessions.openAccess()
        server.enqueue(limited(null))
        val first = checkNotNull(budgeted(access, RateBudget.PRIVILEGED_STEP_UP)); server.takeRequest()
        assertNull(first.retryAfterSeconds); assertEquals(0L, sessions.state.value.retryAtMillis)
        server.enqueue(error("validation_error", 400)); val count = server.requestCount
        assertEquals(400, budgeted(access, RateBudget.PRIVILEGED_STEP_UP)?.status); assertEquals(count + 1, server.requestCount)
    }

    @Test fun aProxy429OrAnUnbudgetedCallSiteKeepsTheSessionWidePath() = runTest {
        login(); val access = sessions.openAccess()
        // A proxy's 429 (no rate_limited JSON) on a budgeted call: session-wide, exactly as before.
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "40").body("Too Many Requests").build())
        budgeted(access, RateBudget.ATTACHMENT_UPLOAD); server.takeRequest()
        assertEquals(clock.now + 40_000, sessions.state.value.retryAtMillis)
        assertEquals(429, sessions.state.value.error?.status)
        clock.now += 40_000
        // The policy's own 429 from a call site without a budget: session-wide too.
        server.enqueue(limited(25))
        try { sessions.authorized(access) { verificationMethods() }; fail() } catch (failure: ApiFailure) { assertFalse(failure.localGate) }
        server.takeRequest()
        assertEquals(clock.now + 25_000, sessions.state.value.retryAtMillis)
    }

    @Test fun budgetGatesAreFencedToTheirRuntimeAndClearedBySignOut() = runTest {
        login(); val access = sessions.openAccess()
        server.enqueue(limited(600))
        budgeted(access, RateBudget.USER_REPORT); server.takeRequest()
        assertTrue(checkNotNull(budgeted(access, RateBudget.USER_REPORT)).localGate)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut(); server.takeRequest()
        login(); val next = sessions.openAccess()
        server.enqueue(error("validation_error", 400)); val count = server.requestCount
        assertEquals("A new sign-in starts without the old gate", 400, budgeted(next, RateBudget.USER_REPORT)?.status)
        assertEquals(count + 1, server.requestCount)
        // Forgetting the server (a runtime replacement) drops it too.
        server.enqueue(limited(600)); budgeted(next, RateBudget.MESSAGE_REPORT); server.takeRequest()
        sessions.connect(null)
        login(); val third = sessions.openAccess()
        server.enqueue(error("validation_error", 400)); val after = server.requestCount
        assertEquals(400, budgeted(third, RateBudget.MESSAGE_REPORT)?.status); assertEquals(after + 1, server.requestCount)
    }

    @Test fun rateLimitBlocksEarlyResubmission() = runTest {
        anonymous()
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "45")
            .body("""{"error":{"code":"rate_limited","message":"wait"}}""").build())
        sessions.signIn("Alice", "fixture-password")
        val count = server.requestCount
        sessions.signIn("Alice", "fixture-password")
        assertEquals(count, server.requestCount)
        clock.now += 45_000
        server.enqueue(signedIn())
        sessions.signIn("Alice", "fixture-password")
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun mfaRemainsTransientUntilRecoveryCompletes() = runTest {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","mfa_required":true,"methods":["passkey","recovery_code"]}""", 202,
            "SITE=pending; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password")
        server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertNull(sessions.state.value.user)
        assertNull(vault.saved)
        server.enqueue(json("""{"csrf_token":"$c","user":$user,"recovery_codes_remaining":6}""", cookie = "SITE=completed; Secure; HttpOnly; Path=/"))
        sessions.completeRecovery("UNUSED-FIXTURE-CODE")
        val recovery = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals(b, recovery.headers["X-CSRF-Token"])
        assertEquals("SITE=pending", recovery.headers["Cookie"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(6, sessions.state.value.recoveryCodesRemaining)
        assertNotNull(vault.saved)
    }

    @Test fun invalidRecoveryKeepsPendingButExpiredContextClearsIt() = runTest {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","mfa_required":true,"methods":["recovery_code"]}""", 202))
        sessions.signIn("Alice", "fixture-password")
        server.enqueue(error("invalid_recovery_code", 403))
        sessions.completeRecovery("WRONG-FIXTURE-CODE")
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        server.enqueue(error("mfa_login_expired", 401))
        sessions.completeRecovery("ANOTHER-FIXTURE-CODE")
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    @Test fun logoutWhileLoginIsInFlightCannotBeUndoneByLateResults() = runTest {
        anonymous()
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .addHeader("Set-Cookie", "SITE=late; Secure; HttpOnly; Path=/")
            .body("""{"csrf_token":"$b","user":$user}""").bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val login = async { sessions.signIn("Alice", "fixture-password") }
        // Dispatch the coroutine before waiting for the actual HTTP request.
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(error("csrf_failed", 403))
        sessions.signOut()
        login.await()
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertTrue(sessions.state.value.logoutUnconfirmed)
        assertNull(vault.saved)
        assertNull(sessions.state.value.user)
    }

    @Test fun failedSecureSaveDoesNotClaimDurableSignIn() = runTest {
        anonymous()
        vault.failWrites = true
        server.enqueue(signedIn())
        sessions.signIn("Alice", "fixture-password")
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.storageWarning)
        assertNull(vault.saved)
    }

    @Test fun unreadableStoreHasAnExplicitDiscardAndReconnectPath() = runTest {
        vault.failReads = true
        sessions.connect(address())
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        vault.failReads = false
        server.enqueue(json(bootstrapBody()))
        sessions.connect(address())
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertNull(server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
    }

    // #430 A: Reconnect after a failed start discards the saved session only for a storage failure.
    private fun savedAuth() = SavedSession(address().value, 7, listOf("SITE=auth; Secure; HttpOnly; Path=/"), clock.millis(), clock.millis())

    /** The saved session survives the failed start and Reconnect sends it: same user, AUTHENTICATED, nothing cleared. */
    private suspend fun reconnectKeepsTheSession(case: String) {
        assertEquals(case, SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNotNull("$case: the failed start keeps the saved session", vault.saved)
        server.enqueue(json(bootstrapBody(user)))
        sessions.connect(address())
        assertEquals(case, "SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        assertEquals(case, SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(case, 7L, sessions.state.value.user!!.id)
        assertNotNull("$case: still saved after Reconnect", vault.saved)
    }

    @Test fun aServerFailureAtStartKeepsTheSavedSessionForReconnect() = runTest {
        for ((status, code) in listOf(500 to "server_error", 503 to "service_unavailable", 429 to "rate_limited")) {
            sessions = repository()
            vault.saved = savedAuth()
            server.enqueue(error(code, status))
            sessions.connect(address())
            assertEquals("SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
            assertEquals(status, sessions.state.value.error!!.status)
            reconnectKeepsTheSession("$status")
        }
    }

    @Test fun aTlsFailureAtStartKeepsTheSavedSessionForReconnect() = runTest {
        var trusted = false // The first client trusts only the system roots, so the fixture's certificate fails.
        sessions = SessionRepository(vault, clock, PushTeardown.NONE, elapsed = { elapsedNow }) {
            (if (trusted) SessionHttp(it, client) else SessionHttp(it)).also(apis::add) }
        vault.saved = savedAuth()
        sessions.connect(address())
        assertEquals(FailureKind.TLS, sessions.state.value.error!!.kind)
        trusted = true
        reconnectKeepsTheSession("TLS")
    }

    @Test fun aSessionTheServerEndedAtStartIsStillDiscarded() = runTest {
        // Guard rows (TL): a 401, and a 200 with no user for a saved account, clear at start; Reconnect sends nothing.
        for ((case, reply) in listOf("401" to error("authentication_required", 401), "200 no user" to json(bootstrapBody()))) {
            sessions = repository()
            vault.saved = savedAuth()
            server.enqueue(reply)
            sessions.connect(address())
            server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals(case, SessionPhase.INVALIDATED, sessions.state.value.phase)
            assertNull(case, vault.saved)
            server.enqueue(json(bootstrapBody()))
            sessions.connect(address())
            assertNull(case, server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
            assertEquals(case, SessionPhase.ANONYMOUS, sessions.state.value.phase)
        }
    }

    @Test fun anEndedSessionWhoseClearFailedIsDiscardedOnReconnect() = runTest {
        vault.saved = savedAuth()
        vault.failClears = true
        server.enqueue(error("authentication_required", 401))
        sessions.connect(address())
        server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue(sessions.state.value.storageWarning)
        assertNotNull("The fixture's clear failed", vault.saved)
        vault.failClears = false
        server.enqueue(json(bootstrapBody()))
        sessions.connect(address())
        assertNull("An ended session's cookies are never sent again", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        assertNull(vault.saved)
    }

    @Test fun formStaysBusyUntilAnonymousSecureCleanupFinishes() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        vault.clearStarted = started
        vault.clearGate = finish
        server.enqueue(json(bootstrapBody()))
        val connection = async { sessions.connect(address()) }
        started.await()
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertTrue("The form must not allow a submit discarded by the still-active operation", sessions.state.value.busy)
        finish.complete(Unit)
        connection.await()
        assertFalse(sessions.state.value.busy)
    }

    @Test fun guestsStayTransientAndExpireWithoutBecomingNormalAccounts() = runTest {
        server.enqueue(json(bootstrapBody(user.replace("\"guest\":false", "\"guest\":true")), cookie = "SITE=guest; Secure; Path=/"))
        sessions.connect(address())
        assertEquals(SessionPhase.GUEST, sessions.state.value.phase)
        assertNull(vault.saved)
        assertFalse(sessions.state.value.canChangeServer)
        server.enqueue(json(bootstrapBody()))
        sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(sessions.state.value.user)
    }

    @Test fun changingServerOriginCannotReuseTheOtherAccountsCookies() = runTest {
        login()
        val other = MockWebServer().apply { useHttps(serverTls.sslSocketFactory()); start() }
        try {
            other.enqueue(json(bootstrapBody()))
            sessions.connect((ServerAddress.parse(other.url("/").toString()) as AddressResult.Valid).address)
            assertNull(other.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
            assertNull(vault.saved)
            assertNull(sessions.state.value.user)
            assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        } finally { other.close() }
    }

    @Test fun warmProcessAlsoEnforcesSevenDayInactivity() = runTest {
        login()
        val count = server.requestCount
        clock.now += 7L * 86_400_000
        sessions.refresh()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
        assertEquals("Expired cookies must not be sent", count, server.requestCount)
    }

    /** #438: a clock that stepped backwards neither signs the person out now nor at the next start. */
    @Test fun aClockSteppingBackwardsKeepsTheSessionInThisProcessAndTheNext() = runTest {
        login()
        clock.now -= 3L * 86_400_000
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals("Its last use follows the corrected clock", clock.now, vault.saved!!.lastValidatedAt)
        assertEquals(b, sessions.openAccess().csrf)
        clock.now -= 60L * 86_400_000
        sessions = repository()
        server.enqueue(json(bootstrapBody(user, b))); sessions.connect(address())
        assertEquals("SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    private suspend fun authorizedGet(cookie: String? = null) {
        repeat(2) { server.enqueue(json(mfaStatus, cookie = cookie)) } // The MFA status and the linked identities.
        sessions.authorized(sessions.openAccess()) { verificationMethods() }
        repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }
    }

    /** #438: an encrypted save after every success was needless work under the session lock. */
    @Test fun anUnchangedSignInIsSavedAgainAtMostOnceAnHourAndAChangedCookieAtOnce() = runTest {
        login()
        val saves = vault.saves; val first = vault.saved!!
        clock.now += 60_000
        repeat(3) { authorizedGet() }
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("Nothing changed, nothing written", saves, vault.saves); assertSame(first, vault.saved)
        clock.now += 60 * 60_000L
        authorizedGet(); authorizedGet()
        assertEquals("Its last use, once", saves + 1, vault.saves); assertEquals(clock.now, vault.saved!!.lastValidatedAt)
        assertEquals("The sign-in time never moves", first.signedInAt, vault.saved!!.signedInAt)
        authorizedGet("SITE=rotated; Secure; HttpOnly; Path=/")
        assertEquals(saves + 2, vault.saves); assertTrue(vault.saved!!.cookies.single().startsWith("SITE=rotated"))
    }

    @Test fun aFailedLastUseSaveKeepsTheStoredSignInWithoutAWarning() = runTest {
        login(); val stored = vault.saved
        clock.now += 60 * 60_000L; vault.failWrites = true
        authorizedGet()
        assertSame("It still restores this sign-in", stored, vault.saved)
        assertFalse(sessions.state.value.storageWarning)
        vault.failWrites = false; authorizedGet()
        assertEquals(clock.now, vault.saved!!.lastValidatedAt)
    }

    @Test fun aFailedSaveOfAChangedCookieStillWarnsAndTheNextSuccessSavesAgain() = runTest {
        login(); vault.failWrites = true
        authorizedGet("SITE=rotated; Secure; HttpOnly; Path=/")
        assertTrue(sessions.state.value.storageWarning)
        assertNull("The stale cookie isn't left behind", vault.saved)
        vault.failWrites = false
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.storageWarning); assertNotNull(vault.saved)
    }

    @Test fun failedLocalClearingCannotClaimSuccessAndHasARetry() = runTest {
        login()
        vault.failClears = true
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut()
        assertTrue(sessions.state.value.storageWarning)
        assertFalse(sessions.state.value.canChangeServer)
        vault.failClears = false
        sessions.signOut()
        assertFalse(sessions.state.value.storageWarning)
        assertTrue(sessions.state.value.canChangeServer)
        assertNull(vault.saved)
        assertFalse("Retrying local cleanup must retain an already-confirmed server logout", sessions.state.value.logoutUnconfirmed)
    }

    private suspend fun registrationReady(challenge: String = "null") {
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        server.enqueue(json("""{"challenge":$challenge}"""))
        sessions.prepareRegistration()
        assertEquals("/api/v1/registration-challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
    }

    // Community-rules acceptance (policies.md; play-readiness.md §1, P-171). O3b1: protocol and state.
    private val rulesUser get() = user.dropLast(1) + ""","rules":{"accepted_version":1,"accepted_at":"2026-11-08T12:00:00+00:00","acceptance_required":true}}"""
    private val publishedRules = ""","policies":{"rules":{"url":"https://x.example/rules.php","version":4,"updated_at":"2026-11-08T12:00:00+00:00"},"privacy":null,"legal_notice":null}}"""
    private suspend fun signedInWithAccess(person: String = rulesUser) {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","user":$person,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(person, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun loginAndBootstrapCarryTheRulesStatusAndAnonymousHasNone() = runTest {
        anonymous(); assertNull(sessions.state.value.rules)
        signedInWithAccess()
        assertEquals(io.github.thiesi.chitchat.core.policies.RulesStatus(1, "2026-11-08T12:00:00+00:00", true), sessions.state.value.rules)
    }

    @Test fun aMissingOrMalformedRulesStatusIsUnknownNeverRequired() = runTest {
        signedInWithAccess(user.dropLast(1) + ""","rules":{"accepted_version":"1","acceptance_required":true}}""")
        assertNull("A quoted version is malformed, so unknown", sessions.state.value.rules)
        val decode = io.github.thiesi.chitchat.core.policies.rulesStatus(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"accepted_version":0,"accepted_at":null,"acceptance_required":"true"}"""))
        assertNull("A quoted Boolean is malformed", decode)
    }

    @Test fun acceptingPostsTheShownVersionOnceAndPublishesTheConfirmedStatus() = runTest {
        signedInWithAccess()
        server.enqueue(json("""{"rules":{"accepted_version":4,"accepted_at":"2026-11-16T10:00:00+00:00","acceptance_required":false}}"""))
        val result = sessions.acceptRules(4, sessions.state.value)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/policies/accept.php", request.url.encodedPath)
        assertEquals("""{"version":4}""", request.body?.utf8())
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertTrue(result is io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Accepted)
        assertEquals(false, sessions.state.value.rules?.acceptanceRequired)
    }

    @Test fun everyAcceptRefusalStaysTypedAndIsNeverResent() = runTest {
        signedInWithAccess()
        val before = server.requestCount
        server.enqueue(error("rules_version_outdated", 409))
        assertEquals(io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Outdated, sessions.acceptRules(4, sessions.state.value))
        server.enqueue(error("server_error", 503))
        assertTrue(sessions.acceptRules(4, sessions.state.value) is io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Unknown)
        server.enqueue(error("forbidden", 403))
        assertTrue(sessions.acceptRules(4, sessions.state.value) is io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Failed)
        assertEquals("One POST per choice, none resent", before + 3, server.requestCount)
        assertEquals(true, sessions.state.value.rules?.acceptanceRequired)
    }

    @Test fun registrationSendsTheRenderedRulesVersionOnlyWhenRulesArePublished() = runTest {
        server.enqueue(json(bootstrapBody().dropLast(1) + publishedRules, cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":$user}""", 201, "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null)
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8().contains(""""accepted_rules_version":4"""))
    }

    @Test fun registrationOmitsTheRulesVersionWithoutPublishedRules() = runTest {
        anonymous(); registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":$user}""", 201, "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null)
        assertFalse(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8().contains("accepted_rules_version"))
    }

    /** #429: terms have no version and no acceptance; with terms but no rules, nothing about them is sent. */
    @Test fun registrationWithTermsButNoRulesSendsNoRulesVersionAndNothingAboutTerms() = runTest {
        val termsOnly = ""","policies":{"rules":null,"privacy":null,"legal_notice":null,"terms":{"url":"https://x.example/terms.php","updated_at":"2026-11-30T12:00:00+00:00"}}}"""
        server.enqueue(json(bootstrapBody().dropLast(1) + termsOnly, cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("https://x.example/terms.php", sessions.state.value.public?.policies?.terms?.url)
        registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":$user}""", 201, "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null)
        val body = server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8()
        assertFalse(body.contains("accepted_rules_version"))
        assertFalse(body.contains("terms"))
    }

    /** 409: the account wasn't created; the session is re-read (no resubmission) and nothing is marked as possibly created. */
    @Test fun anOutdatedRulesVersionAtRegistrationReReadsTheSessionAndNeverResubmits() = runTest {
        server.enqueue(json(bootstrapBody().dropLast(1) + publishedRules, cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        registrationReady()
        server.enqueue(error("rules_version_outdated", 409))
        server.enqueue(json(bootstrapBody().dropLast(1) + publishedRules.replace("\"version\":4", "\"version\":5")))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "fixture-password", null)
        assertEquals("/api/v1/register.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals("/api/v1/session.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals("#426 A5: a fresh check after the re-read", "/api/v1/registration-challenge.php",
            server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertFalse(sessions.state.value.registrationMayHaveSucceeded)
        assertEquals(5, sessions.state.value.public?.policies?.rules?.version)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertEquals("The notice survives the re-read (the bootstrap clears errors)", "rules_version_outdated", sessions.state.value.error?.code)
    }

    // Rules refusals (O3b3a): only 403 rules_acceptance_required flags the session, fenced to runtime, account, generation.
    private suspend fun settled() { repeat(20) { kotlinx.coroutines.yield(); Thread.sleep(5) } }

    @Test fun aRulesRefusalFlagsTheSessionAndOnlyThatExactRefusalDoes() = runTest {
        signedInWithAccess()
        for ((status, code) in listOf(403 to "forbidden", 400 to "rules_acceptance_required", 409 to "rules_version_outdated")) {
            server.enqueue(error(code, status)); sessions.acceptRules(4, sessions.state.value); server.takeRequest(5, TimeUnit.SECONDS)
            withContext(Dispatchers.Default) { settled() }
            assertFalse("$status $code must not flag", sessions.state.value.rulesRefused)
        }
        server.enqueue(error("rules_acceptance_required", 403)); sessions.acceptRules(4, sessions.state.value); server.takeRequest(5, TimeUnit.SECONDS)
        withContext(Dispatchers.Default) { repeat(200) { if (!sessions.state.value.rulesRefused) { kotlinx.coroutines.yield(); Thread.sleep(5) } } }
        assertTrue(sessions.state.value.rulesRefused)
        assertEquals(1L, sessions.state.value.rulesRefusal)
        // The next bootstrap: the server's status wins and the flag clears; the refusal count stays for the dialog.
        server.enqueue(json(bootstrapBody(rulesUser, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.rulesRefused)
        assertEquals(1L, sessions.state.value.rulesRefusal)
        assertEquals(true, sessions.state.value.rules?.acceptanceRequired)
    }

    @Test fun aStaleRefusalNeverFlagsASuccessorSession() = runTest {
        signedInWithAccess()
        val first = apis.last()
        val stale = first.requestScope() // The scope a request of the first session started in.
        assertNotNull(stale)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut(); server.takeRequest(5, TimeUnit.SECONDS)
        signedInWithAccess()
        val current = apis.last()
        assertNotEquals("A new session's scope differs", stale, current.requestScope())
        // The late reply of the old request reaches both the old runtime's listener and (if shared) the current one.
        first.onRulesRefused?.invoke(stale)
        current.onRulesRefused?.invoke(stale)
        withContext(Dispatchers.Default) { settled() }
        assertFalse("A stale refusal never flags the successor session", sessions.state.value.rulesRefused)
        assertEquals(0L, sessions.state.value.rulesRefusal)
        // The current scope does flag (the fence isn't simply closed).
        current.onRulesRefused?.invoke(current.requestScope())
        withContext(Dispatchers.Default) { repeat(200) { if (!sessions.state.value.rulesRefused) { kotlinx.coroutines.yield(); Thread.sleep(5) } } }
        assertTrue(sessions.state.value.rulesRefused)
    }

    @Test fun aConfirmedAcceptClearsTheRefusal() = runTest {
        signedInWithAccess()
        apis.last().let { it.onRulesRefused?.invoke(it.requestScope()) }
        withContext(Dispatchers.Default) { repeat(200) { if (!sessions.state.value.rulesRefused) { kotlinx.coroutines.yield(); Thread.sleep(5) } } }
        assertTrue(sessions.state.value.rulesRefused)
        server.enqueue(json("""{"rules":{"accepted_version":4,"accepted_at":"2026-11-16T10:00:00+00:00","acceptance_required":false}}"""))
        sessions.acceptRules(4, sessions.state.value)
        assertFalse(sessions.state.value.rulesRefused)
    }

    // Recovery key (O4a1; recovery-key.md P-184, password-recovery.md).
    private val fixtureKey = "A7K2-B9QX-C4MZ-D8RT-E2WN-F6HP"
    private val keyedUser get() = user.dropLast(1) + ""","recovery_key":{"exists":true,"created_at":"2026-11-08T12:00:00+00:00"}}"""

    @Test fun registrationHoldsTheOneShotKeyInMemoryAndAKeylessReplyMarksItUndelivered() = runTest {
        anonymous(); registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"recovery_key":"$fixtureKey"}""", 201, "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(fixtureKey, sessions.state.value.registrationRecoveryKey?.value)
        assertNull(sessions.state.value.recoveryKeyUndelivered)
        assertFalse("The key never reaches a debug string", sessions.state.value.toString().contains("A7K2"))
        assertEquals(io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, "2026-11-08T12:00:00+00:00"), sessions.state.value.recoveryKey)
        sessions.dropRegistrationRecoveryKey(sessions.state.value)
        assertNull(sessions.state.value.registrationRecoveryKey)
    }

    @Test fun aRegistrationWithoutAKeyIsMarkedUndelivered() = runTest {
        anonymous(); registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser}""", 201, "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        assertNull(sessions.state.value.registrationRecoveryKey)
        assertEquals(io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION, sessions.state.value.recoveryKeyUndelivered)
    }

    private suspend fun ambiguousRegistrationThenSignIn(username: String) {
        anonymous(); registrationReady()
        server.enqueue(json("""{"error":{"code":"server_error","message":"x"}}""", 503))
        sessions.register("Alice", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue(sessions.state.value.registrationMayHaveSucceeded)
        // The real flow: the required refresh, the server's wait, then "Sign in instead" switches the form (which
        // clears registrationMayHaveSucceeded) before signing in.
        server.enqueue(json(bootstrapBody())); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        clock.now += 31_000
        sessions.selectAuthFlow(AuthFlow.SIGN_IN)
        assertFalse(sessions.state.value.registrationMayHaveSucceeded)
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn(username, "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aSignInToTheAmbiguouslyRegisteredUsernameIsMarkedUndeliveredEvenAfterTheFormSwitch() = runTest {
        ambiguousRegistrationThenSignIn(" alice ")
        assertEquals(io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION, sessions.state.value.recoveryKeyUndelivered)
        assertNull(sessions.state.value.registrationRecoveryKey)
    }

    @Test fun aSignInToAnotherUsernameAfterAnAmbiguousRegistrationIsNotMarked() = runTest {
        ambiguousRegistrationThenSignIn("Bob")
        assertNull(sessions.state.value.recoveryKeyUndelivered)
    }

    /** TL (PR #287): the ambiguously registered username stays in runtime memory only. */
    @Test fun theAmbiguouslyRegisteredUsernameNeverReachesSessionStateOrTheVault() = runTest {
        anonymous(); registrationReady()
        server.enqueue(json("""{"error":{"code":"server_error","message":"x"}}""", 503))
        sessions.register("Zelda", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse("Not in session state (or any debug string of it)", sessions.state.value.toString().contains("Zelda"))
        assertNull("Nothing was saved", vault.saved)
        server.enqueue(json(bootstrapBody())); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        clock.now += 31_000
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.toString().contains("Zelda"))
        assertFalse("The saved session never holds it", vault.saved.toString().contains("Zelda"))
        assertFalse(vault.saved!!.cookies.any { it.contains("Zelda") })
    }

    @Test fun aPlainSignInCarriesTheStatusButNoKeyAndNoMarker() = runTest {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"mfa_required":false,"recovery_key":"$fixtureKey"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertNull("Only registration hands over a key", sessions.state.value.registrationRecoveryKey)
        assertNull(sessions.state.value.recoveryKeyUndelivered)
        assertTrue(sessions.state.value.recoveryKey is io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known)
    }

    @Test fun generatingAKeyPostsOnceAndOnlyTheDateReachesTheSession() = runTest {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(keyedUser, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(json("""{"recovery_key":"$fixtureKey","created_at":"2026-11-16T10:00:00+00:00"}"""))
        val created = access.createRecoveryKey()
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/account/recovery-key.php", request.url.encodedPath)
        assertEquals("{}", request.body?.utf8()); assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals(fixtureKey, created.key.value)
        assertEquals(io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, "2026-11-16T10:00:00+00:00"), sessions.state.value.recoveryKey)
        assertNull("The generated key never enters session state", sessions.state.value.registrationRecoveryKey)
    }

    // --- In-app account deletion (D1) ---
    private val deadline = "2026-12-02T10:00:00+00:00"
    private fun closed(delay: Long = 0) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
        .body("""{"closure":{"state":"closure_pending","requested_at":"2026-11-18T10:00:00+00:00","finalizes_at":"$deadline","cooling_off_days":14,"session_version":4}}""")
        .apply { if (delay > 0) bodyDelay(delay, TimeUnit.MILLISECONDS) }.build()
    private suspend fun closure() = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()

    @Test fun aConfirmedDeletionTearsDownWithoutNetworkAndSchedules() = runTest {
        val teardown = RecordingTeardown(9, vault); sessions = repository(teardown)
        login()
        val access = closure()
        server.enqueue(closed())
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), access.closeAccount())
        val post = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/account/close.php", post.url.encodedPath)
        assertEquals(b, post.headers["X-CSRF-Token"])
        val state = sessions.state.value
        assertEquals(SessionPhase.INVALIDATED, state.phase)
        assertNull("Not the ordinary ended-session error", state.error)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.Scheduled(address().value, 7, deadline), state.closure)
        assertNull("The vault is cleared", vault.saved)
        assertTrue("This phone's push record is retired", teardown.calls.any { it.second == 7L })
        assertNull("No logout POST and no revoke: the session is already gone", server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    @Test fun aForcedLogoutBeforeThe200WaitsAndThenSchedules() = runTest {
        login()
        val access = closure()
        server.enqueue(closed(delay = 600))
        val pending = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        // The server's own forced_logout arrives over SSE before the reply.
        sessions.invalidateFromRealtime(sessions.openAccess())
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.Waiting(address().value, 7), sessions.state.value.closure)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), pending.await())
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.Scheduled(address().value, 7, deadline), sessions.state.value.closure)
    }

    @Test fun theForcedLogoutCancelsEveryOtherCallButTheDeletionAndRefusesNewOnes() = runTest {
        // TL (#296): only the deletion outlives the generation. Everything else on the retired client stops at once.
        login()
        val access = closure()
        server.enqueue(closed(delay = 800))
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, b)).bodyDelay(10, TimeUnit.SECONDS).build()) // A hanging GET on the same runtime.
        val deletion = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        val raw = sessions.openAccess()
        val parallel = async(Dispatchers.IO) { runCatching { raw.api.bootstrap() } }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sessions.invalidateFromRealtime(sessions.openAccess())
        val other = withContext(Dispatchers.Default) { kotlinx.coroutines.withTimeout(3_000) { parallel.await() } }
        assertTrue("The parallel GET is cancelled at the forced_logout, not left running", other.isFailure)
        val before = server.requestCount
        assertTrue("A new request on the retired client is refused",
            runCatching { raw.api.bootstrap() }.exceptionOrNull() is CancellationException)
        assertEquals("It never reaches the server", before, server.requestCount)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), deletion.await())
        assertTrue(sessions.state.value.closure is io.github.thiesi.chitchat.core.account.ClosureState.Scheduled)
    }

    @Test fun aParallel401BeforeThe200WaitsAndThenSchedules() = runTest {
        login()
        val access = closure()
        server.enqueue(closed(delay = 600))
        server.enqueue(error("unauthenticated", 401))
        val pending = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS) // Another request meets the destroyed session.
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.closure is io.github.thiesi.chitchat.core.account.ClosureState.Waiting)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), pending.await())
        assertTrue(sessions.state.value.closure is io.github.thiesi.chitchat.core.account.ClosureState.Scheduled)
    }

    @Test fun aForcedLogoutThenALostResponseStaysUnknown() = runTest {
        login()
        val access = closure()
        server.enqueue(MockResponse.Builder().code(502).addHeader("Content-Type", "text/html").body("<html>bad gateway</html>")
            .bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val pending = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sessions.invalidateFromRealtime(sessions.openAccess())
        assertEquals("A proxy 502 may follow a commit", io.github.thiesi.chitchat.core.account.ClosureResult.Unknown, pending.await())
        assertEquals("Unknown even though a forced_logout was seen (an admin can force one too)",
            io.github.thiesi.chitchat.core.account.ClosureState.Unknown(address().value, 7), sessions.state.value.closure)
        assertNull("Never resent", server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    @Test fun aDefiniteRefusalAfterTheSessionEndedShowsTheEndedOutcomeWithTheRefusal() = runTest {
        login()
        val access = closure()
        server.enqueue(MockResponse.Builder().code(409).addHeader("Content-Type", "application/json")
            .body("""{"error":{"code":"last_super_admin","message":"x"}}""").bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val pending = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sessions.invalidateFromRealtime(sessions.openAccess()) // Ended for another reason (an admin, say).
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.LastSuperAdmin, pending.await())
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.EndedWithRefusal(address().value, 7,
            io.github.thiesi.chitchat.core.account.ClosureResult.LastSuperAdmin), sessions.state.value.closure)
    }

    @Test fun refusalsOnALiveSessionAreTypedAndChangeNothing() = runTest {
        login()
        for ((reply, expected) in listOf(
            error("last_super_admin", 409) to io.github.thiesi.chitchat.core.account.ClosureResult.LastSuperAdmin,
            error("account_not_active", 409) to io.github.thiesi.chitchat.core.account.ClosureResult.NotActive)) {
            server.enqueue(reply)
            assertEquals(expected, closure().closeAccount()); server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
            assertNull(sessions.state.value.closure)
        }
        // A 429 never reached PHP (close has no limiter): definite, never resent.
        server.enqueue(json("""{"error":{"code":"rate_limited","message":"x","retry_after_seconds":30}}""", 429))
        assertTrue(closure().closeAccount() is io.github.thiesi.chitchat.core.account.ClosureResult.RateLimited)
        server.takeRequest(5, TimeUnit.SECONDS)
        assertNull(sessions.state.value.closure)
    }

    @Test fun stepUpIsAskedOnlyOn403AndTheRetryHappensOnce() = runTest {
        login()
        server.enqueue(error("step_up_required", 403)); server.enqueue(closed())
        var verified = 0
        val result = io.github.thiesi.chitchat.core.account.requestClosure({ closure().closeAccount() }, {
            // Between the attempts: the refused first attempt left nothing behind (TL, #296).
            assertNull("No stale outcome from the 403", sessions.state.value.closure)
            assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
            verified++
        })
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), result)
        assertEquals(1, verified); assertEquals("The 403 and one retry, never more", 2, server.requestCount - 2)
        // The retry is its own attempt and lands as the confirmation.
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.Scheduled(address().value, 7, deadline), sessions.state.value.closure)
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
    }

    @Test fun aStepUpRefusalFollowedByACancelledOrFailedVerificationChangesNothing() = runTest {
        // Review (#296): the 403 is a refusal before commit, never an uncertain deletion.
        login()
        server.enqueue(error("step_up_required", 403))
        val failed = io.github.thiesi.chitchat.core.account.requestClosure({ closure().closeAccount() },
            { throw ApiFailure(FailureKind.HTTP, 401, "step_up_invalid_credentials") })
        assertTrue(failed is io.github.thiesi.chitchat.core.account.ClosureResult.Failed)
        server.takeRequest(5, TimeUnit.SECONDS)
        assertNull("No false 'may have gone through'", sessions.state.value.closure)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        server.enqueue(error("step_up_required", 403))
        runCatching { io.github.thiesi.chitchat.core.account.requestClosure({ closure().closeAccount() },
            { throw CancellationException("The person closed the step-up dialog") }) }
        server.takeRequest(5, TimeUnit.SECONDS)
        assertNull(sessions.state.value.closure)
        assertEquals("One POST each, never resent", 4, server.requestCount)
    }

    @Test fun aTwoHundredWithoutADeadlineIsUnknownNotSuccess() = runTest {
        login()
        server.enqueue(json("""{"closure":{"state":"closure_pending"}}"""))
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Unknown, closure().closeAccount())
        assertNotEquals("Never the confirmation without the server's deadline",
            io.github.thiesi.chitchat.core.account.ClosureState.Scheduled::class, sessions.state.value.closure?.let { it::class })
    }

    @Test fun checkStillSignedInSaysNotDeletedAndTheSessionContinues() = runTest {
        login()
        server.enqueue(json("", 500))
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Unknown, closure().closeAccount()); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(user, b))); sessions.checkClosure(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.NotClosed(address().value, 7), sessions.state.value.closure)
    }

    @Test fun checkSignedOutSaysMostLikelyAndAFailedCheckStaysUnknown() = runTest {
        login()
        server.enqueue(json("", 500))
        closure().closeAccount(); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("", 503)); sessions.checkClosure(); server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue("A failed Check stays Unknown", sessions.state.value.closure is io.github.thiesi.chitchat.core.account.ClosureState.Unknown)
        clock.now += 31_000
        server.enqueue(json(bootstrapBody())); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        // The anonymous reply ends the session; the teardown runs; only now is it "most likely".
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.Unknown(address().value, 7), sessions.state.value.closure)
        server.enqueue(json(bootstrapBody())); sessions.checkClosure(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureState.LikelyClosed(address().value, 7), sessions.state.value.closure)
        sessions.dismissClosure()
        assertNull("Done clears it", sessions.state.value.closure)
    }

    /** A deletion whose response was lost after the server's forced_logout: Unknown on an ended session. */
    private suspend fun endedUnknown(): io.github.thiesi.chitchat.core.account.ClosureState.Unknown = coroutineScope {
        login()
        val access = closure()
        server.enqueue(MockResponse.Builder().code(502).addHeader("Content-Type", "text/html").body("<html>bad gateway</html>")
            .bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val pending = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sessions.invalidateFromRealtime(sessions.openAccess())
        pending.await()
        val unknown = sessions.state.value.closure as io.github.thiesi.chitchat.core.account.ClosureState.Unknown
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        unknown
    }

    @Test fun anEndedCheckCancelledMidReadKeepsTheUnknown() = runTest {
        // TL, #300: connect() replaces the state; a cancelled Check must not make the Unknown deletion disappear.
        val unknown = endedUnknown()
        val before = server.requestCount
        server.enqueue(json(bootstrapBody()).newBuilder().bodyDelay(2_000, TimeUnit.MILLISECONDS).build())
        val check = launch(Dispatchers.IO) { sessions.checkClosure() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        check.cancelAndJoin()
        assertEquals("The same Unknown, with Check still available", unknown, sessions.state.value.closure)
        assertNotEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals("One read at most, never a resend", before + 1, server.requestCount)
    }

    @Test fun anEndedCheckWhoseReadFailsStaysUnknown() = runTest {
        val unknown = endedUnknown()
        server.enqueue(json("", 503)); sessions.checkClosure(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("A failed Check stays Unknown", unknown, sessions.state.value.closure)
    }

    @Test fun anotherServerChosenDuringAnEndedCheckGetsNothingRestored() = runTest {
        endedUnknown()
        server.enqueue(json(bootstrapBody()).newBuilder().bodyDelay(1_000, TimeUnit.MILLISECONDS).build())
        val check = launch(Dispatchers.IO) { sessions.checkClosure() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        val other = (ServerAddress.parse("other.example.test") as AddressResult.Valid).address
        server.enqueue(json(bootstrapBody()))
        sessions.connect(other)
        check.join()
        assertEquals(other.value, sessions.state.value.server?.value)
        assertNull("Never into another server's state", sessions.state.value.closure)
    }

    @Test fun aLiveCheckCancelledMidReadKeepsTheUnknown() = runTest {
        login()
        server.enqueue(json("", 500))
        closure().closeAccount(); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS) // Clears the refresh need.
        val unknown = sessions.state.value.closure as io.github.thiesi.chitchat.core.account.ClosureState.Unknown
        clock.now += 31_000
        server.enqueue(json(bootstrapBody(user, b)).newBuilder().bodyDelay(2_000, TimeUnit.MILLISECONDS).build())
        val check = launch(Dispatchers.IO) { sessions.checkClosure() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        check.cancelAndJoin()
        assertEquals("The live read's cancellation keeps the Unknown (it never replaces the state)", unknown, sessions.state.value.closure)
    }

    @Test fun aDeletionOutcomeIsFencedAndAFreshConnectionDropsIt() = runTest {
        login()
        server.enqueue(closed()); closure().closeAccount(); server.takeRequest(5, TimeUnit.SECONDS)
        val outcome = sessions.state.value.closure!!
        assertEquals(address().value, outcome.origin); assertEquals(7L, outcome.userId)
        // Memory only and never carried into a new connection (Done, another server or process death).
        server.enqueue(json(bootstrapBody())); sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertNull(sessions.state.value.closure)
    }

    // --- Password reset with the recovery key (O4b1) ---
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val serverDate = "Tue, 17 Nov 2026 10:00:00 GMT"
    private fun challenge(date: String? = serverDate) = MockResponse.Builder().code(200)
        .body("""{"challenge":{"nonce":"$nonce","bits":0},"csrf_token":"$a"}""").addHeader("Content-Type", "application/json")
        .apply { date?.let { addHeader("Date", it) } }.build()
    private val KeyOrigin = io.github.thiesi.chitchat.core.account.KeyOrigin.RESET
    private fun userCreated(createdAt: String?) = user.dropLast(1) +
        (if (createdAt == null) ""","recovery_key":{"exists":true,"created_at":null}}""" else ""","recovery_key":{"exists":true,"created_at":"$createdAt"}}""")
    private suspend fun resetReady(date: String? = serverDate) {
        server.enqueue(challenge(date)); sessions.discoverPasswordReset()
        assertEquals("/api/v1/password-reset/challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(ResetSupport.SUPPORTED, sessions.state.value.reset.support)
        sessions.selectAuthFlow(AuthFlow.RESET)
        sessions.prepareReset()
        assertEquals(RegistrationPreparation.READY, sessions.state.value.reset.preparation)
    }

    @Test fun discoveryIsTheChallengeGetAndA404KeepsResetHidden() = runTest {
        anonymous()
        server.enqueue(error("not_found", 404)); sessions.discoverPasswordReset(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetSupport.UNSUPPORTED, sessions.state.value.reset.support)
        sessions.selectAuthFlow(AuthFlow.RESET)
        assertEquals("No reset form without a working challenge", AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        assertNull("A discovery failure isn't a session error", sessions.state.value.error)
    }

    /** #438: only a 404 says the server has no reset. Any other failure may be asked again, and then decides. */
    @Test fun aFailedDiscoveryIsUnavailableNeverUnsupportedAndCanBeAskedAgain() = runTest {
        anonymous()
        for (failure in listOf(error("internal_error", 500), error("rate_limited", 429), json("not json"))) {
            server.enqueue(failure); sessions.discoverPasswordReset(); server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals(ResetSupport.UNAVAILABLE, sessions.state.value.reset.support)
            assertNull("Not a session error", sessions.state.value.error)
        }
        sessions.selectAuthFlow(AuthFlow.RESET)
        assertEquals("No reset form without a working challenge", AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        resetReady()
    }

    @Test fun aDiscoveryAskedWhileBusyIsDroppedWithoutAGetAndTheNextAskSendsOne() = runTest {
        // #298: the repository drops the ask silently while busy; the screen asks again once the session settles.
        anonymous()
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(bootstrapBody())
            .bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val refreshing = async(Dispatchers.IO) { sessions.refresh() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        assertTrue(sessions.state.value.busy)
        sessions.discoverPasswordReset()
        assertEquals("Dropped: nothing written", ResetSupport.UNKNOWN, sessions.state.value.reset.support)
        refreshing.await()
        assertFalse(sessions.state.value.busy)
        assertEquals("No GET while busy", 2, server.requestCount)
        server.enqueue(challenge(serverDate)); sessions.discoverPasswordReset()
        assertEquals("/api/v1/password-reset/challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(ResetSupport.SUPPORTED, sessions.state.value.reset.support)
        assertEquals("Exactly one GET", 3, server.requestCount)
    }

    @Test fun aRuntimeReplacedMidDiscoveryKeepsTheOldResultOutAndTheNewRuntimeAsksOnce() = runTest {
        anonymous()
        server.enqueue(challenge(serverDate).newBuilder().bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val old = async(Dispatchers.IO) { sessions.discoverPasswordReset() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        assertEquals(ResetSupport.CHECKING, sessions.state.value.reset.support)
        val before = sessions.state.value.generation
        server.enqueue(json(bootstrapBody())); sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue("A new runtime", sessions.state.value.generation > before)
        old.await()
        assertEquals("The old runtime's result is never written into the new one", ResetSupport.UNKNOWN, sessions.state.value.reset.support)
        server.enqueue(error("not_found", 404)); sessions.discoverPasswordReset(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("The new runtime's own answer", ResetSupport.UNSUPPORTED, sessions.state.value.reset.support)
        assertEquals("One GET per runtime", 4, server.requestCount)
    }

    @Test fun theDiscoveryChallengeServesTheFirstAttemptAndEveryLaterAttemptFetchesItsOwn() = runTest {
        anonymous(); resetReady()
        assertEquals("The discovery challenge was reused, not fetched again", 1 + 1, server.requestCount)
        server.enqueue(error("reset_failed", 400))
        sessions.resetPassword("Alice", " a7k2b9qxc4mzd8rte2wnf6hp ", "new fixture password")
        val post = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/password-reset.php", post.url.encodedPath)
        val body = post.body!!.utf8()
        assertTrue(body.contains("\"recovery_key\":\"a7k2b9qxc4mzd8rte2wnf6hp\"")) // Trimmed; the server normalizes.
        assertTrue(body.contains("\"challenge_nonce\":\"$nonce\"") && body.contains("\"challenge_solution\":\"0\""))
        assertEquals("reset_failed", sessions.state.value.error?.code)
        assertNull("A refusal isn't uncertain", sessions.state.value.reset.outcome)
        // The challenge is used up: no second POST until a new one is prepared.
        sessions.resetPassword("Alice", "a7k2b9qxc4mzd8rte2wnf6hp", "new fixture password")
        assertEquals(3, server.requestCount)
        server.enqueue(challenge()); sessions.prepareReset()
        assertEquals("/api/v1/password-reset/challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.reset.preparation)
    }

    @Test fun aStaleChallengeSendsNothingAndItsNoticeSurvivesTheRenewal() = runTest {
        anonymous(); resetReady()
        val before = server.requestCount
        clock.now += 5 * 60 * 1000L // Past the reuse window: the prepared proof is stale.
        sessions.resetPassword("Alice", fixtureKey, "new fixture password")
        assertEquals("Nothing was sent", before, server.requestCount)
        assertEquals("reset_challenge_expired", sessions.state.value.error?.code)
        server.enqueue(challenge()); sessions.prepareReset(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.reset.preparation)
        assertEquals("The notice stays until the next tap", "reset_challenge_expired", sessions.state.value.error?.code)
    }

    @Test fun aCompletedResetSignsInAndHoldsTheReplacementKeyWithItsOrigin() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$b","recovery_key":"$fixtureKey"}""",
            cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(SessionPhase.AUTHENTICATED, state.phase)
        assertEquals(fixtureKey, state.registrationRecoveryKey?.value)
        assertEquals(KeyOrigin, state.recoveryKeyOrigin)
        assertNull(state.recoveryKeyUndelivered)
        assertEquals(ResetState(), state.reset)
        assertFalse("Neither key nor password reaches a string", state.toString().contains(fixtureKey) ||
            state.toString().contains("new fixture password"))
    }

    @Test fun aCompletedResetWithoutAKeyMarksTheResetKeyUndelivered() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$b"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyUndelivered)
    }

    private suspend fun uncertainResetThenSignIn(createdAt: String?, date: String? = serverDate, username: String = "alice") {
        anonymous(); resetReady(date)
        server.enqueue(error("server_error", 500))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.UNCERTAIN, sessions.state.value.reset.outcome)
        assertEquals("Never resent", 3, server.requestCount)
        server.enqueue(json(bootstrapBody())); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        clock.now += 31_000
        server.enqueue(json("""{"csrf_token":"$b","user":${userCreated(createdAt)},"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn(username, "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun anUnknownResetThatCommittedShowsTheResetNoticeAfterSignIn() = runTest {
        uncertainResetThenSignIn("2026-11-17T10:00:03+00:00")
        assertEquals("The key was created at or after the attempt's server time", KeyOrigin, sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anUnknownResetThatDidNotCommitClearsTheMarkerSilently() = runTest {
        uncertainResetThenSignIn("2026-11-08T12:00:00+00:00")
        assertNull("Signed in with the old password: the old key still works", sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anUnknownResetWithAnUnknownTimeShowsNothing() = runTest {
        uncertainResetThenSignIn(null)
        assertNull(sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anUnknownResetWithoutAServerDateShowsNothing() = runTest {
        uncertainResetThenSignIn("2026-11-17T10:00:03+00:00", date = null)
        assertNull("No Date header: nothing to compare with", sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun theDeviceClockNeverDecidesTheResetNotice() = runTest {
        // The device clock is off by days; only the server's Date and created_at count.
        clock.now = 0
        uncertainResetThenSignIn("2026-11-17T10:00:03+00:00")
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anotherUsernameNeverInheritsTheResetMarker() = runTest {
        uncertainResetThenSignIn("2026-11-17T10:00:03+00:00", username = "Bob")
        assertNull(sessions.state.value.recoveryKeyUndelivered)
    }

    private suspend fun signInAfterwards(createdAt: String) {
        server.enqueue(json(bootstrapBody())); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        clock.now += 31_000
        server.enqueue(json("""{"csrf_token":"$b","user":${userCreated(createdAt)},"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aLockdownRefusalIsDefiniteAndSetsNoMarker() = runTest {
        anonymous(); resetReady()
        server.enqueue(error("maintenance_lockdown", 503))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertNull("The contract's 503 lockdown is a refusal, not an uncertain write", sessions.state.value.reset.outcome)
        assertEquals("maintenance_lockdown", sessions.state.value.error?.code)
        signInAfterwards("2026-11-17T10:00:03+00:00")
        assertNull(sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anUncertainRecoveryCodeMarksTheResetForTheNextSignIn() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["recovery_code"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(error("server_error", 500))
        sessions.completeResetRecovery("code-1234"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.UNCERTAIN, sessions.state.value.reset.outcome)
        assertNull(sessions.state.value.reset.pending)
        signInAfterwards("2026-11-17T10:00:03+00:00")
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun anUncertainCancelMarksTheResetForTheNextSignIn() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["recovery_code"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(error("server_error", 500)); sessions.cancelReset(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.CANCEL_UNCERTAIN, sessions.state.value.reset.outcome)
        signInAfterwards("2026-11-17T10:00:03+00:00")
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyUndelivered)
    }

    @Test fun aPendingResetIsNotSignedInAndItsRecoveryCodeCompletesIt() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["passkey","recovery_code"],"expires_at":"2026-11-17T10:05:00+00:00"}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        val pending = sessions.state.value
        assertEquals("A pending reset is not signed in", SessionPhase.ANONYMOUS, pending.phase)
        assertEquals(PendingReset(listOf("passkey", "recovery_code"), "2026-11-17T10:05:00+00:00"), pending.reset.pending)
        sessions.selectAuthFlow(AuthFlow.SIGN_IN)
        assertEquals("No other flow while a reset is pending", AuthFlow.RESET, sessions.state.value.authFlow)
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$c","recovery_key":"$fixtureKey"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.completeResetRecovery(" code-1234 ")
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/password-reset/mfa-recovery.php", request.url.encodedPath)
        assertEquals("""{"code":"code-1234"}""", request.body!!.utf8())
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyOrigin)
    }

    @Test fun anExpiredPendingResetReturnsToTheFormAndAPasskeyOnlyOneOffersNoCode() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["recovery_code"],"expires_at":null}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(error("reset_not_pending", 409))
        sessions.completeResetRecovery("code-1234"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.EXPIRED, sessions.state.value.reset.outcome)
        assertNull(sessions.state.value.reset.pending)
        // A pending reset that lists only a passkey: no code request is ever sent (passkey waits for B1).
        server.enqueue(challenge()); sessions.prepareReset(); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$c","methods":["passkey"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        val before = server.requestCount
        sessions.completeResetRecovery("code-1234")
        assertEquals(before, server.requestCount)
    }

    @Test fun onlyAnAcknowledgedCancelMeansNothingChanged() = runTest {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["recovery_code"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("""{"status":"cancelled","csrf_token":"$c"}"""))
        sessions.cancelReset()
        assertEquals("/api/v1/password-reset/cancel.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(ResetOutcome.CANCELLED, sessions.state.value.reset.outcome)
        assertEquals(AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        assertNull(sessions.state.value.reset.pending)
    }

    private suspend fun uncertainCancel(reply: mockwebserver3.MockResponse) {
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["recovery_code"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        val before = server.requestCount
        server.enqueue(reply); sessions.cancelReset(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.CANCEL_UNCERTAIN, sessions.state.value.reset.outcome)
        assertEquals("One cancel, never retried", before + 1, server.requestCount)
    }

    @Test fun aCancelThatFindsNoPendingResetIsUncertain() = runTest { uncertainCancel(error("reset_not_pending", 409)) }

    @Test fun aFailedCancelIsUncertainAndNeverRetried() = runTest { uncertainCancel(error("server_error", 503)) }

    @Test fun registrationAdoptsServerAssignedRolesAndRotatedCredentials() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":${user.replace("member", "super_admin")}}""", 201,
            "SITE=registered; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/register.php", request.url.encodedPath)
        assertEquals(a, request.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(listOf("super_admin"), sessions.state.value.user!!.roles)
        assertTrue(vault.saved!!.cookies.single().contains("registered"))
    }

    /** #426 A5 replaces "requires explicit refresh": the refused proof is consumed and a fresh check is prepared at once. */
    @Test fun rejectedRegistrationConsumesProofAndPreparesAFreshCheck() = runTest {
        anonymous()
        registrationReady("""{"nonce":"${"a".repeat(32)}","bits":0}""")
        server.enqueue(error("registration_too_fast", 400))
        server.enqueue(json("""{"challenge":{"nonce":"${"b".repeat(32)}","bits":0}}"""))
        sessions.register("Alice", "fixture-password", "1990-05-12")
        assertEquals("/api/v1/register.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals("/api/v1/registration-challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals("The refusal stays beside the form", "registration_too_fast", sessions.state.value.error?.code)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertFalse(sessions.state.value.refreshRequired)
        // The next Create sends the fresh proof, never the consumed one.
        server.enqueue(error("registration_too_fast", 400))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "fixture-password", "1990-05-12")
        val again = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/register.php", again.url.encodedPath)
        assertTrue(again.body!!.utf8().contains("b".repeat(32)))
        assertFalse(again.body!!.utf8().contains("a".repeat(32)))
        assertNull(vault.saved)
    }

    @Test fun registrationHonorsRateLimitAcrossChallengeRefresh() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(error("rate_limited", 429))
        sessions.register("Alice", "fixture-password", null)
        val count = server.requestCount
        sessions.prepareRegistration()
        assertEquals(count, server.requestCount)
        clock.now += 31_000
        server.takeRequest()
        registrationReady()
    }

    /**
     * #426 B (TL): an expired local proof is never sent. Nothing went out, so a fresh check follows at once, as after a
     * definite refusal; the notice stays and Create comes back (READY). The tap counts as an attempt.
     */
    @Test fun expiredLocalChallengeCannotBeSentOrReused() = runTest {
        anonymous()
        registrationReady()
        clock.now += 1_800_001
        server.enqueue(json("""{"challenge":null}"""))
        val before = sessions.state.value.registrationAttempt
        sessions.register("Alice", "fixture-password", null)
        assertEquals("No register POST: the next request is the fresh check", "/api/v1/registration-challenge.php",
            server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        idle()
        assertEquals("registration_challenge_expired", sessions.state.value.error!!.code)
        assertEquals("The expiry is register()'s own refusal: its line sits above Create",
            io.github.thiesi.chitchat.feature.auth.RefusalPlace.BLOCK, sessions.state.value.registrationRefusalPlace())
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertEquals(before + 1, sessions.state.value.registrationAttempt)
        assertNull("Nothing else was requested", server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    /**
     * #426 B (TL): if that fresh check fails too, the form is FAILED, which shows the Refresh anti-bot check row (the one
     * place string 7 relies on a button the person has to find). Still no register POST; the line is the check's failure.
     */
    @Test fun issue426BAFailedFreshCheckAfterAnExpiredProofLeavesTheRefreshRow() = runTest {
        anonymous()
        registrationReady()
        clock.now += 1_800_001
        server.enqueue(error("server_error", 500))
        sessions.register("Alice", "fixture-password", null)
        assertEquals("/api/v1/registration-challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        idle()
        assertEquals(RegistrationPreparation.FAILED, sessions.state.value.registration)
        assertEquals(500, sessions.state.value.error?.status)
        // TL item 4: the expiry's block line is gone (the check's failure is on the top line), not shown beside it.
        assertNull(sessions.state.value.registrationRefusalPlace())
        assertNull("No register POST", server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    /**
     * #426 B (TL): each Create tap that reaches register is one attempt (the key the form's refusal lines use); a new
     * session starts again at 0, with no error, so no stale field line can survive into another server or session.
     */
    @Test fun issue426BRegistrationAttemptCountsTapsAndResetsWithANewSession() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(error("username_taken", 409))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "fixture-password", null)
        server.takeRequest(5, TimeUnit.SECONDS); server.takeRequest(5, TimeUnit.SECONDS); idle()
        assertEquals(1L, sessions.state.value.registrationAttempt)
        val first = sessions.state.value.registrationRefusal
        assertSame("register()'s own refusal is the error", sessions.state.value.error, first)
        server.enqueue(error("username_taken", 409))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "fixture-password", null)
        server.takeRequest(5, TimeUnit.SECONDS); server.takeRequest(5, TimeUnit.SECONDS); idle()
        assertEquals("The same refusal twice is two attempts", 2L, sessions.state.value.registrationAttempt)
        assertNotSame("A new submit replaces the recorded refusal", first, sessions.state.value.registrationRefusal)
        assertSame(sessions.state.value.error, sessions.state.value.registrationRefusal)
        // TL: no stale place survives a new session (connect; invalidate and sign-out build a fresh state the same way).
        anonymous()
        assertEquals(0L, sessions.state.value.registrationAttempt)
        assertNull(sessions.state.value.error)
        assertNull(sessions.state.value.registrationRefusal)
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        assertNull(sessions.state.value.registrationRefusalPlace())
    }

    @Test fun registrationDisabledIsEnforcedBelowTheUi() = runTest {
        server.enqueue(json(bootstrapBody().replace("\"registration_enabled\":true", "\"registration_enabled\":false")))
        sessions.connect(address())
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        sessions.prepareRegistration()
        sessions.register("Alice", "fixture-password", null)
        assertEquals(AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        assertEquals(1, server.requestCount)
    }

    @Test fun cancelledFormCannotBeRepopulatedByALateChallenge() = runTest {
        anonymous()
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"challenge":null}""").bodyDelay(200, TimeUnit.MILLISECONDS).build())
        val preparation = async { sessions.prepareRegistration() }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        sessions.selectAuthFlow(AuthFlow.SIGN_IN)
        preparation.await()
        assertEquals(AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        assertEquals(RegistrationPreparation.IDLE, sessions.state.value.registration)
    }

    @Test fun malformedRegistrationSuccessWarnsThatTheAccountMayExist() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(json("""{"csrf_token":"$b","user":null}""", 201))
        sessions.register("Alice", "fixture-password", null)
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.registrationMayHaveSucceeded)
        assertNull(vault.saved)
    }

    @Test fun restorationMfaKeepsClosurePendingUntilServerConfirmedRecovery() = runTest {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","restored":false,"restoration_pending":true,"mfa_required":true,"methods":["recovery_code"]}""", 202))
        sessions.signIn("Alice", "fixture-password", restore = true)
        assertEquals("/api/v1/account/restore.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertEquals(AuthFlow.RESTORE, sessions.state.value.authFlow)
        assertFalse(sessions.state.value.accountRestored)
        assertNull(vault.saved)
        server.enqueue(json("""{"csrf_token":"$c","user":$user,"restored":true,"recovery_codes_remaining":3}""",
            cookie = "SITE=restored; Secure; HttpOnly; Path=/"))
        sessions.completeRecovery("UNUSED-FIXTURE-CODE")
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.accountRestored)
        assertEquals(3, sessions.state.value.recoveryCodesRemaining)
    }

    @Test fun expiredRestorationRemainsAnonymousAndCannotClaimRestored() = runTest {
        anonymous()
        server.enqueue(error("account_restoration_expired", 410))
        sessions.signIn("Alice", "fixture-password", restore = true)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertFalse(sessions.state.value.accountRestored)
        assertNull(vault.saved)
    }

    @Test fun pausedChallengeReturnsToIdleAndCanBeExplicitlyPreparedAgain() = runTest {
        anonymous()
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"challenge":null}""").bodyDelay(300, TimeUnit.MILLISECONDS).build())
        val preparation = async { sessions.prepareRegistration() }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        preparation.cancel()
        preparation.join()
        assertEquals(RegistrationPreparation.IDLE, sessions.state.value.registration)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        registrationReady()
    }

    @Test fun serverRegistrationDisableRemovesTheStaleUiCapability() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(error("registration_disabled", 403))
        sessions.register("Alice", "fixture-password", null)
        assertFalse(sessions.state.value.public!!.registrationEnabled)
        val count = server.requestCount
        sessions.prepareRegistration()
        assertEquals(count, server.requestCount)
    }

    @Test fun signOutWhileRegistrationIsInFlightCannotRestoreLateCredentials() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(MockResponse.Builder().code(201).addHeader("Content-Type", "application/json")
            .addHeader("Set-Cookie", "SITE=late; Secure; HttpOnly; Path=/")
            .body("""{"csrf_token":"$b","user":$user}""").bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val registration = async { sessions.register("Alice", "fixture-password", null) }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertFalse(sessions.state.value.canChangeServer)
        server.enqueue(error("csrf_failed", 403))
        sessions.signOut()
        registration.await()
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
        assertNull(sessions.state.value.user)
    }

    @Test fun ambiguousRegistrationReconcilesAuthoritativelyWithoutReplayingTheWrite() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(json("""{"error":{"code":"internal_error","message":"fixture failure"}}""", 500,
            "SITE=created; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "fixture-password", null)
        server.takeRequest()
        assertTrue(sessions.state.value.registrationMayHaveSucceeded)
        assertTrue(sessions.state.value.refreshRequired)
        server.enqueue(json(bootstrapBody(user, c)))
        sessions.refresh()
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", request.method)
        assertEquals("/api/v1/session.php", request.url.encodedPath)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertFalse(sessions.state.value.registrationMayHaveSucceeded)
        assertNotNull(vault.saved)
    }

    @Test fun protectedStepUpRejectionIsNotGlobalLogoutOrAnAutomaticRetry() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(error("step_up_required", 403))
        val failure = try { access.export(); error("Expected step-up") }
            catch (failure: io.github.thiesi.chitchat.core.network.ApiFailure) { failure }
        assertEquals("step_up_required", failure.code)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertNull(sessions.state.value.error)
        assertFalse(sessions.state.value.refreshRequired)
        assertEquals(3, server.requestCount)
    }

    @Test fun authenticatedResource401InvalidatesAllCapturedCapabilities() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(error("authentication_required", 401))
        try { access.verificationMethods(); fail("Expected invalidation") }
        catch (_: io.github.thiesi.chitchat.core.network.ApiFailure) { }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
        try { access.ensureCurrent(); fail("Expected stale capability") }
        catch (_: kotlinx.coroutines.CancellationException) { }
    }

    @Test fun capturedCapabilityCannotBypassRateLimitOrLifetime() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "45")
            .body("""{"error":{"code":"rate_limited","message":"fixture"}}""").build())
        repeat(2) {
            try { access.verifyPassword("fixture"); fail("Expected rate limit") }
            catch (failure: io.github.thiesi.chitchat.core.network.ApiFailure) { assertEquals(429, failure.status) }
        }
        assertEquals(3, server.requestCount)
        clock.now += 31L * 24 * 60 * 60 * 1000
        try { access.export(); fail("Expected lifetime expiry") }
        catch (failure: io.github.thiesi.chitchat.core.network.ApiFailure) {
            assertEquals(io.github.thiesi.chitchat.core.network.FailureKind.EXPIRED, failure.kind)
        }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertEquals(3, server.requestCount)
    }

    @Test fun recoveryStepUpUpdatesTheSharedRemainingCountWithoutChangingAccount() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(json("""{"security":{"privileged_step_up":{"active":true,"method":"recovery_code","verified_at":"2026-10-20T00:00:00Z","expires_at":"2026-10-20T00:10:00Z","max_age_seconds":600}},"recovery_codes_remaining":6}"""))
        assertEquals(6, access.verifyRecovery(" UNUSED-FIXTURE-CODE "))
        val request = server.takeRequest()
        assertEquals("/api/v1/mfa/step-up-recovery.php", request.url.encodedPath)
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals("""{"recovery_code":"UNUSED-FIXTURE-CODE"}""", request.body!!.utf8())
        assertEquals(6, sessions.state.value.recoveryCodesRemaining)
        assertEquals(7L, vault.saved!!.userId)
    }

    @Test fun logoutRetiresCapturedResourceCapabilitiesBeforeAnyFurtherRequest() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut()
        val count = server.requestCount
        try { access.export(); fail("Expected stale capability") }
        catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(count, server.requestCount)
        assertNull(vault.saved)
    }

    @Test fun logoutDuringExportDiscardsLatePrivateContent() = runTest {
        login()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"filename":"fixture.json","export":{"format":{"name":"chitchat-personal-data-export","version":1},"account":{"id":7}}}""")
            .bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val pending = async { runCatching { access.export() } }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}"""))
        sessions.signOut()
        assertTrue(pending.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    private val roomFixture = """{"id":42,"key":"general","name":"Fixture","info_line":"","visibility":"public","minimum_age":0,"inactivity_timeout_seconds":0,"created_by":7,"member_role":"member","invited":false,"guest_access":"none"}"""

    @Test fun roomRepositorySharesCookieCsrfAndResourceErrorsDoNotLogOut() = runTest {
        login()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        server.enqueue(json("""{"rooms":[$roomFixture]}"""))
        assertEquals(42L, rooms.list().single().id)
        assertEquals("SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        server.enqueue(error("minimum_age_not_met", 403))
        try { rooms.join(42); fail("Expected age restriction") } catch (failure: ApiFailure) { assertEquals("minimum_age_not_met", failure.code) }
        assertEquals(b, server.takeRequest(5, TimeUnit.SECONDS)!!.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertFalse(sessions.state.value.refreshRequired)
        server.enqueue(error("unauthenticated", 401))
        try { rooms.detail(42); fail("Expected invalidation") } catch (_: ApiFailure) { }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    @Test fun lateRoomListCannotRepopulateAfterLogout() = runTest {
        login()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"rooms":[$roomFixture]}""").bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val pending = async { runCatching { rooms.list() } }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertTrue(pending.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    @Test fun roomCsrfFailureRequiresRefreshAndDoesNotReplayJoin() = runTest {
        login()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        server.enqueue(error("csrf_failed", 403))
        try { rooms.join(42); fail("Expected CSRF refresh") } catch (_: ApiFailure) { }
        val requests = server.requestCount
        assertTrue(sessions.state.value.refreshRequired)
        try { rooms.join(42); fail("Expected guarded retry") } catch (_: ApiFailure) { }
        assertEquals(requests, server.requestCount)
    }

    @Test fun roomCreationCsrfFailureRequiresRefreshAndNeverReplaysPost() = runTest {
        login()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        val input = io.github.thiesi.chitchat.core.rooms.CreateRoom("general", "General", "", "public", 0, 0, "none")
        server.enqueue(error("csrf_failed", 403))
        try { rooms.create(input); fail("Expected CSRF refresh") } catch (failure: ApiFailure) {
            assertEquals("csrf_failed", failure.code)
        }
        val requests = server.requestCount
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.refreshRequired)
        try { rooms.create(input); fail("Expected guarded retry") } catch (_: ApiFailure) { }
        assertEquals(requests, server.requestCount)
    }

    @Test fun roomCreationUnauthorizedResponseInvalidatesAndClearsSession() = runTest {
        login()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        server.enqueue(error("unauthenticated", 401))
        try {
            rooms.create(io.github.thiesi.chitchat.core.rooms.CreateRoom("general", "General", "", "public", 0, 0, "none"))
            fail("Expected invalidation")
        } catch (failure: ApiFailure) { assertEquals(401, failure.status) }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    @Test fun conversationContextRefreshesPolicyAndUsesListReadMuteMetadataWithRotatedCsrf() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val globalMute = """{"id":1,"scope":"everywhere","room_id":null,"expires_at":null,"reason":"Private moderation reason"}"""
        val policy = bootstrapBody(user, c).dropLast(1) + """, "ignored_user_ids":[8],"muted_everywhere":$globalMute,"preferences":{"date_locale":"de-DE","hour_cycle":"h23"}}"""
        server.enqueue(json(policy))
        server.enqueue(json("""{"rooms":[${roomFixture.dropLast(1)},"last_read_message_id":0,"unread_count":2}]}"""))
        val context = conversations.context(42)
        assertEquals(setOf(8L), context.policy.ignoredUserIds); assertEquals("de-DE", context.policy.display.dateLocale)
        assertEquals(0L, context.room.lastReadMessageId); assertEquals(2, context.room.unreadCount)
        assertEquals("Private moderation reason", context.mute?.reason)
        assertEquals("/api/v1/session.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals("SITE=auth", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        server.enqueue(json("""{"last_read_message_id":80}"""))
        assertEquals(80L, conversations.read(42, 80))
        assertEquals(c, server.takeRequest(5, TimeUnit.SECONDS)!!.headers["X-CSRF-Token"])
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertNull(sessions.state.value.chatPolicy)
    }

    @Test fun conversationResourceDenialStaysLocalButUnauthorizedReadClearsPrivateState() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(error("room_forbidden", 403))
        try { conversations.history(42); fail("Expected private-room denial") } catch (failure: ApiFailure) { assertEquals(403, failure.status) }
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        server.enqueue(error("unauthenticated", 401))
        try { conversations.read(42, 80); fail("Expected invalidation") } catch (_: ApiFailure) { }
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(sessions.state.value.chatPolicy); assertNull(vault.saved)
    }

    @Test fun conversationSendCsrfFailureNeedsExplicitRefreshWithoutReplay() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(error("csrf_failed", 403))
        try { conversations.send(42, "Private fixture"); fail("Expected refresh") } catch (_: ApiFailure) { }
        val count = server.requestCount
        assertTrue(sessions.state.value.refreshRequired)
        try { conversations.send(42, "Private fixture"); fail("Expected guarded send") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
    }

    // #447: an invalidation sync's read (fresh = false) joins a running bootstrap and never starts one.
    private val policyWith8 get() = bootstrapBody(user, c).dropLast(1) + """, "ignored_user_ids":[8]}"""
    private val roomList = """{"rooms":[${roomFixture.dropLast(1)},"last_read_message_id":0,"unread_count":2}]}"""
    private fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))

    @Test fun anInvalidationReadNeverStartsABootstrapAndReadsTheCurrentPolicy() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(json(policyWith8)); sessions.refresh(); take()
        val count = server.requestCount
        server.enqueue(json(roomList))
        assertEquals(setOf(8L), conversations.context(42, fresh = false).policy.ignoredUserIds)
        assertEquals("/api/v1/rooms/list.php", take().url.encodedPath)
        assertEquals("No session.php", count + 1, server.requestCount)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun anInvalidationReadJoinsABootstrapAlreadyRunningAndUsesItsPolicy() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(json(policyWith8)); sessions.refresh(); take()
        val count = server.requestCount
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c).dropLast(1) + """, "ignored_user_ids":[9]}""").bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val running = async { sessions.refresh() }
        assertEquals("/api/v1/session.php", withContext(Dispatchers.IO) { take() }.url.encodedPath)
        assertTrue(sessions.state.value.busy)
        server.enqueue(json(roomList))
        val joined = async { conversations.context(42, fresh = false) }
        running.await()
        assertEquals("The joined bootstrap's policy", setOf(9L), joined.await().policy.ignoredUserIds)
        assertEquals("/api/v1/rooms/list.php", withContext(Dispatchers.IO) { take() }.url.encodedPath)
        assertEquals("One session.php, shared", count + 2, server.requestCount)
    }

    /**
     * #447 (TL's (B)): a needed refresh (here failed()'s csrf_failed, SessionRepository's csrf = null always comes with the
     * flag) refuses invalidation and fresh reads alike with no request; an ordinary refresh heals it.
     */
    @Test fun aNeededRefreshRefusesInvalidationAndFreshReadsAlikeUntilAnOrdinaryRefreshHealsIt() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(json(policyWith8)); sessions.refresh(); take()
        server.enqueue(error("csrf_failed", 403))
        try { conversations.send(42, "Private fixture"); fail("Expected refresh") } catch (_: ApiFailure) { }
        take()
        assertTrue(sessions.state.value.refreshRequired)
        val count = server.requestCount
        for (fresh in listOf(false, true)) {
            try { conversations.context(42, fresh); fail("Expected the flag refusal, fresh = $fresh") }
            catch (failure: ApiFailure) { assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, failure.code) }
        }
        assertEquals("Neither read sent anything", count, server.requestCount)
        server.enqueue(json(policyWith8)); sessions.refresh(); take()
        assertFalse(sessions.state.value.refreshRequired)
        server.enqueue(json(roomList))
        assertEquals(setOf(8L), conversations.context(42, fresh = false).policy.ignoredUserIds)
        assertEquals("/api/v1/rooms/list.php", take().url.encodedPath)
    }

    /**
     * #442 (b), kept by design: a held access whose token another call cleared (a server csrf_failed: failLocked sets
     * refreshRequired and drops the token together) meets authorized()'s flag refusal, which sits before the token check
     * in the same lock. So it's the typed session_refresh_required (definite, nothing sent), never the token-changed
     * cancellation.
     */
    @Test fun issue442BAClearedTokenReachesTheFlagRefusalBeforeTheTokenCheck() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val held = sessions.openAccess()
        assertNotNull("The held access has a token", held.csrf)
        server.enqueue(error("csrf_failed", 403))
        try { conversations.send(42, "Private fixture"); fail("Expected refresh") } catch (_: ApiFailure) { }
        take()
        assertTrue(sessions.state.value.refreshRequired)
        val count = server.requestCount
        val failure: ApiFailure = try { sessions.authorized(held) { verificationMethods() }; throw AssertionError("Expected the flag refusal") }
            catch (refused: ApiFailure) { refused }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw AssertionError("Reached the token check: $cancelled") }
        assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, failure.code)
        assertTrue(failure.isLocalRefusal())
        assertEquals("No request reached the server", count, server.requestCount)
    }

    /**
     * #449: only the refusal while the session is busy (a bootstrap or a policy write running) carries sessionBusy; nothing is
     * sent. #442: it's the session_not_ready local refusal, never EXPIRED. A needed refresh and a signed-out session refuse
     * without it; signed out stays EXPIRED.
     */
    @Test fun onlyTheRefusalWhileTheSessionIsBusyCarriesTheBusyMarker() = runTest {
        login()
        suspend fun refused() = runCatching { sessions.openAccess() }.exceptionOrNull() as ApiFailure
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c)).bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val running = async { sessions.refresh() }
        assertEquals("/api/v1/session.php", withContext(Dispatchers.IO) { take() }.url.encodedPath)
        assertTrue(sessions.state.value.busy)
        var count = server.requestCount
        refused().let { assertEquals(LocalRefusal.SESSION_NOT_READY, it.code); assertNull(it.status)
            assertTrue(it.isLocalRefusal()); assertTrue("During a bootstrap", it.sessionBusy) }
        assertEquals("Nothing sent", count, server.requestCount)
        running.await(); assertFalse(sessions.state.value.busy)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"share_typing":false}""").bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val write = async { sessions.setTypingPreference(false) }
        assertEquals("POST", withContext(Dispatchers.IO) { take() }.method)
        assertTrue(sessions.state.value.busy)
        count = server.requestCount
        refused().let { assertEquals(LocalRefusal.SESSION_NOT_READY, it.code); assertTrue("During a policy write", it.sessionBusy) }
        assertEquals("Nothing sent", count, server.requestCount)
        write.await(); assertFalse(sessions.state.value.busy)
        sessions.openAccess() // Ready again: no refusal at all.
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(error("csrf_failed", 403))
        try { conversations.send(42, "Private fixture"); fail("Expected refresh") } catch (_: ApiFailure) { }
        take(); assertTrue(sessions.state.value.refreshRequired)
        assertFalse("A needed refresh", refused().sessionBusy)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        refused().let { assertEquals(FailureKind.EXPIRED, it.kind); assertFalse("Signed out", it.sessionBusy) }
    }

    /** #447, TL condition 3: without a sync's bootstrap, a 401 on an invalidation read still ends the session. */
    @Test fun aSessionEndedOnAnInvalidationReadTakesTheSessionEndedPath() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        server.enqueue(json(policyWith8)); sessions.refresh(); take()
        server.enqueue(error("unauthenticated", 401))
        try { conversations.context(42, fresh = false); fail("Expected invalidation") } catch (_: ApiFailure) { }
        assertEquals("/api/v1/rooms/list.php", take().url.encodedPath)
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(sessions.state.value.chatPolicy); assertNull(vault.saved)
    }

    @Test fun delayedConversationPolicyCannotRepopulateAfterLogout() = runTest {
        login()
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val policy = bootstrapBody(user, c).dropLast(1) + """, "ignored_user_ids":[8]}"""
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(policy).bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val pending = async { runCatching { conversations.context(42) } }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertTrue(pending.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertNull(sessions.state.value.chatPolicy); assertNull(vault.saved)
    }

    @Test fun capabilityAcquisitionCannotUpgradeAnExpectedIdentityButAllowsOrdinaryTokenRefresh() = runTest {
        login()
        val original = sessions.state.value
        server.enqueue(json(bootstrapBody(user, c)))
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(c, sessions.openAccess(original).csrf)
        server.enqueue(json(bootstrapBody(user.replace("\"session_version\":2", "\"session_version\":3"), b)))
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        try { sessions.openAccess(original); fail("A queued identity must not gain the replacement session") }
        catch (_: CancellationException) { }
        assertEquals(3, sessions.openAccess().sessionVersion)
        val prior = sessions.state.value
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        server.takeRequest(5, TimeUnit.SECONDS)
        login()
        try { sessions.openAccess(prior); fail("A new generation must not replace the requested capability") }
        catch (_: CancellationException) { }
    }

    private fun typingBootstrap(shared: Boolean) = json(bootstrapBody(user, c).dropLast(1) + ",\"share_typing\":$shared}")

    @Test fun typingSignalSharesCookieCsrfAndUnknownConsentDoesNotContactOrValidateServer() = runTest {
        login()
        val typing = io.github.thiesi.chitchat.core.typing.SessionTypingRepository(sessions)
        val target = io.github.thiesi.chitchat.core.typing.TypingTarget.Room(42)
        val count = server.requestCount
        val validated = vault.saved!!.lastValidatedAt
        clock.now += 1000
        assertFalse(typing.signal(sessions.state.value, target))
        assertEquals(count, server.requestCount); assertEquals(validated, vault.saved!!.lastValidatedAt)
        server.enqueue(typingBootstrap(true)); sessions.refresh(); server.takeRequest()
        server.enqueue(json("""{"signalled":false}"""))
        assertFalse(typing.signal(sessions.state.value, target))
        val request = server.takeRequest()
        assertEquals("/api/v1/typing.php", request.url.encodedPath)
        assertEquals("SITE=auth", request.headers["Cookie"]); assertEquals(c, request.headers["X-CSRF-Token"])
        assertEquals("""{"room_id":42}""", request.body!!.utf8())
    }

    @Test fun typingSignalCsrfFailureRequiresRevalidationAndNeverReplaysEphemeralPost() = runTest {
        login(); server.enqueue(typingBootstrap(true)); sessions.refresh(); server.takeRequest()
        val typing = io.github.thiesi.chitchat.core.typing.SessionTypingRepository(sessions)
        val expected = sessions.state.value
        server.enqueue(error("csrf_failed", 403))
        try { typing.signal(expected, io.github.thiesi.chitchat.core.typing.TypingTarget.Direct(8)); fail("Expected CSRF failure") }
        catch (failure: ApiFailure) { assertEquals("csrf_failed", failure.code) }
        server.takeRequest(); assertTrue(sessions.state.value.refreshRequired)
        val count = server.requestCount
        try { typing.signal(expected, io.github.thiesi.chitchat.core.typing.TypingTarget.Direct(8)); fail("Must revalidate") }
        catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
    }

    @Test fun typingPreferenceUsesSessionCsrfAndPublishesOnlyTheConfirmedValue() = runTest {
        login(); assertNull(sessions.state.value.shareTyping)
        server.enqueue(typingBootstrap(true)); sessions.refresh(); server.takeRequest()
        assertEquals(true, sessions.state.value.shareTyping)
        server.enqueue(json("""{"share_typing":false}"""))
        assertFalse(sessions.setTypingPreference(true))
        val request = server.takeRequest()
        assertEquals(c, request.headers["X-CSRF-Token"])
        assertEquals("SITE=auth", request.headers["Cookie"])
        assertEquals("/api/v1/account/typing.php", request.url.encodedPath)
        assertEquals(false, sessions.state.value.shareTyping)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun cancelledTypingPreferenceReleasesBusyRequiresRevalidationAndNeverReplays() = runTest {
        login()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"share_typing":false}""").bodyDelay(2, TimeUnit.SECONDS).build())
        val write = async { sessions.setTypingPreference(false) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertTrue(sessions.state.value.busy); assertNull(sessions.state.value.shareTyping)
        write.cancel(); write.join()
        assertFalse(sessions.state.value.busy); assertTrue(sessions.state.value.refreshRequired)
        assertNull(sessions.state.value.shareTyping)
        val count = server.requestCount
        try { sessions.setTypingPreference(false); fail("Must revalidate") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
        server.enqueue(typingBootstrap(false)); sessions.refresh(); server.takeRequest()
        assertEquals(false, sessions.state.value.shareTyping)
    }

    @Test fun typingPostAndBootstrapDoNotRaceOrOverwriteOneAnother() = runTest {
        login()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"share_typing":false}""").bodyDelay(300, TimeUnit.MILLISECONDS).build())
        val write = async { sessions.setTypingPreference(false) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val count = server.requestCount
        sessions.refresh(); assertEquals(count, server.requestCount)
        assertFalse(write.await()); assertEquals(false, sessions.state.value.shareTyping)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c)).bodyDelay(300, TimeUnit.MILLISECONDS).build())
        val refresh = async { sessions.refresh() }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        try { sessions.setTypingPreference(true); fail("Must not race bootstrap") } catch (_: ApiFailure) { }
        assertEquals(count + 1, server.requestCount); refresh.await()
        assertNull(sessions.state.value.shareTyping)
    }

    @Test fun unrelatedFailureCannotUnlockRefreshWhileTypingPostIsStillRunning() = runTest {
        login(); val existing = sessions.openAccess()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"share_typing":false}""").bodyDelay(2, TimeUnit.SECONDS).build())
        val write = async { sessions.setTypingPreference(false) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(error("rate_limited", 429))
        try { sessions.authorized(existing) { verificationMethods() }; fail("Expected unrelated failure") }
        catch (failure: ApiFailure) { assertEquals(429, failure.status) }
        server.takeRequest()
        assertFalse(sessions.state.value.busy) // Global error presentation is not an operation lock.
        val count = server.requestCount
        sessions.refresh(); assertEquals(count, server.requestCount)
        assertFalse(write.await()); assertEquals(false, sessions.state.value.shareTyping)
    }

    @Test fun unrelatedFailureCannotUnlockTypingPostWhileBootstrapIsStillRunning() = runTest {
        login(); val existing = sessions.openAccess()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c).dropLast(1) + ",\"share_typing\":true}")
            .bodyDelay(2, TimeUnit.SECONDS).build())
        val refresh = async { sessions.refresh() }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(error("rate_limited", 429))
        try { sessions.authorized(existing) { verificationMethods() }; fail("Expected unrelated failure") }
        catch (failure: ApiFailure) { assertEquals(429, failure.status) }
        server.takeRequest(); assertFalse(sessions.state.value.busy)
        clock.now += 31_000 // Eliminate cooldown as the reason for denying the competing write.
        val count = server.requestCount
        try { sessions.setTypingPreference(false); fail("Bootstrap still owns the runtime gate") }
        catch (failure: ApiFailure) { assertEquals(LocalRefusal.SESSION_NOT_READY, failure.code); assertTrue(failure.sessionBusy) }
        assertEquals(count, server.requestCount); refresh.await()
        assertEquals(true, sessions.state.value.shareTyping)
    }

    @Test fun lateTypingReplyCannotRepopulateSignedOutState() = runTest {
        login()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"share_typing":true}""").bodyDelay(500, TimeUnit.MILLISECONDS).build())
        val write = async { runCatching { sessions.setTypingPreference(true) } }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertTrue(write.await().exceptionOrNull() is CancellationException)
        assertNull(sessions.state.value.shareTyping); assertNull(sessions.state.value.user)
        assertFalse(sessions.state.value.busy); assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
    }

    @Test fun typingCsrfFailureIsUnknownAndRequiresGetNotPostReplay() = runTest {
        login(); server.enqueue(error("csrf_failed", 403))
        try { sessions.setTypingPreference(false); fail("Expected CSRF failure") } catch (_: ApiFailure) { }
        assertNull(sessions.state.value.shareTyping); assertFalse(sessions.state.value.busy)
        assertTrue(sessions.state.value.refreshRequired)
        val count = server.requestCount
        try { sessions.setTypingPreference(false); fail("Expected guarded retry") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
    }

    private suspend fun ignoreReady() {
        login()
        server.enqueue(json(bootstrapBody(user, c).dropLast(1) + ",\"ignored_user_ids\":[9],\"preferences\":{\"hour_cycle\":\"h23\"}}"))
        sessions.refresh(); server.takeRequest()
    }

    @Test fun ignorePublishesCompleteListWithOriginalCookieCsrfAndOtherPolicy() = runTest {
        ignoreReady(); val original = sessions.state.value
        server.enqueue(json("""{"ignored_user_ids":[8,10]}"""))
        assertEquals(setOf(8L, 10L), sessions.setIgnored(8, true, original))
        val request = server.takeRequest()
        assertEquals(c, request.headers["X-CSRF-Token"])
        assertEquals("SITE=auth", request.headers["Cookie"])
        assertEquals(setOf(8L, 10L), sessions.state.value.chatPolicy!!.ignoredUserIds)
        assertEquals("h23", sessions.state.value.chatPolicy!!.display.hourCycle)
        assertFalse(sessions.state.value.busy); assertFalse(sessions.state.value.refreshRequired)
        val count = server.requestCount
        try { sessions.setIgnored(7, true, sessions.state.value); fail("No self-ignore") }
        catch (failure: ApiFailure) { assertEquals(400, failure.status) }
        assertEquals(count, server.requestCount)
    }

    @Test fun aDateFormatIsShownOnceTheServerConfirmsItAndKeepsTheOtherPolicy() = runTest {
        ignoreReady(); val original = sessions.state.value
        val german = io.github.thiesi.chitchat.core.conversation.DisplayPreferences("de-DE", "h23")
        server.enqueue(error("validation_error", 400))
        try { sessions.setDisplayPreferences(german, original); fail("Refused") }
        catch (failure: ApiFailure) { assertEquals(400, failure.status) }
        assertEquals("/api/v1/account/display-preferences.php", server.takeRequest().url.encodedPath)
        assertEquals("The old choice stays", original.chatPolicy!!.display, sessions.state.value.chatPolicy!!.display)
        assertFalse("A refusal needs no session read", sessions.state.value.refreshRequired); assertFalse(sessions.state.value.busy)
        server.enqueue(json("""{"preferences":{"date_locale":"de-DE","hour_cycle":"h23"}}"""))
        assertEquals(german, sessions.setDisplayPreferences(german, sessions.state.value))
        assertEquals(c, server.takeRequest().headers["X-CSRF-Token"])
        assertEquals(german, sessions.state.value.chatPolicy!!.display)
        assertEquals(original.chatPolicy!!.ignoredUserIds, sessions.state.value.chatPolicy!!.ignoredUserIds)
        assertFalse(sessions.state.value.busy); assertFalse(sessions.state.value.refreshRequired)
    }

    @Test fun aCancelledDateFormatAsksForASessionReadAndIsNeverSentAgain() = runTest {
        ignoreReady(); val shown = sessions.state.value.chatPolicy!!.display
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"preferences":{"date_locale":"de-DE","hour_cycle":null}}""").bodyDelay(2, TimeUnit.SECONDS).build())
        val write = async { sessions.setDisplayPreferences(io.github.thiesi.chitchat.core.conversation.DisplayPreferences("de-DE"), sessions.state.value) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val count = server.requestCount
        sessions.refresh(); assertEquals("No session read while it runs", count, server.requestCount)
        write.cancel(); write.join()
        assertFalse(sessions.state.value.busy); assertTrue(sessions.state.value.refreshRequired)
        assertEquals(shown, sessions.state.value.chatPolicy!!.display); assertEquals(count, server.requestCount)
    }

    @Test fun ignoreRequiresKnownPolicyAndOriginalSession() = runTest {
        login(); val unknown = sessions.state.value
        val count = server.requestCount
        // #442 (TL): still connecting, never "expired", and no sessionBusy (no update is running for a sync to wait for).
        try { sessions.setIgnored(8, true, unknown); fail("Unknown is not an empty list") }
        catch (failure: ApiFailure) { assertEquals(LocalRefusal.SESSION_NOT_READY, failure.code); assertFalse(failure.sessionBusy) }
        assertEquals(count, server.requestCount)
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        try { sessions.setIgnored(8, true, unknown); fail("Stale callback") } catch (_: Exception) { }
        assertEquals(count + 1, server.requestCount)
    }

    @Test fun cancelledIgnoreRequiresExplicitGetAndNeverReplays() = runTest {
        ignoreReady()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"ignored_user_ids":[8]}""").bodyDelay(2, TimeUnit.SECONDS).build())
        val write = async { sessions.setIgnored(8, true, sessions.state.value) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        write.cancel(); write.join()
        assertFalse(sessions.state.value.busy); assertTrue(sessions.state.value.refreshRequired)
        assertEquals(setOf(9L), sessions.state.value.chatPolicy!!.ignoredUserIds)
        val count = server.requestCount
        try { sessions.setIgnored(8, true, sessions.state.value); fail("Requires reconciliation") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
        server.enqueue(json(bootstrapBody(user, c).dropLast(1) + ",\"ignored_user_ids\":[8]}"))
        sessions.refresh(); assertEquals("GET", server.takeRequest().method)
        assertEquals(setOf(8L), sessions.state.value.chatPolicy!!.ignoredUserIds)
    }

    @Test fun ignoreSharesRuntimeGateWithTypingEvenIfUnrelatedErrorClearsBusy() = runTest {
        ignoreReady(); val existing = sessions.openAccess()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"ignored_user_ids":[8]}""").bodyDelay(2, TimeUnit.SECONDS).build())
        val write = async { sessions.setIgnored(8, true, sessions.state.value) }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(error("rate_limited", 429))
        try { sessions.authorized(existing) { verificationMethods() }; fail("Unrelated failure") } catch (_: ApiFailure) { }
        server.takeRequest(); clock.now += 31_000
        assertFalse(sessions.state.value.busy)
        val count = server.requestCount
        sessions.refresh()
        try { sessions.setTypingPreference(false); fail("Ignore still owns runtime gate") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
        assertEquals(setOf(8L), write.await())
    }

    @Test fun lateIgnoreCannotRepopulateSignedOutPolicy() = runTest {
        ignoreReady(); val expected = sessions.state.value
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body("""{"ignored_user_ids":[8]}""").bodyDelay(500, TimeUnit.MILLISECONDS).build())
        val write = async { runCatching { sessions.setIgnored(8, true, expected) } }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertTrue(write.await().exceptionOrNull() is CancellationException)
        assertNull(sessions.state.value.user); assertNull(sessions.state.value.chatPolicy)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun bootstrapStillBlocksIgnoreAfterUnrelatedErrorClearsBusy() = runTest {
        ignoreReady(); val existing = sessions.openAccess()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c).dropLast(1) + ",\"ignored_user_ids\":[9]}")
            .bodyDelay(2, TimeUnit.SECONDS).build())
        val refresh = async { sessions.refresh() }
        kotlinx.coroutines.yield(); assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(error("rate_limited", 429))
        try { sessions.authorized(existing) { verificationMethods() }; fail("Unrelated failure") } catch (_: ApiFailure) { }
        server.takeRequest(); clock.now += 31_000
        assertFalse(sessions.state.value.busy)
        val count = server.requestCount
        try { sessions.setIgnored(8, true, sessions.state.value); fail("Bootstrap owns runtime gate") }
        catch (failure: ApiFailure) { assertEquals(LocalRefusal.SESSION_NOT_READY, failure.code); assertTrue(failure.sessionBusy) }
        assertEquals(count, server.requestCount); refresh.await()
    }

    @Test fun failedIgnorePreservesLastConfirmedListAndRequiresExplicitGetBeforeRetry() = runTest {
        ignoreReady(); server.enqueue(error("csrf_failed", 403))
        try { sessions.setIgnored(8, true, sessions.state.value); fail("Server refusal") } catch (_: ApiFailure) { }
        assertFalse(sessions.state.value.busy); assertTrue(sessions.state.value.refreshRequired)
        assertEquals(setOf(9L), sessions.state.value.chatPolicy!!.ignoredUserIds)
        val count = server.requestCount
        try { sessions.setIgnored(8, true, sessions.state.value); fail("No POST replay") } catch (_: ApiFailure) { }
        assertEquals(count, server.requestCount)
        server.enqueue(json(bootstrapBody(user, c).dropLast(1) + ",\"ignored_user_ids\":[8]}"))
        sessions.refresh(); server.takeRequest() // Drain the original POST, not a retry.
        assertEquals("GET", server.takeRequest().method)
        assertEquals(setOf(8L), sessions.state.value.chatPolicy!!.ignoredUserIds)
        assertFalse(sessions.state.value.refreshRequired)
    }

    /** Guard (#442, M4c3a): a server refusal that doesn't flag the session itself still forces the explicit GET. */
    @Test fun issue442AServerRefusedIgnoreStillForcesARefresh() = runTest {
        ignoreReady(); server.enqueue(error("user_not_found", 404))
        try { sessions.setIgnored(8, true, sessions.state.value); fail("Server refusal") } catch (_: ApiFailure) { }
        assertFalse(sessions.state.value.busy); assertTrue("Explicit GET first", sessions.state.value.refreshRequired)
        assertEquals(setOf(9L), sessions.state.value.chatPolicy!!.ignoredUserIds)
    }

    /**
     * #442 (Auth pin): the not-ready refusal never lands in state.error, the only input of AuthScreen's line (failLocked
     * and invalidate set it); the session stays signed in and nothing is sent.
     */
    @Test fun issue442ANotReadyRefusalNeverReachesTheAuthLine() = runTest {
        login(); assertNull(sessions.state.value.error)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(bootstrapBody(user, c)).bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val running = async { sessions.refresh() }
        assertEquals("/api/v1/session.php", withContext(Dispatchers.IO) { take() }.url.encodedPath)
        val count = server.requestCount
        val refused = runCatching { sessions.openAccess() }.exceptionOrNull() as ApiFailure
        assertEquals(LocalRefusal.SESSION_NOT_READY, refused.code)
        assertNull("Never the auth line's input", sessions.state.value.error)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals("Nothing sent", count, server.requestCount)
        running.await(); assertNull(sessions.state.value.error)
    }

    @Test fun retiringTheDraftCannotFreeBytesHeldByAnActualUploadWriter() = retiringDraftDuringUpload(direct = false)
    @Test fun retiringTheDraftCannotFreeBytesHeldByAnActualDirectUploadWriter() = retiringDraftDuringUpload(direct = true)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun retiringDraftDuringUpload(direct: Boolean) = runTest {
        val entered = java.util.concurrent.CountDownLatch(1)
        val finish = java.util.concurrent.CountDownLatch(1)
        val uploadAttempts = java.util.concurrent.atomic.AtomicInteger()
        client = client.newBuilder().addNetworkInterceptor { chain ->
            val request = chain.request()
            if (!request.url.encodedPath.endsWith("attachments/upload.php")) return@addNetworkInterceptor chain.proceed(request)
            uploadAttempts.incrementAndGet()
            val original = checkNotNull(request.body)
            val held = object : okhttp3.RequestBody() {
                override fun contentType() = original.contentType()
                override fun contentLength() = original.contentLength()
                override fun isOneShot() = original.isOneShot()
                override fun writeTo(sink: okio.BufferedSink) {
                    original.writeTo(sink)
                    entered.countDown()
                    check(finish.await(5, TimeUnit.SECONDS)) { "Fixture writer not released" }
                }
            }
            chain.proceed(request.newBuilder().post(held).build())
        }.build()
        if (direct) directUploadReady() else login()
        val requestsBeforeUpload = server.requestCount
        val uploads = io.github.thiesi.chitchat.core.media.SessionAttachmentRepository(sessions)
        val budget = io.github.thiesi.chitchat.core.media.AttachmentMemoryBudget(128)
        val ready = io.github.thiesi.chitchat.core.media.AttachmentPreparation.Ready(
            PreparedAttachmentPayload.create("fixture", null, "bytes".encodeUtf8()),
            io.github.thiesi.chitchat.core.media.AttachmentPhotoPrivacy.NON_PHOTO)
        val retained = io.github.thiesi.chitchat.core.media.RetainedAttachmentPreparation(ready, checkNotNull(budget.reserve(128)))
        val expected = sessions.state.value
        server.enqueue(json(if (direct) """{"message":{"id":19,"sender":{"id":7},"recipient":{"id":8},"outgoing":true}}"""
            else """{"message":{"id":19,"room_id":42,"sender_id":7,"type":"attachment","deleted":false}}""", 201))
        val pending = launch {
            if (direct) uploads.direct(expected, 8, retained, ready, "") else uploads.room(expected, 42, retained, ready, "")
        }
        try {
            runCurrent()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
            retained.close() // A removed draft/session no longer owns these bytes; transport still does.
            pending.cancel()
            runCurrent()
            assertFalse(pending.isCompleted)
            assertEquals("The actual upload writer must keep its existing allocation charge", 128L, budget.reservedBytes)
            assertNull(budget.reserve(1))
        } finally {
            finish.countDown()
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { pending.cancelAndJoin() }
            retained.close()
        }
        assertEquals(0L, budget.reservedBytes)
        assertEquals(1, uploadAttempts.get()) // Exactly one actual client upload attempt, no replay.
        // Cancel may close the socket before buffered headers/body reach the server's recorder.
        assertTrue(server.requestCount in requestsBeforeUpload..requestsBeforeUpload + 1) // Explicit setup plus at most one received upload.
    }

    private suspend fun retainedUploadFixture(): Triple<AttachmentMemoryBudget, AttachmentPreparation.Ready, RetainedAttachmentPreparation> {
        val budget = AttachmentMemoryBudget(128)
        val ready = AttachmentPreparation.Ready(PreparedAttachmentPayload.create("fixture", null, "bytes".encodeUtf8()),
            AttachmentPhotoPrivacy.NON_PHOTO)
        return Triple(budget, ready, RetainedAttachmentPreparation(ready, checkNotNull(budget.reserve(128))))
    }

    @Test fun directUploadCannotSpendAPostWhileCurrentPrivacyIsUnknown() = runTest {
        login()
        assertNull(sessions.state.value.privacy)
        assertDirectUploadPrivacyRejected(sessions.state.value)
    }

    @Test fun anUploadThatReachesTheRetiredClientEndsAndReleasesItsMemory() = runTest {
        // #466: authorized releases its lock before the operation runs on the access's own client. The deletion's
        // forced_logout can retire that client in between; the upload then fails before it is enqueued. It must end and
        // release its transport hold, or the attachment budget stays charged for whoever signs in next in this process.
        login()
        val access = closure()
        server.enqueue(closed(delay = 800))
        val deletion = async(Dispatchers.IO) { access.closeAccount() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        val raw = sessions.openAccess() // What authorized hands its operation, captured before the retirement.
        sessions.invalidateFromRealtime(sessions.openAccess())
        val (budget, ready, retained) = retainedUploadFixture()
        val hold = checkNotNull(retained.holdUpload(ready))
        retained.close() // The draft is gone; only the upload's hold keeps the charge.
        assertEquals(128L, budget.reservedBytes)
        val before = server.requestCount
        val outcome = try {
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { runCatching { raw.api.uploadRoomAttachment(42, AttachmentUpload(hold.payload, ""), raw.csrf, raw.userId) } }
            }
        } finally { hold.close() } // As withRetained does once the operation returns.
        assertTrue("The upload ends instead of waiting forever", outcome.exceptionOrNull() is CancellationException)
        assertEquals("Its memory is released", 0L, budget.reservedBytes)
        assertEquals("Nothing reaches the server", before, server.requestCount)
        assertEquals(io.github.thiesi.chitchat.core.account.ClosureResult.Closed(deadline), deletion.await())
    }

    @Test fun oldRenderedPrivacyCannotAuthorizeUploadAfterCurrentDisclosureDisappears() = runTest {
        directUploadReady()
        val original = sessions.state.value
        server.enqueue(json(bootstrapBody(user, b))); sessions.refresh(); server.takeRequest()
        assertNull(sessions.state.value.privacy)
        assertDirectUploadPrivacyRejected(original)
    }

    private suspend fun assertDirectUploadPrivacyRejected(expected: SessionState) {
        val uploads = SessionAttachmentRepository(sessions)
        val (budget, ready, retained) = retainedUploadFixture()
        val before = server.requestCount
        server.enqueue(json("""{"message":{"id":19,"sender":{"id":7},"recipient":{"id":8},"outgoing":true}}""", 201))
        try {
            try {
                uploads.direct(expected, 8, retained, ready, "")
                fail("Unknown DM disclosure must not reach the upload POST")
            } catch (failure: ApiFailure) { assertEquals(FailureKind.INCOMPATIBLE, failure.kind) }
            assertEquals(before, server.requestCount)
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
        } finally { retained.close() }
        assertEquals(0L, budget.reservedBytes)
    }

    @Test fun rejectedTransferBindingSpendsNoPostAndReleasesOnlyItsTransportHold() = runTest {
        login()
        val uploads = SessionAttachmentRepository(sessions)
        val (budget, ready, retained) = retainedUploadFixture()
        val before = server.requestCount
        var bindings = 0
        try {
            try {
                uploads.room(sessions.state.value, 42, retained, ready, "", onTransfer = { facts ->
                    bindings++
                    assertNull(facts.value.multipartSizeBytes)
                    throw CancellationException("Original attempt retired")
                })
                fail("Rejected original binding must not send")
            } catch (_: CancellationException) { }
            assertEquals(1, bindings)
            assertEquals(before, server.requestCount)
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
        } finally { retained.close() }
        assertEquals(0L, budget.reservedBytes)
    }

    @Test fun boundTransferFactsReportTheSameActualRetainedMultipartExchange() = runTest {
        login()
        val uploads = SessionAttachmentRepository(sessions)
        val (budget, ready, retained) = retainedUploadFixture()
        val before = server.requestCount
        var bound: kotlinx.coroutines.flow.StateFlow<io.github.thiesi.chitchat.core.media.UploadTransferFacts>? = null
        var bindings = 0
        try {
            server.enqueue(json("""{"message":{"id":19,"room_id":42,"sender_id":7,"type":"attachment","deleted":false}}""", 201))
            assertEquals(19L, uploads.room(sessions.state.value, 42, retained, ready, "caption", onTransfer = {
                bindings++; bound = it
            }).messageId)
            val facts = checkNotNull(bound).value
            assertEquals(1, bindings)
            assertTrue(facts.stopped); assertTrue(facts.fullBodyReported)
            assertEquals(ready.payload.sizeBytes, facts.fileBytesBuffered)
            assertEquals(facts.multipartSizeBytes, facts.requestBodyEndBytes)
            assertEquals(before + 1, server.requestCount)
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
        } finally { retained.close() }
        assertEquals(0L, budget.reservedBytes)
    }

    @Test fun retainedUploadsKeepTheDraftOnAckRefusalAndStaleAccess() = runTest {
        directUploadReady()
        val uploads = SessionAttachmentRepository(sessions)
        val expected = sessions.state.value
        val (budget, ready, retained) = retainedUploadFixture()
        try {
            val before = server.requestCount
            server.enqueue(json("""{"message":{"id":19,"room_id":42,"sender_id":7,"type":"attachment","deleted":false}}""", 201))
            assertEquals(19L, uploads.room(expected, 42, retained, ready, "caption").messageId)
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
            server.enqueue(error("file_too_large", 413))
            try { uploads.direct(expected, 8, retained, ready, "caption"); fail("Server refusal must remain failed") }
            catch (failure: ApiFailure) { assertEquals(413, failure.status) }
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
            try { uploads.direct(expected.copy(generation = expected.generation - 1), 8, retained, ready, ""); fail("Stale access") }
            catch (_: CancellationException) { }
            assertEquals(before + 2, server.requestCount) // Exactly the two explicitly invoked POSTs.
            assertSame(ready.payload, (retained.preparation as AttachmentPreparation.Ready).payload)
        } finally { retained.close() }
        assertEquals(0L, budget.reservedBytes)
    }

    @Test fun retainedUploadConstructionAndPolicyFailuresSpendNoAttemptAndLeakNoHold() = runTest {
        login()
        val uploads = SessionAttachmentRepository(sessions)
        val (budget, ready, retained) = retainedUploadFixture()
        try {
            var before = server.requestCount
            try { uploads.room(sessions.state.value, 42, retained, ready, "x".repeat(4001)); fail("Invalid caption") }
            catch (_: IllegalArgumentException) { }
            assertEquals(before, server.requestCount)
            server.enqueue(json(attachmentBootstrap(policy = "null"))); sessions.refresh(); server.takeRequest()
            before = server.requestCount
            try { uploads.direct(sessions.state.value, 8, retained, ready, ""); fail("Unavailable policy") }
            catch (_: IllegalStateException) { }
            assertEquals(before, server.requestCount)
            assertSame(ready, retained.preparation)
            assertEquals(128L, budget.reservedBytes)
        } finally { retained.close() }
        assertEquals(0L, budget.reservedBytes)
    }

    @Test fun attachmentUploadUsesTheOriginalRuntimeAndNoImplicitBootstrap() = runTest {
        login()
        val uploads = io.github.thiesi.chitchat.core.media.SessionAttachmentRepository(sessions)
        val original = sessions.state.value
        val before = server.requestCount
        server.enqueue(json("""{"message":{"id":19,"room_id":42,"sender_id":7,"type":"attachment","deleted":false}}""", 201))
        val result = uploads.room(original, 42,
            AttachmentUpload(
                PreparedAttachmentPayload.create("fixture.txt", "text/plain", "bytes".encodeUtf8()), ""))
        assertEquals(19L, result.messageId)
        assertEquals(before + 1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals(b, request.headers["X-CSRF-Token"])
        try {
            uploads.direct(original.copy(generation = original.generation - 1), 8,
                AttachmentUpload(
                    PreparedAttachmentPayload.create("fixture.txt", null, "bytes".encodeUtf8()), ""))
            fail("Stale entry must not acquire replacement access")
        } catch (_: CancellationException) { }
        assertEquals(before + 1, server.requestCount)
    }

    @Test fun unavailableInvalidZeroAndKnownPrechecksSpendNoUploadAttempt() = runTest {
        login()
        val uploads = io.github.thiesi.chitchat.core.media.SessionAttachmentRepository(sessions)
        for ((policy, mime, bytes) in listOf(
            Triple("null", "image/png", "x"),
            Triple("""{"max_bytes":"invalid"}""", "image/png", "x"),
            Triple(attachmentPolicy.replace(":17", ":0"), "image/png", "x"),
            Triple(attachmentPolicy, "text/plain", "x"),
            Triple(attachmentPolicy, "image/png", "x".repeat(18)),
        )) {
            server.enqueue(json(attachmentBootstrap(policy = policy))); sessions.refresh(); server.takeRequest()
            val before = server.requestCount
            try {
                uploads.room(sessions.state.value, 42,
                    AttachmentUpload(
                        PreparedAttachmentPayload.create("fixture", mime, bytes.encodeUtf8()), ""))
                fail("No upload with unusable or exceeded policy")
            } catch (_: IllegalStateException) { }
            assertEquals(before, server.requestCount)
            assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        }
    }

    @Test fun lateUploadAcknowledgmentCannotReturnIntoASignedOutSession() = runTest {
        directUploadReady()
        val uploads = io.github.thiesi.chitchat.core.media.SessionAttachmentRepository(sessions)
        val original = sessions.state.value
        server.enqueue(MockResponse.Builder().code(201).addHeader("Content-Type", "application/json")
            .body("""{"message":{"id":23,"sender":{"id":7},"recipient":{"id":8},"outgoing":true}}""")
            .bodyDelay(400, TimeUnit.MILLISECONDS).build())
        val upload = AttachmentUpload(
            PreparedAttachmentPayload.create("fixture", null, "bytes".encodeUtf8()), "")
        val pending = async { runCatching { uploads.direct(original, 8, upload) } }
        kotlinx.coroutines.yield()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertTrue(pending.await().exceptionOrNull() is CancellationException)
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
    }

    // #426 reproductions (owner's real phone, build 3, 2026-12-09). Each asserts the wanted behaviour, so each fails on
    // main 4a77766 before any fix.

    /** A reply after which the server closes the socket, as Apache does to an idle keep-alive connection. */
    private fun closingAfter(body: String) = MockResponse.Builder().code(200).body(body)
        .addHeader("Content-Type", "application/json").onResponseEnd(SocketEffect.CloseSocket()).build()
    private fun delayed(body: String) = MockResponse.Builder().code(200).body(body)
        .addHeader("Content-Type", "application/json").bodyDelay(500, TimeUnit.MILLISECONDS).build()
    private suspend fun idle() = withContext(Dispatchers.IO) { withTimeout(5_000) { sessions.state.first { !it.busy } } }

    /**
     * #426 evidence: OkHttp checks a pooled socket thoroughly only before a non-GET after 10 s idle, so a GET can reuse a
     * socket the server already closed; with retryOnConnectionFailure(false) its EOF is NETWORK, and failLocked sets
     * refreshRequired. A request that never reached the server is not a session failure.
     */
    @Test fun issue426AGetOnASocketTheServerClosedLeavesTheSessionUsable() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1) // Both servers speak HTTP/1.1 only (ops); h2's reader sees a close at once.
        login()
        server.enqueue(closingAfter(bootstrapBody(user, b)))
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.refreshRequired)
        Thread.sleep(300) // The server's close reaches the idle pooled socket.
        server.enqueue(json(bootstrapBody(user, c)))
        sessions.refresh()
        assertNull("A stale pooled socket isn't a session failure", sessions.state.value.error)
        assertFalse("#426: one stale keep-alive socket strands the session", sessions.state.value.refreshRequired)
        assertEquals("/api/v1/session.php", server.takeRequest(5, TimeUnit.SECONDS)?.url?.encodedPath)
    }

    /** The same stale socket under the anti-bot challenge, the first GET after Server found (#426, Create greyed out). */
    @Test fun issue426TheChallengeOnASocketTheServerClosedStillPreparesRegistration() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1) // Both servers speak HTTP/1.1 only (ops); h2's reader sees a close at once.
        server.enqueue(closingAfter(bootstrapBody()))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        Thread.sleep(300)
        server.enqueue(json("""{"challenge":null}"""))
        sessions.prepareRegistration()
        assertEquals("#426: the check never reached the server", RegistrationPreparation.READY, sessions.state.value.registration)
        assertFalse(sessions.state.value.refreshRequired)
    }

    /**
     * #426 path 2: a sync's bootstrap is in flight when a send stops the sync (ConversationViewModel.stopSync, :1447). The
     * caller only stops waiting; the shared bootstrap must not leave the session needing a refresh, or the send that
     * follows is refused locally as csrf_failed (ConversationViewModel.kt:1561) with no request.
     */
    @Test fun issue426ASyncStoppedDuringItsBootstrapNeverStrandsTheSession() = runTest {
        login()
        server.enqueue(delayed(bootstrapBody(user, c)))
        val conversations = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val sync = async { conversations.context(42) }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        sync.cancelAndJoin()
        idle()
        assertFalse("#426: a sync stopped for a send leaves the session needing a refresh", sessions.state.value.refreshRequired)
        sessions.openAccess() // The send's own access (SessionConversationRepository.kt:37).
    }

    /**
     * #426, TalkSquare.me: register.php answered 409 and no new challenge followed, so Create stayed disabled. The proof is
     * single-use, so after a definite refusal the form needs a fresh check to submit again; the refusal stays visible.
     */
    @Test fun issue426ADefiniteRegistrationRefusalPreparesAFreshCheck() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(error("username_taken", 409))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "fixture-password", null)
        assertEquals("/api/v1/register.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        idle()
        assertEquals("username_taken", sessions.state.value.error?.code)
        assertFalse(sessions.state.value.refreshRequired)
        assertEquals("#426: no fresh check after the refusal", "/api/v1/registration-challenge.php",
            server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
    }

    /** #426 A1: every caller of the shared bootstrap stopped waiting; it still finishes, once, and the session is ready. */
    @Test fun issue426ABootstrapEveryCallerLeftStillFinishesOnceAndLeavesTheSessionReady() = runTest {
        login()
        val count = server.requestCount
        server.enqueue(delayed(bootstrapBody(user, c)))
        val first = async { sessions.refreshedAccess() }
        val second = async { sessions.refreshedAccess() }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        first.cancelAndJoin(); second.cancelAndJoin()
        idle()
        assertFalse(sessions.state.value.refreshRequired); assertNull(sessions.state.value.error)
        assertEquals("The bootstrap's own token, published by itself", c, sessions.openAccess().csrf)
        assertEquals("One shared session read", count + 1, server.requestCount)
    }

    /** #426 A1: concurrent callers join the one bootstrap in flight (the duplicate session.php GETs in one second). */
    @Test fun issue426ConcurrentCallersShareOneSessionRead() = runTest {
        login()
        val count = server.requestCount
        server.enqueue(delayed(bootstrapBody(user, c)))
        val first = async { sessions.refreshedAccess() }
        val second = async { sessions.refreshedAccess() }
        assertEquals(c, first.await().csrf); assertEquals(c, second.await().csrf)
        assertEquals(count + 1, server.requestCount)
    }

    /**
     * #426 A2: a POST on a socket the server closed is sent once and never retried or replayed. The pool's 3 s keep-alive
     * prevents most of these; this one is inside it. Its failure stays with the call: the session still works.
     */
    @Test fun issue426APostOnASocketTheServerClosedIsNeverRetried() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login()
        server.enqueue(typingBootstrap(true).newBuilder().onResponseEnd(SocketEffect.CloseSocket()).build())
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        Thread.sleep(300)
        val typing = io.github.thiesi.chitchat.core.typing.SessionTypingRepository(sessions)
        val count = server.requestCount
        server.enqueue(json("""{"signalled":true}""")) // Would be consumed only by a resent POST.
        try { typing.signal(sessions.state.value, io.github.thiesi.chitchat.core.typing.TypingTarget.Room(42)); fail("Stale socket") }
        catch (failure: ApiFailure) { assertEquals(FailureKind.NETWORK, failure.kind) }
        assertEquals("Never resent", count, server.requestCount)
        assertFalse("A dropped connection doesn't strand the session", sessions.state.value.refreshRequired)
        assertNull(sessions.state.value.error)
        sessions.openAccess()
    }

    /** #426 A2: the pool drops an idle connection after 3 s, before Apache's 5 s, so even a POST then opens a fresh one. */
    @Test fun issue426AnIdleConnectionIsDroppedBeforeTheServersKeepAlive() = runTest {
        assertTrue(io.github.thiesi.chitchat.core.network.POOL_KEEP_ALIVE_SECONDS < 5)
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login()
        server.enqueue(typingBootstrap(true).newBuilder().onResponseEnd(SocketEffect.CloseSocket()).build())
        sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        Thread.sleep(3_600)
        val typing = io.github.thiesi.chitchat.core.typing.SessionTypingRepository(sessions)
        server.enqueue(json("""{"signalled":true}"""))
        assertTrue(typing.signal(sessions.state.value, io.github.thiesi.chitchat.core.typing.TypingTarget.Room(42)))
        assertEquals("/api/v1/typing.php", server.takeRequest(5, TimeUnit.SECONDS)?.url?.encodedPath)
    }

    /** #426 A2: a GET whose response had started (headers read) is never sent again, nor one on a fresh connection. */
    @Test fun issue426AGetIsRetriedOnlyBeforeAnyResponseOnAReusedConnection() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login()
        val started = server.requestCount
        server.enqueue(MockResponse.Builder().code(200).body(bootstrapBody(user, c) + " ".repeat(65_536))
            .addHeader("Content-Type", "application/json").onResponseBody(SocketEffect.CloseSocket()).build())
        // Nothing else queued: a retry would find no reply (a timeout, not NETWORK) and would also show in the count.
        sessions.refresh()
        assertEquals(FailureKind.NETWORK, sessions.state.value.error?.kind)
        assertEquals("Headers were read: not retried", started + 1, server.requestCount)
        assertFalse(sessions.state.value.refreshRequired)
        server.takeRequest(5, TimeUnit.SECONDS) // That one session read.
        // A fresh connection (past the pool's 3 s keep-alive) that the server drops before replying: not reused, not retried.
        Thread.sleep(3_600)
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        server.enqueue(json(bootstrapBody(user, c))) // Would be consumed only by a retry.
        val before = server.requestCount
        sessions.refresh()
        assertEquals(FailureKind.NETWORK, sessions.state.value.error?.kind)
        assertEquals("A fresh connection's failure is not retried", before + 1, server.requestCount)
    }

    /** #426 A5: a needed refresh no longer leaves the form without a check: preparing refreshes first. */
    @Test fun issue426PreparingRegistrationAfterANeededRefreshRefreshesFirst() = runTest {
        anonymous()
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        server.enqueue(error("csrf_failed", 403))
        sessions.prepareRegistration()
        server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue(sessions.state.value.refreshRequired)
        server.enqueue(json(bootstrapBody()))
        server.enqueue(json("""{"challenge":null}"""))
        sessions.prepareRegistration()
        assertEquals("/api/v1/session.php", server.takeRequest(5, TimeUnit.SECONDS)?.url?.encodedPath)
        assertEquals("/api/v1/registration-challenge.php", server.takeRequest(5, TimeUnit.SECONDS)?.url?.encodedPath)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertFalse(sessions.state.value.refreshRequired)
    }

    private fun rateLimited(retryAfter: Int?) = MockResponse.Builder().code(429)
        .body("""{"error":{"code":"rate_limited","message":"x"${retryAfter?.let { ",\"retry_after_seconds\":$it" } ?: ""}}}""")
        .addHeader("Content-Type", "application/json").build()

    /**
     * #426 A5, #445 (TL): register.php consumes its limiter before the check and the account, so its 429 is definite:
     * IDLE (not FAILED), the refusal kept as register()'s own, the server's wait stored, no refresh needed, and nothing
     * prepared or resent during the wait. Preparing is refused inside the wait; after it, one prepare is exactly one
     * challenge GET and no register POST.
     */
    @Test fun issue445ARateLimitedRegistrationIsIdleAndPreparesOnceOnlyAfterTheWait() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(rateLimited(120))
        sessions.register("Alice", "fixture-password", null)
        assertEquals("/api/v1/register.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        val refused = sessions.state.value
        assertEquals(429, refused.error?.status)
        assertSame("register()'s own refusal", refused.error, refused.registrationRefusal)
        assertEquals(RegistrationPreparation.IDLE, refused.registration)
        assertEquals(clock.now + 120_000, refused.retryAtMillis)
        assertFalse(refused.refreshRequired)
        assertFalse("Definite: the account wasn't created", refused.registrationMayHaveSucceeded)
        assertNull("No check and no resend during the server's wait", server.takeRequest(500, TimeUnit.MILLISECONDS))
        // Inside the wait a prepare is refused locally: no request, the refusal stays.
        clock.now += 119_000
        sessions.prepareRegistration()
        assertNull("Refused inside the wait", server.takeRequest(300, TimeUnit.MILLISECONDS))
        assertSame(refused.error, sessions.state.value.error)
        assertEquals(RegistrationPreparation.IDLE, sessions.state.value.registration)
        // After the deadline: exactly one challenge GET, no register POST; the refusal goes as the check starts.
        clock.now += 1_000
        val before = server.requestCount
        server.enqueue(json("""{"challenge":null}"""))
        sessions.prepareRegistration()
        assertEquals("/api/v1/registration-challenge.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertNull("Nothing else", server.takeRequest(300, TimeUnit.MILLISECONDS))
        assertEquals(before + 1, server.requestCount)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertNull(sessions.state.value.error)
    }

    /** #445: with no server wait, the app's 30 s default is stored; the refusal is still IDLE and kept. */
    @Test fun issue445ARateLimitedRegistrationWithoutAServerWaitUsesTheDefault() = runTest {
        anonymous()
        registrationReady()
        server.enqueue(rateLimited(null))
        sessions.register("Alice", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        val refused = sessions.state.value
        assertNull(refused.error?.retryAfterSeconds)
        assertSame(refused.error, refused.registrationRefusal)
        assertEquals(RegistrationPreparation.IDLE, refused.registration)
        assertEquals(clock.now + 30_000, refused.retryAtMillis)
    }

    /** #445 guard (TL): a 503 on register.php stays uncertain: FAILED, a refresh needed, may have succeeded. */
    @Test fun issue445AnUnavailableRegistrationStaysFailedWithItsRefresh() = runTest {
        anonymous()
        registrationReady()
        // A 503's wait comes only from Retry-After; the body's retry_after_seconds counts only for a 429 (SessionHttp.httpFailure).
        server.enqueue(MockResponse.Builder().code(503).body("""{"error":{"code":"service_unavailable","message":"x"}}""")
            .addHeader("Content-Type", "application/json").addHeader("Retry-After", "60").build())
        sessions.register("Alice", "fixture-password", null); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(503, state.error?.status)
        assertEquals(RegistrationPreparation.FAILED, state.registration)
        assertTrue(state.refreshRequired)
        assertTrue(state.registrationMayHaveSucceeded)
        assertEquals(clock.now + 60_000, state.retryAtMillis)
        assertNull("Nothing prepared or resent", server.takeRequest(500, TimeUnit.MILLISECONDS))
    }

    /** #445 guard (TL): a 429 from preparing a check isn't register()'s refusal (the top line keeps it) and is FAILED. */
    @Test fun issue445ARateLimitedPreparationIsNotRegistersRefusal() = runTest {
        anonymous()
        sessions.selectAuthFlow(AuthFlow.REGISTER)
        server.enqueue(rateLimited(120))
        sessions.prepareRegistration(); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(429, state.error?.status)
        assertNull(state.registrationRefusal)
        assertEquals(RegistrationPreparation.FAILED, state.registration)
        assertEquals(clock.now + 120_000, state.retryAtMillis)
    }

    /** #445 guard (TL): Sign in's 429 is unchanged: the session-wide wait, no registration state. */
    @Test fun issue445SignInsRateLimitIsUnchanged() = runTest {
        anonymous()
        server.enqueue(rateLimited(120))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(429, state.error?.status)
        assertEquals(AuthFlow.SIGN_IN, state.authFlow)
        assertNull(state.registrationRefusal)
        assertEquals(clock.now + 120_000, state.retryAtMillis)
        assertFalse(state.refreshRequired)
    }

    // #428 part 1: a result the server confirmed is returned whenever the identity is unchanged.
    private val sentRoomMessage = """{"id":80,"room_id":42,"sender_id":7,"username":"Alice","type":"text","body":"Hello","deleted":false,"created_at":"2026-07-17 08:00:00+00"}"""
    /** verificationMethods reads two endpoints; one body answers both (unknown keys are ignored). */
    private val mfaStatus = """{"mfa":{"enabled":false,"recovery_codes_remaining":0},"has_password":true}"""

    /**
     * Routes by path so concurrent calls get their own replies: the room send waits at the server until [release] (its 201
     * is held while another call runs), every other path gets [other], logout gets 200.
     */
    private fun holdingSend(arrived: java.util.concurrent.CountDownLatch, release: java.util.concurrent.CountDownLatch,
        other: () -> MockResponse) = holding("/api/v1/rooms/send.php", { json("""{"message":$sentRoomMessage}""", 201) },
        arrived, release, other)
    private fun holding(path: String, reply: () -> MockResponse, arrived: java.util.concurrent.CountDownLatch,
        release: java.util.concurrent.CountDownLatch, other: () -> MockResponse) = object : mockwebserver3.Dispatcher() {
        override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
            path -> { arrived.countDown(); release.await(10, TimeUnit.SECONDS); reply() }
            "/api/v1/logout.php" -> json("""{"status":"logged_out"}""")
            else -> other()
        }
    }
    private fun requests(path: String) = drain().count { it.url.encodedPath == path }

    @Test fun issue428ASendConfirmedWhileAnotherCallHitCsrfFailedIsReturnedAndTheFlagStays() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holdingSend(arrived, release) { error("csrf_failed", 403) }
        val rooms = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val sent = async(Dispatchers.IO) { rooms.send(42, "Hello", null) }
        withContext(Dispatchers.IO) { assertTrue("The send is out", arrived.await(10, TimeUnit.SECONDS)) }
        // Another call, made while the send's 201 is still on its way, is refused by the server and flags the session.
        val other = sessions.openAccess()
        try { sessions.authorized(other) { verificationMethods() }; fail("csrf_failed") }
        catch (failure: ApiFailure) { assertEquals("csrf_failed", failure.code) }
        assertTrue(sessions.state.value.refreshRequired)
        val savedBefore = vault.saved
        release.countDown()
        val result = withContext(Dispatchers.IO) { withTimeout(10_000) { sent.await() } }
        assertEquals("#428: the confirmed send comes back, never dropped", 80L,
            (result as io.github.thiesi.chitchat.core.conversation.SendResult.Message).message.id)
        assertTrue("The flag stays set", sessions.state.value.refreshRequired)
        assertSame("A flagged session isn't persisted", savedBefore, vault.saved)
        assertEquals("Row 6 still shows", io.github.thiesi.chitchat.core.status.StatusNotice.RefreshRequired,
            io.github.thiesi.chitchat.core.status.resolveStatus(io.github.thiesi.chitchat.core.status.StatusInputs(
                io.github.thiesi.chitchat.core.realtime.RealtimePhase.LIVE, sessions.state.value.error?.kind,
                refreshRequired = sessions.state.value.refreshRequired)))
        try { sessions.openAccess(); fail("Still refused until Refresh session") } catch (_: ApiFailure) { }
        assertEquals("Sent once, never resent", 1, requests("/api/v1/rooms/send.php"))
    }

    @Test fun issue428ASendConfirmedWhileAnotherCallsVaultSaveFailedIsReturned() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holdingSend(arrived, release) { json(mfaStatus, cookie = rotated) }
        val rooms = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val sent = async(Dispatchers.IO) { rooms.send(42, "Hello", null) }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        vault.failWrites = true // The other call succeeds, but saving the session afterwards fails.
        sessions.authorized(sessions.openAccess()) { verificationMethods() }
        assertTrue(sessions.state.value.storageWarning)
        release.countDown()
        val result = withContext(Dispatchers.IO) { withTimeout(10_000) { sent.await() } }
        assertEquals(80L, (result as io.github.thiesi.chitchat.core.conversation.SendResult.Message).message.id)
        assertTrue("The flag stays set", sessions.state.value.storageWarning)
        assertEquals(1, requests("/api/v1/rooms/send.php"))
    }

    @Test fun issue428ASignOutWhileTheSendIsOutStillDropsItsResult() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holdingSend(arrived, release) { json(bootstrapBody()) }
        val rooms = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val sent = async(Dispatchers.IO) { runCatching { rooms.send(42, "Hello", null) } }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        sessions.signOut()
        assertNotEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        release.countDown()
        val outcome = withContext(Dispatchers.IO) { withTimeout(10_000) { sent.await() } }
        assertTrue("A changed identity still drops the result: ${outcome}", outcome.exceptionOrNull() is CancellationException)
        assertNull("Nothing reaches the signed-out session", sessions.state.value.user)
        assertNull(vault.saved)
    }

    // #428 part 1b: the confirmed result of a post-success step outside authorized() is kept under a flag too.
    private val replacedAt = "2026-12-09T10:00:00+00:00"
    private suspend fun keyedLogin() {
        anonymous()
        server.enqueue(json("""{"csrf_token":"$b","user":$keyedUser,"mfa_required":false}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json(bootstrapBody(keyedUser, b))); sessions.refresh(); server.takeRequest(5, TimeUnit.SECONDS)
        assertFalse(sessions.state.value.busy)
    }
    /** Another call flags the session while the held POST is out: a server csrf_failed, or a vault save that fails. */
    private val rotated = "SITE=rotated; Secure; HttpOnly; Path=/" // #438: only a changed sign-in is saved at once.
    private suspend fun flagMeanwhile(storage: Boolean) {
        if (storage) { vault.failWrites = true; sessions.authorized(sessions.openAccess()) { verificationMethods() } }
        else try { sessions.authorized(sessions.openAccess()) { verificationMethods() }; fail("csrf_failed") }
            catch (failure: ApiFailure) { assertEquals("csrf_failed", failure.code) }
        assertTrue(if (storage) sessions.state.value.storageWarning else sessions.state.value.refreshRequired)
    }
    private suspend fun kotlinx.coroutines.test.TestScope.replacedKeyUnderAFlag(storage: Boolean) {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        keyedLogin(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/account/recovery-key.php",
            { json("""{"recovery_key":"$fixtureKey","created_at":"$replacedAt"}""") }, arrived, release,
            { if (storage) json(mfaStatus, cookie = rotated) else error("csrf_failed", 403) })
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val created = async(Dispatchers.IO) { access.createRecoveryKey() }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        flagMeanwhile(storage)
        release.countDown()
        val key = withContext(Dispatchers.IO) { withTimeout(10_000) { created.await() } }
        assertEquals("#428: the server rotated the key, so the one-shot key comes back", fixtureKey, key.key.value)
        assertEquals(io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, replacedAt), sessions.state.value.recoveryKey)
        assertTrue("The flag stays set", if (storage) sessions.state.value.storageWarning else sessions.state.value.refreshRequired)
        assertEquals("Posted once", 1, requests("/api/v1/account/recovery-key.php"))
    }

    @Test fun issue428BAReplacedKeyConfirmedWhileAnotherCallHitCsrfFailedIsReturned() = runTest { replacedKeyUnderAFlag(storage = false) }

    @Test fun issue428BAReplacedKeyConfirmedWhileAnotherCallsVaultSaveFailedIsReturned() = runTest { replacedKeyUnderAFlag(storage = true) }

    @Test fun issue428BARecoveryCodeCountConfirmedUnderAFlagIsKept() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/mfa/step-up-recovery.php", {
            json("""{"security":{"privileged_step_up":{"active":true,"method":"recovery_code","verified_at":"2026-10-20T00:00:00Z","expires_at":"2026-10-20T00:10:00Z","max_age_seconds":600}},"recovery_codes_remaining":6}""")
        }, arrived, release) { error("csrf_failed", 403) }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val remaining = async(Dispatchers.IO) { access.verifyRecovery("UNUSED-FIXTURE-CODE") }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        flagMeanwhile(storage = false)
        release.countDown()
        assertEquals(6, withContext(Dispatchers.IO) { withTimeout(10_000) { remaining.await() } })
        assertEquals("The consumed code's count is kept", 6, sessions.state.value.recoveryCodesRemaining)
        assertTrue(sessions.state.value.refreshRequired)
    }

    @Test fun issue428BAnIdentityChangeDuringTheKeyPostStillDropsTheKey() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        keyedLogin(); drain()
        val before = sessions.state.value.recoveryKey
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/account/recovery-key.php",
            { json("""{"recovery_key":"$fixtureKey","created_at":"$replacedAt"}""") }, arrived, release) { json(bootstrapBody()) }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val created = async(Dispatchers.IO) { runCatching { access.createRecoveryKey() } }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        sessions.signOut()
        release.countDown()
        val outcome = withContext(Dispatchers.IO) { withTimeout(10_000) { created.await() } }
        assertTrue("Never shown to a signed-out session: $outcome", outcome.exceptionOrNull() is CancellationException)
        assertNull(sessions.state.value.user)
        assertNotEquals(io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, replacedAt), sessions.state.value.recoveryKey)
        assertNotNull(before)
    }

    @Test fun issue428BAnAcceptConfirmedUnderAFlagIsAccepted() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        signedInWithAccess(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/policies/accept.php",
            { json("""{"rules":{"accepted_version":4,"accepted_at":"2026-11-16T10:00:00+00:00","acceptance_required":false}}""") },
            arrived, release) { error("csrf_failed", 403) }
        val result = async(Dispatchers.IO) { sessions.acceptRules(4, sessions.state.value) }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        flagMeanwhile(storage = false)
        release.countDown()
        assertTrue(withContext(Dispatchers.IO) { withTimeout(10_000) { result.await() } } is io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Accepted)
        assertEquals(false, sessions.state.value.rules?.acceptanceRequired)
        assertTrue(sessions.state.value.refreshRequired)
    }

    // #428 part 2: a flag on an unchanged session is the app's own typed refusal, chosen by its reason, never "expired".
    private suspend fun refusal(block: suspend () -> Unit): ApiFailure {
        try { block() } catch (failure: ApiFailure) { return failure }
        fail("Refused"); error("unreachable")
    }

    @Test fun issue428AFlaggedSessionIsRefusedWithItsReasonNeverAsExpired() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { error("csrf_failed", 403) }
        flagMeanwhile(storage = false)
        val refused = refusal { sessions.openAccess() }
        assertEquals("Not EXPIRED, so no session_expired branch", FailureKind.HTTP, refused.kind)
        assertNull("Never a server status (no 401, no 4xx branch)", refused.status)
        assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, refused.code)
        assertTrue(refused.isLocalRefusal()); assertTrue(refused.needsSessionRefresh()); assertFalse(refused.isCsrfRefusal())
        assertEquals("refreshedAccess too", LocalRefusal.SESSION_REFRESH_REQUIRED, refusal { sessions.refreshedAccess() }.code)
    }

    @Test fun issue428AStorageFlaggedSessionIsRefusedAsStorageWithItsCode() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { json(mfaStatus, cookie = rotated) }
        flagMeanwhile(storage = true)
        val refused = refusal { sessions.openAccess() }
        assertEquals(FailureKind.STORAGE, refused.kind); assertNull(refused.status)
        assertEquals(LocalRefusal.SESSION_STORAGE_UNAVAILABLE, refused.code); assertTrue(refused.isLocalRefusal())
    }

    /** A flag set between openAccess and the request (the window #428 names) is refused before anything goes out. */
    @Test fun issue428AFlagSetAfterOpenAccessRefusesTheRequestBeforeItGoesOut() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { error("csrf_failed", 403) }
        val rooms = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val access = sessions.openAccess()
        flagMeanwhile(storage = false); drain()
        val refused = refusal { sessions.authorized(access, RateBudget.ROOM_SEND) { sendRoomMessage(42, "Hello", access.csrf, access.userId) } }
        assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, refused.code); assertNull(refused.status)
        assertEquals("Through the repository too", LocalRefusal.SESSION_REFRESH_REQUIRED, refusal { rooms.send(42, "Hello", null) }.code)
        assertEquals("Nothing went out", 0, requests("/api/v1/rooms/send.php"))
    }

    /** Account family: the account repository's access refuses with the same local code, before any request. */
    @Test fun issue428AnAccountWriteOnAFlaggedSessionIsRefusedLocally() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        keyedLogin(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { error("csrf_failed", 403) }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        flagMeanwhile(storage = false); drain()
        val refused = refusal { access.createRecoveryKey() }
        assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, refused.code); assertNull(refused.status)
        assertEquals("Nothing went out", 0, requests("/api/v1/account/recovery-key.php"))
    }

    /** Guard: a changed identity before the request still cancels (account scoping), never a refusal line. */
    @Test fun issue428AnIdentityChangeBeforeTheRequestStillCancels() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { json(bootstrapBody()) }
        val access = sessions.openAccess()
        sessions.signOut()
        try { sessions.authorized(access) { verificationMethods() }; fail("Cancelled") } catch (_: CancellationException) { }
    }

    /** Guard: a cancelled caller job stays a CancellationException, never the typed refusal. */
    @Test fun issue428ACancelledCallerJobStaysACancellation() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holdingSend(arrived, release) { json(mfaStatus) }
        val rooms = io.github.thiesi.chitchat.core.conversation.SessionConversationRepository(sessions)
        val sent = async(Dispatchers.IO) { rooms.send(42, "Hello", null) }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        sent.cancel()
        val outcome = withContext(Dispatchers.IO) { withTimeout(10_000) { runCatching { sent.await() } } }
        release.countDown()
        assertTrue("A cancellation, not a refusal: $outcome", outcome.exceptionOrNull() is CancellationException)
        assertFalse(sessions.state.value.refreshRequired); assertNull(sessions.state.value.error)
    }

    /**
     * #428 (g): after an ambiguous Replace, the created_at check on a session flagged meanwhile settles as UNRESOLVED (a
     * typed refusal the account repository reads as "couldn't check"), never a cancellation that leaves CHECKING up.
     */
    @Test fun issue428BTheKeyCheckAfterAnUnknownReplaceOnAFlaggedSessionSettlesAsUnresolved() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        keyedLogin(); drain()
        server.dispatcher = holding("/unused", { json("{}") }, java.util.concurrent.CountDownLatch(0),
            java.util.concurrent.CountDownLatch(0)) { error("csrf_failed", 403) }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        flagMeanwhile(storage = false); drain()
        val result = io.github.thiesi.chitchat.core.account.requestRecoveryKey(
            create = { throw ApiFailure(FailureKind.NETWORK) }, verify = {}, before = "2026-11-08T12:00:00+00:00",
            reread = { access.recoveryKeyAfterRefresh() })
        assertEquals(io.github.thiesi.chitchat.core.account.RecoveryKeyResult.Unknown(
            io.github.thiesi.chitchat.core.account.UnknownResolution.UNRESOLVED), result)
        assertEquals("No session read on a flagged session", 0, requests("/api/v1/session.php"))
        assertTrue(sessions.state.value.refreshRequired)
    }

    /**
     * #428 (g): the check foreground() runs for a Replace cancelled after sending settles too. The session is flagged
     * after leave(); on return the screen ends on Unknown(UNRESOLVED), out of CHECKING, with no session read. Real view
     * model over the real account repository.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun issue428BTheForegroundKeyCheckOnAFlaggedSessionSettlesAsUnresolved() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        keyedLogin(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/account/recovery-key.php",
            { json("""{"recovery_key":"$fixtureKey","created_at":"$replacedAt"}""") }, arrived, release) { error("csrf_failed", 403) }
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val model = io.github.thiesi.chitchat.feature.account.RecoveryKeyViewModel(
                io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions))
            model.request()
            withContext(Dispatchers.IO) { assertTrue("The Replace POST is out", arrived.await(10, TimeUnit.SECONDS)) }
            model.leave() // Navigation away while the POST was sent: the next start runs the one check, never a resend.
            release.countDown()
            flagMeanwhile(storage = false); drain()
            model.foreground()
            val settled = withContext(Dispatchers.IO) { withTimeout(10_000) { model.state.first { it.outcome != null } } }
            assertEquals(io.github.thiesi.chitchat.feature.account.RecoveryKeyOutcome.Unknown(
                io.github.thiesi.chitchat.core.account.UnknownResolution.UNRESOLVED), settled.outcome)
            assertEquals("Out of CHECKING: Create again is offered", io.github.thiesi.chitchat.feature.account.RecoveryKeyStage.IDLE, settled.stage)
            assertEquals("No session read on a flagged session", 0, requests("/api/v1/session.php"))
            model.leave()
        } finally { Dispatchers.resetMain() }
    }

    // --- #436: authenticator codes (TOTP) at the pending sign-in and the pending reset (T1, protocol and state) ---
    // HTTP/1.1 fixtures, as both servers speak it (ops); each POST is asserted once and never resent.
    private fun totpPending(methods: String = "[\"passkey\",\"recovery_code\",\"totp\"]") =
        json("""{"csrf_token":"$b","mfa_required":true,"methods":$methods}""", 202, "SITE=pending; Secure; HttpOnly; Path=/")
    private suspend fun pendingSignIn(methods: String = "[\"passkey\",\"recovery_code\",\"totp\"]") {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        anonymous()
        server.enqueue(totpPending(methods)); sessions.signIn("Alice", "fixture-password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
    }
    private fun lostResponse() = MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()

    @Test fun issue436APendingSignInKeepsOnlyMethodNamesItCanCompleteAndItsCodeSignsIn() = runTest {
        pendingSignIn("[\"passkey\",\"recovery_code\",\"totp\",\"future_method\"]")
        assertEquals(PendingMfa(setOf("recovery_code", "totp")), sessions.state.value.pendingMfa)
        assertTrue(sessions.state.value.pendingMfa!!.totpOffered)
        assertNull("A pending sign-in is never saved", vault.saved)
        server.enqueue(json("""{"csrf_token":"$c","user":$user,"mfa_method":"totp","restored":false}""", cookie = "SITE=completed; Secure; HttpOnly; Path=/"))
        sessions.completeTotp("012345")
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/api/v1/mfa/login-totp.php", request.url.encodedPath)
        assertEquals("""{"code":"012345"}""", request.body!!.utf8())
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals("SITE=pending", request.headers["Cookie"])
        val state = sessions.state.value
        assertEquals(SessionPhase.AUTHENTICATED, state.phase)
        assertNull("Cleared once signed in", state.pendingMfa)
        assertNull("login-totp returns no recovery-code count", state.recoveryCodesRemaining)
        assertNotNull(vault.saved)
    }

    @Test fun issue436The202GateAcceptsAnyMethodTheAppCanCompleteAndOnlyThose() = runTest {
        pendingSignIn("[\"totp\"]")
        assertEquals(PendingMfa(setOf("totp")), sessions.state.value.pendingMfa)
        // Guard: today's list (b2791a0 always sends both) is unchanged.
        server.enqueue(json(bootstrapBody())); sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        assertNull("A new connection drops the pending methods", sessions.state.value.pendingMfa)
        server.enqueue(totpPending("[\"passkey\",\"recovery_code\"]")); sessions.signIn("Alice", "fixture-password")
        server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertEquals(PendingMfa(setOf("recovery_code")), sessions.state.value.pendingMfa)
        assertFalse(sessions.state.value.pendingMfa!!.totpOffered)
        // TL (1): a 202 listing nothing this app can complete stays INCOMPATIBLE.
        server.enqueue(json(bootstrapBody())); sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(totpPending("[\"passkey\"]")); sessions.signIn("Alice", "fixture-password")
        server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertEquals(FailureKind.INCOMPATIBLE, sessions.state.value.error?.kind)
        assertNull(sessions.state.value.pendingMfa)
    }

    @Test fun issue436NoCodeIsSentUnlessThePendingSignInOffersTheAuthenticator() = runTest {
        pendingSignIn("[\"passkey\",\"recovery_code\"]")
        val before = server.requestCount
        sessions.completeTotp("012345")
        assertEquals(before, server.requestCount)
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
    }

    @Test fun issue436AWrongCodeKeepsThePendingSignInWithNoWaitAndExpiryEndsIt() = runTest {
        pendingSignIn()
        server.enqueue(error("invalid_totp", 403))
        sessions.completeTotp("111111"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(SessionPhase.PENDING_MFA, state.phase)
        assertEquals("invalid_totp", state.error?.code)
        assertEquals(0L, state.retryAtMillis); assertFalse(state.refreshRequired)
        assertTrue("Another code may follow", state.pendingMfa!!.totpOffered)
        server.enqueue(error("mfa_login_expired", 401))
        sessions.completeTotp("222222"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("As for a recovery code", SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertNull(sessions.state.value.pendingMfa)
        assertNull(vault.saved)
    }

    @Test fun issue436AnUnavailableAuthenticatorIsDefiniteAndTheRecoveryCodeStaysUsableAtOnce() = runTest {
        pendingSignIn()
        server.enqueue(error("totp_unavailable", 503))
        sessions.completeTotp("012345"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(SessionPhase.PENDING_MFA, state.phase)
        assertEquals("totp_unavailable", state.error?.code)
        assertEquals("No wait (TL condition 1)", 0L, state.retryAtMillis)
        assertFalse("No refresh flag", state.refreshRequired)
        assertEquals(PendingMfa(setOf("recovery_code", "totp"), totpUnavailable = true), state.pendingMfa)
        val before = server.requestCount
        sessions.completeTotp("012345")
        assertEquals("Not offered again in this pending sign-in", before, server.requestCount)
        server.enqueue(json("""{"csrf_token":"$c","user":$user,"recovery_codes_remaining":6}""", cookie = "SITE=completed; Secure; HttpOnly; Path=/"))
        sessions.completeRecovery("UNUSED-FIXTURE-CODE")
        assertEquals("/api/v1/mfa/login-recovery.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(6, sessions.state.value.recoveryCodesRemaining)
    }

    @Test fun issue436AnyOther503KeepsTodaysWait() = runTest {
        for (code in listOf(null, "maintenance_lockdown", "service_unavailable")) {
            pendingSignIn()
            server.enqueue(if (code == null) MockResponse.Builder().code(503).body("Temporarily unavailable").build() else error(code, 503))
            sessions.completeTotp("012345"); server.takeRequest(5, TimeUnit.SECONDS)
            val state = sessions.state.value
            assertEquals("$code: the existing 30 s wait", clock.now + 30_000, state.retryAtMillis)
            assertFalse("$code: the authenticator is still offered", state.pendingMfa!!.totpUnavailable)
            clock.now += 31_000
        }
    }

    @Test fun issue436ALostAnswerIsNeverResent() = runTest {
        pendingSignIn()
        server.enqueue(lostResponse())
        sessions.completeTotp("012345"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertEquals(SessionPhase.PENDING_MFA, state.phase)
        assertTrue("Cancel and start again, as for a recovery code", state.refreshRequired)
        val before = server.requestCount
        sessions.completeTotp("012345"); sessions.completeTotp("654321")
        assertEquals("Nothing more is sent", before, server.requestCount)
    }

    @Test fun issue436RestorationByAuthenticatorRequiresRestoredAsTheRecoveryCodeDoes() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        // false first: its INCOMPATIBLE clears the vault, so the next connect starts anonymous again.
        for (restored in listOf(false, true)) {
            anonymous()
            server.enqueue(json("""{"csrf_token":"$b","restored":false,"restoration_pending":true,"mfa_required":true,"methods":["passkey","recovery_code","totp"]}""", 202))
            sessions.signIn("Alice", "fixture-password", restore = true)
            assertEquals("/api/v1/account/restore.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
            assertEquals(AuthFlow.RESTORE, sessions.state.value.authFlow)
            server.enqueue(json("""{"csrf_token":"$c","user":$user,"mfa_method":"totp","restored":$restored}""", cookie = "SITE=restored; Secure; HttpOnly; Path=/"))
            sessions.completeTotp("012345")
            assertEquals("/api/v1/mfa/login-totp.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
            if (restored) {
                assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
                assertTrue(sessions.state.value.accountRestored)
            } else {
                assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
                assertEquals(FailureKind.INCOMPATIBLE, sessions.state.value.error?.kind)
            }
        }
    }

    @Test fun issue436SignOutDropsThePendingMethods() = runTest {
        pendingSignIn()
        server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(sessions.state.value.pendingMfa)
    }

    private suspend fun pendingReset(methods: String = "[\"passkey\",\"recovery_code\",\"totp\"]") {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        anonymous(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":$methods}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(sessions.state.value.reset.pending)
    }

    @Test fun issue436APendingResetsAuthenticatorCodeCompletesIt() = runTest {
        pendingReset()
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$c","recovery_key":"$fixtureKey"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.completeResetTotp("012345")
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/password-reset/mfa-totp.php", request.url.encodedPath)
        assertEquals("""{"code":"012345"}""", request.body!!.utf8())
        assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyOrigin)
    }

    @Test fun issue436APendingResetWithoutTheAuthenticatorSendsNoCode() = runTest {
        pendingReset("[\"passkey\",\"recovery_code\"]")
        val before = server.requestCount
        sessions.completeResetTotp("012345")
        assertEquals(before, server.requestCount)
    }

    @Test fun issue436AnUnavailableAuthenticatorKeepsThePendingResetAndItsRecoveryCode() = runTest {
        pendingReset()
        server.enqueue(error("totp_unavailable", 503))
        sessions.completeResetTotp("012345"); server.takeRequest(5, TimeUnit.SECONDS)
        val state = sessions.state.value
        assertNull("Definite: not Unknown (TL condition 1)", state.reset.outcome)
        assertTrue(state.reset.pending!!.totpUnavailable)
        assertFalse("No refresh flag", state.refreshRequired)
        assertEquals("No wait", 0L, state.retryAtMillis)
        assertEquals("totp_unavailable", state.error?.code)
        val before = server.requestCount
        sessions.completeResetTotp("012345")
        assertEquals("Not offered again for this pending reset", before, server.requestCount)
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$c","recovery_key":"$fixtureKey"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.completeResetRecovery("code-1234")
        assertEquals("/api/v1/password-reset/mfa-recovery.php", server.takeRequest(5, TimeUnit.SECONDS)!!.url.encodedPath)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun issue436AnyOther503OnTheResetStaysUncertain() = runTest {
        for (code in listOf(null, "service_unavailable")) {
            pendingReset()
            server.enqueue(if (code == null) MockResponse.Builder().code(503).body("Temporarily unavailable").build() else error(code, 503))
            sessions.completeResetTotp("012345"); server.takeRequest(5, TimeUnit.SECONDS)
            assertEquals("$code: today's uncertain path", ResetOutcome.UNCERTAIN, sessions.state.value.reset.outcome)
            assertNull(sessions.state.value.reset.pending)
            clock.now += 31_000
        }
    }

    @Test fun issue436AResetCodeIsRefusedExpiresOrIsLostButNeverResent() = runTest {
        pendingReset()
        server.enqueue(error("invalid_totp", 403))
        sessions.completeResetTotp("111111"); server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull("A wrong code keeps the pending reset", sessions.state.value.reset.pending)
        assertEquals("invalid_totp", sessions.state.value.error?.code)
        server.enqueue(error("reset_not_pending", 409))
        sessions.completeResetTotp("222222"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.EXPIRED, sessions.state.value.reset.outcome)
        assertNull(sessions.state.value.reset.pending)
        server.enqueue(challenge()); sessions.prepareReset(); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$c","methods":["recovery_code","totp"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(lostResponse())
        sessions.completeResetTotp("333333"); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(ResetOutcome.UNCERTAIN, sessions.state.value.reset.outcome)
        val before = server.requestCount
        sessions.completeResetTotp("333333")
        assertEquals("Never resent", before, server.requestCount)
    }

    // Change password (docs/milestones/account-sign-in.md).
    private val userAfter = """{"id":7,"username":"Alice","roles":["member"],"session_version":3,"guest":false}"""
    private fun changed() = json("""{"csrf_token":"$c","user":$userAfter}""", cookie = "SITE=fresh; Secure; HttpOnly; Path=/")
    private suspend fun changePassword() =
        io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open().changePassword("old-fixture", "new-fixture-value")
    /** password.php answers with [answer]; session.php says Alice on version 2 until [after] decides otherwise. */
    private fun passwordServer(answer: () -> MockResponse, after: () -> MockResponse) {
        var posted = false
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/password.php" -> { posted = true; answer() }
                "/api/v1/session.php" -> if (posted) after() else json(bootstrapBody(user, b))
                "/api/v1/logout.php" -> json("""{"status":"logged_out"}""")
                else -> error("not_found", 404)
            }
        }
    }

    @Test fun aChangedPasswordAdoptsTheFreshSignInAndSavesItsCookie() = runTest {
        val push = object : PushTeardown {
            val signIns = mutableListOf<Long?>()
            override fun retire(origin: String?, userId: Long?): Long? = null
            override fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?) { signIns += signedInAt }
            override fun stopsForGood() = true
        }
        sessions = repository(push)
        login(); drain()
        val before = sessions.state.value
        clock.now += 60_000
        passwordServer({ changed() }) { json(bootstrapBody(userAfter, c)) }
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.Changed, changePassword())
        val after = sessions.state.value
        assertEquals(SessionPhase.AUTHENTICATED, after.phase)
        assertEquals(3, after.user?.sessionVersion)
        assertTrue("A new sign-in, so every old callback is fenced", after.generation > before.generation)
        assertFalse(after.busy); assertFalse(after.passwordUnconfirmed)
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChangedNotice(pushStopped = true), after.passwordChanged)
        assertTrue(vault.saved!!.cookies.single().startsWith("SITE=fresh"))
        assertEquals("Push sees a new sign-in", clock.now, push.signIns.last())
        val sent = drain()
        val post = sent.single { it.url.encodedPath == "/api/v1/password.php" }
        assertEquals(b, post.headers["X-CSRF-Token"])
        assertEquals("""{"current_password":"old-fixture","new_password":"new-fixture-value"}""", post.body?.utf8())
        assertEquals("The fresh sign-in reads the session", "SITE=fresh", sent.last().headers["Cookie"])
        sessions.dismissPasswordChanged(after)
        assertNull(sessions.state.value.passwordChanged)
    }

    private suspend fun turnOffTwoStep() = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open().turnOffTwoStep()
    private fun twoStepServer(answer: () -> MockResponse, after: () -> MockResponse) {
        var posted = false
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/account/mfa/disable.php" -> { posted = true; answer() }
                "/api/v1/session.php" -> if (posted) after() else json(bootstrapBody(user, b))
                else -> error("not_found", 404)
            }
        }
    }

    /** The server ends every sign-in and answers with a new one, exactly as for a changed password. */
    @Test fun turningTwoStepOffAdoptsTheFreshSignInAndAsksForAProofFirst() = runTest {
        login(); drain()
        val before = sessions.state.value
        twoStepServer({ error("step_up_required", 403) }) { json(bootstrapBody(user, b)) }
        val refused = runCatching { turnOffTwoStep() }.exceptionOrNull() as ApiFailure
        assertEquals("The proof dialog follows", "step_up_required", refused.code)
        assertEquals(before, sessions.state.value)
        twoStepServer({ changed() }) { json(bootstrapBody(userAfter, c)) }
        assertEquals(io.github.thiesi.chitchat.core.account.SignInRenewal.Renewed, turnOffTwoStep())
        val after = sessions.state.value
        assertEquals(3, after.user?.sessionVersion); assertTrue(after.generation > before.generation)
        assertTrue(after.passwordChanged!!.twoStepOff)
        assertEquals("One request each", 2, requests("/api/v1/account/mfa/disable.php"))
    }

    @Test fun everyTwoStepRequestHasItsPathBodyAndToken() = runTest {
        login(); drain()
        val two = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val setup = io.github.thiesi.chitchat.core.account.AuthenticatorSetup("abcdefghijklmnop", "JBSWY3DPEHPK3PXP", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP")
        val code = "0123-4567-89AB-CDEF-0123-4567"
        suspend fun sent(path: String, body: String?, answer: String, call: suspend () -> Unit) {
            server.enqueue(json(answer)); call()
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/api/v1/account/mfa/$path", request.url.encodedPath)
            assertEquals(path, if (body == null) "GET" else "POST", request.method)
            if (body != null) { assertEquals(path, body, request.body?.utf8()); assertEquals(path, b, request.headers["X-CSRF-Token"]) }
        }
        sent("status.php", null, """{"mfa":{"available":true,"enabled":false,"required_by_admin_policy":false,"credentials":[],"recovery_codes_remaining":0}}""") {
            assertFalse(two.twoStepStatus().enabled)
        }
        sent("totp/begin.php", "{}", """{"enrollment_id":"${setup.id}","secret":"${setup.secret}","otpauth_uri":"${setup.uri}","algorithm":"SHA1","digits":6,"period_seconds":30}""") {
            assertEquals(setup.id, two.beginAuthenticator().id)
        }
        sent("totp/confirm.php", """{"enrollment_id":"${setup.id}","code":"123456"}""", """{"recovery_codes":["$code"]}""") {
            assertEquals(listOf(code), two.confirmAuthenticator(setup, "123456").values)
        }
        sent("totp/cancel.php", """{"enrollment_id":"${setup.id}"}""", "{}") { two.cancelAuthenticator(setup) }
        sent("totp/remove.php", "{}", "{}") { two.removeAuthenticator() }
        sent("rename.php", """{"credential_id":4,"label":"Laptop"}""", "{}") { two.renamePasskey(4, "Laptop") }
        sent("remove.php", """{"credential_id":4}""", "{}") { two.removePasskey(4) }
        sent("recovery-regenerate.php", "{}", """{"recovery_codes":["$code"]}""") { assertEquals(listOf(code), two.replaceRecoveryCodes().values) }
    }

    /** Three server policies count a confirm, so only its refusal holds the whole session. */
    @Test fun aTwoStepRefusalStaysWithItsBudgetExceptForTheCode() = runTest {
        login(); drain()
        val two = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val setup = io.github.thiesi.chitchat.core.account.AuthenticatorSetup("abcdefghijklmnop", "JBSWY3DPEHPK3PXP", "otpauth://totp/x")
        server.enqueue(limited(30))
        assertFalse((runCatching { two.beginAuthenticator() }.exceptionOrNull() as ApiFailure).localGate)
        assertEquals("No session-wide wait", 0L, sessions.state.value.retryAtMillis)
        assertTrue("The same budget", (runCatching { two.removePasskey(4) }.exceptionOrNull() as ApiFailure).localGate)
        server.enqueue(limited(25))
        assertFalse((runCatching { two.confirmAuthenticator(setup, "123456") }.exceptionOrNull() as ApiFailure).localGate)
        assertEquals(clock.now + 25_000, sessions.state.value.retryAtMillis)
    }

    @Test fun aLostTwoStepAnswerSaysNothingAboutThePassword() = runTest {
        login(); drain()
        twoStepServer({ error("server_error", 500) }) { json(bootstrapBody(user, b)) }
        assertEquals(io.github.thiesi.chitchat.core.account.SignInRenewal.NotChanged, turnOffTwoStep())
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        twoStepServer({ error("server_error", 500) }) { json(bootstrapBody()) }
        assertEquals(io.github.thiesi.chitchat.core.account.SignInRenewal.Unknown, turnOffTwoStep())
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertFalse("The password is the same either way", sessions.state.value.passwordUnconfirmed)
        assertEquals("Never resent", 2, requests("/api/v1/account/mfa/disable.php"))
    }

    @Test fun aWrongOrWeakPasswordLeavesTheSessionExactlyAsItWas() = runTest {
        login(); drain()
        val before = sessions.state.value
        for ((code, status, expected) in listOf(
            Triple("invalid_current_password", 403, io.github.thiesi.chitchat.core.account.PasswordChange.WrongCurrentPassword),
            Triple("weak_password", 400, io.github.thiesi.chitchat.core.account.PasswordChange.WeakPassword))) {
            passwordServer({ error(code, status) }) { json(bootstrapBody(user, b)) }
            assertEquals(expected, changePassword())
            assertEquals(before, sessions.state.value)
        }
        assertEquals("One request each", 2, requests("/api/v1/password.php"))
    }

    @Test fun offlineBeforeTheRequestIsDefiniteAndNeverPosts() = runTest {
        login(); drain()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        server.close()
        val result = access.changePassword("old-fixture", "new-fixture-value")
        assertTrue(result is io.github.thiesi.chitchat.core.account.PasswordChange.Failed)
        assertFalse(sessions.state.value.passwordUnconfirmed); assertFalse(sessions.state.value.busy)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aLostAnswerThatNeverCommittedSaysNothingChanged() = runTest {
        login(); drain()
        passwordServer({ error("server_error", 500) }) { json(bootstrapBody(user, b)) }
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.NotChanged, changePassword())
        assertFalse(sessions.state.value.passwordUnconfirmed); assertFalse(sessions.state.value.busy)
        assertEquals(2, sessions.state.value.user?.sessionVersion)
        assertEquals("Never resent", 1, requests("/api/v1/password.php"))
    }

    @Test fun aLostAnswerThatCommittedEndsTheSessionAndTheSignInFormKnows() = runTest {
        login(); drain()
        passwordServer({ error("server_error", 500) }) { json(bootstrapBody()) }
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.Unknown, changePassword())
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertTrue(sessions.state.value.passwordUnconfirmed)
        sessions.connect(address())
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertTrue("Still said on the sign-in form", sessions.state.value.passwordUnconfirmed)
        assertEquals("Never resent", 1, requests("/api/v1/password.php"))
    }

    @Test fun aLostAnswerThatCannotBeCheckedStaysUnknownUntilTheNextSessionRead() = runTest {
        login(); drain()
        var reachable = false
        passwordServer({ error("server_error", 500) }) { if (reachable) json(bootstrapBody(user, b)) else error("server_error", 500) }
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.Unknown, changePassword())
        assertTrue(sessions.state.value.passwordUnconfirmed)
        reachable = true
        sessions.refresh()
        assertFalse("The old sign-in still works, so nothing changed", sessions.state.value.passwordUnconfirmed)
    }

    /** The server ends every old sign-in as part of the change, and that news can overtake the answer. */
    @Test fun theOldSignInEndingMidChangeNeverEndsTheSession() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        val stale = sessions.openAccess()
        var posted = false
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/password.php" -> { arrived.countDown(); release.await(10, TimeUnit.SECONDS); posted = true; changed() }
                "/api/v1/session.php" -> json(if (posted) bootstrapBody(userAfter, c) else bootstrapBody(user, b))
                else -> error("authentication_required", 401)
            }
        }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val change = async(Dispatchers.IO) { access.changePassword("old-fixture", "new-fixture-value") }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        assertFalse("The stream's forced_logout waits for the answer", sessions.invalidateFromRealtime(stale))
        val late = runCatching { sessions.authorized(stale) { signInPlaces() } }.exceptionOrNull()
        assertEquals(401, (late as ApiFailure).status)
        assertEquals("An old request's 401 doesn't end it either", SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        release.countDown()
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.Changed,
            withContext(Dispatchers.IO) { withTimeout(10_000) { change.await() } })
        assertEquals(3, sessions.state.value.user?.sessionVersion)
    }

    @Test fun signingOutMidChangeStaysSignedOutAndEndsTheFreshSignInToo() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        login(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = holding("/api/v1/password.php", { changed() }, arrived, release) { json(bootstrapBody(user, b)) }
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val change = async(Dispatchers.IO) { access.changePassword("old-fixture", "new-fixture-value") }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        sessions.signOut()
        release.countDown()
        withContext(Dispatchers.IO) { withTimeout(10_000) { change.await() } }
        assertEquals(SessionPhase.SIGNED_OUT, sessions.state.value.phase)
        assertNull(vault.saved)
        assertEquals("The old sign-in and the fresh one", listOf("SITE=auth", "SITE=fresh"),
            drain().filter { it.url.encodedPath == "/api/v1/logout.php" }.map { it.headers["Cookie"] })
    }

    @Test fun signInPlacesAreOfferedOnlyByAnActualCapability() = runTest {
        login()
        for ((value, offered) in listOf("true" to true, "false" to false, "\"true\"" to false, "null" to false)) {
            server.enqueue(json(bootstrapBody(user, b).replace("\"schema_version\":1", "\"schema_version\":1,\"signed_in_sessions\":$value")))
            sessions.refresh()
            assertEquals(value, offered, sessions.state.value.signInPlacesOffered)
        }
    }

    @Test fun signingPlacesOutSendsOneRequestEach() = runTest {
        login(); drain()
        val access = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open()
        val id = "p".repeat(43)
        server.enqueue(json("""{"revoked":true}"""))
        access.signOutPlace(id)
        assertEquals("""{"id":"$id"}""", server.takeRequest(5, TimeUnit.SECONDS)?.body?.utf8())
        server.enqueue(json("""{"revoked_count":2}"""))
        assertEquals(2, access.signOutOtherPlaces())
        assertEquals("/api/v1/account/sessions/revoke-others.php", server.takeRequest(5, TimeUnit.SECONDS)?.url?.encodedPath)
        server.enqueue(json("""{"revoked":false}"""))
        assertEquals(FailureKind.INCOMPATIBLE, (runCatching { access.signOutPlace(id) }.exceptionOrNull() as ApiFailure).kind)
    }

    // Choose a new username (username-change.md).
    private val renamedUser = """{"id":7,"username":"member-k7q2xm","roles":["member"],"session_version":2,"guest":false,
        "username_change":{"required":true,"required_at":"2026-11-12T10:00:00+00:00","reason":" It was reported. ","sign_in_with_previous_username":true}}"""

    @Test fun aRequiredUsernameComesFromTheSessionAndOnlyAnActualTrueRequiresIt() = runTest {
        login()
        assertNull(sessions.state.value.requiredUsername)
        server.enqueue(json(bootstrapBody(renamedUser, b))); sessions.refresh()
        val required = checkNotNull(sessions.state.value.requiredUsername)
        assertEquals("It was reported.", required.reason); assertTrue(required.previousSignsIn)
        assertEquals("member-k7q2xm", sessions.state.value.user?.username)
        assertFalse("The moderator's text is never printed", sessions.state.value.toString().contains("It was reported"))
        for (change in listOf("null", "{}", """{"required":"true","reason":"x"}""", """{"required":false,"reason":"x"}""", "[]")) {
            server.enqueue(json(bootstrapBody(user.dropLast(1) + ""","username_change":$change}""", b))); sessions.refresh()
            assertNull(change, sessions.state.value.requiredUsername)
        }
    }

    @Test fun aChosenUsernameIsAdoptedIntoTheSameSession() = runTest {
        login(); server.enqueue(json(bootstrapBody(renamedUser, b))); sessions.refresh(); drain()
        val before = sessions.state.value
        server.enqueue(json("""{"user":{"id":7,"username":"Rowan","roles":["member"],"session_version":2,"guest":false,"username_change":null}}"""))
        assertEquals(io.github.thiesi.chitchat.core.account.UsernameChoice.Saved("Rowan"), sessions.chooseUsername("Rowan", before))
        val post = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/account/username.php", post.url.encodedPath)
        assertEquals("""{"username":"Rowan"}""", post.body?.utf8()); assertEquals(b, post.headers["X-CSRF-Token"])
        val after = sessions.state.value
        assertEquals("Rowan", after.user?.username); assertNull(after.requiredUsername)
        assertEquals(before.generation, after.generation); assertEquals(before.user?.sessionVersion, after.user?.sessionVersion)
    }

    @Test fun usernameRefusalsAreTypedAndALostAnswerIsUnknownNeverResent() = runTest {
        login(); server.enqueue(json(bootstrapBody(renamedUser, b))); sessions.refresh(); drain()
        for ((reply, expected) in listOf(error("invalid_username", 400) to io.github.thiesi.chitchat.core.account.UsernameChoice.Invalid,
            error("username_taken", 409) to io.github.thiesi.chitchat.core.account.UsernameChoice.Taken,
            error("username_change_not_required", 409) to io.github.thiesi.chitchat.core.account.UsernameChoice.NotRequired,
            error("server_error", 500) to io.github.thiesi.chitchat.core.account.UsernameChoice.Unknown)) {
            server.enqueue(reply)
            assertEquals(expected, sessions.chooseUsername("Rowan", sessions.state.value))
            assertEquals("One request", 1, requests("/api/v1/account/username.php"))
            assertNotNull("Still required until a session read says otherwise", sessions.state.value.requiredUsername)
        }
    }

    @Test fun aWriteRefusedForTheUsernameIsCountedOnceAndFencedToItsSession() = runTest {
        signedInWithAccess()
        val api = apis.last()
        api.onUsernameRefused?.invoke("another scope")
        withContext(Dispatchers.Default) { settled() }
        assertEquals(0L, sessions.state.value.usernameRefusal)
        server.enqueue(error("username_change_required", 403)); sessions.acceptRules(4, sessions.state.value)
        withContext(Dispatchers.Default) { withTimeout(5_000) { sessions.state.first { it.usernameRefusal > 0 } } }
        assertEquals(1L, sessions.state.value.usernameRefusal)
        assertFalse("Not the rules", sessions.state.value.rulesRefused)
    }

    // Guest visits (guest-access.md).
    private val guest = """{"id":90,"username":"Guest-k7q2","roles":["guest"],"session_version":1,"guest":true,
        "guest_expires_at":"2026-12-12 09:30:00+00"}"""
    private fun offering(person: String = "null", csrf: String = a) = bootstrapBody(person, csrf).dropLast(1) + ""","guest_access":true}"""
    private fun visit() = json("""{"csrf_token":"$b","user":$guest}""", 201, "SITE=guest; Secure; HttpOnly; Path=/")
    private suspend fun visitsOffered() {
        server.enqueue(json(offering(), cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address()); take()
        assertEquals(true, sessions.state.value.public?.guestVisits)
    }
    private suspend fun visiting() {
        visitsOffered()
        server.enqueue(json("""{"challenge":null}""")); server.enqueue(visit())
        sessions.startVisit(null); take(); take()
        assertEquals(SessionPhase.GUEST, sessions.state.value.phase)
    }

    @Test fun onlyAnActualTrueOffersAVisitAndWithoutItNothingIsSent() = runTest {
        for (value in listOf("false", "null", "\"true\"", "1")) {
            server.enqueue(json(bootstrapBody().dropLast(1) + ""","guest_access":$value}"""))
            sessions.connect(address()); take()
            assertEquals(value, false, sessions.state.value.public?.guestVisits)
        }
        sessions.startVisit(null)
        assertEquals(4, server.requestCount)
        assertEquals(GuestStart.IDLE, sessions.state.value.guestStart)
    }

    @Test fun aVisitSolvesAFreshCheckSendsOnePostAndIsNeverStored() = runTest {
        visitsOffered()
        server.enqueue(json("""{"challenge":{"nonce":"0123456789abcdef0123456789abcdef","bits":4}}"""))
        server.enqueue(visit())
        sessions.startVisit(4)
        assertEquals("/api/v1/guest/challenge.php", take().url.encodedPath)
        val request = take()
        assertEquals("/api/v1/guest/start.php", request.url.encodedPath)
        assertEquals(a, request.headers["X-CSRF-Token"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains(""""challenge_nonce":"0123456789abcdef0123456789abcdef"""") &&
            body.contains(""""accepted_rules_version":4"""))
        val state = sessions.state.value
        assertEquals(SessionPhase.GUEST, state.phase)
        assertTrue(state.signedIn); assertFalse(state.busy); assertFalse(state.canChangeServer)
        assertEquals("Guest-k7q2", state.user?.username)
        assertEquals(Instant.parse("2026-12-12T09:30:00Z"), state.visitEnds)
        assertNull(vault.saved); assertEquals(0, vault.saves)
        assertEquals(3, server.requestCount)
    }

    @Test fun aGuestSeesOtherPeoplesPictures() = runTest {
        visiting()
        server.enqueue(MockResponse.Builder().code(404).build())
        assertEquals(io.github.thiesi.chitchat.core.media.PictureReply.None,
            io.github.thiesi.chitchat.core.media.SessionProfilePictures(sessions).load(8, sessions.state.value, null))
        assertEquals("/api/v1/avatars/show.php", take().url.encodedPath)
        assertEquals(SessionPhase.GUEST, sessions.state.value.phase)
    }

    @Test fun everyRefusedVisitIsNamedAndLeavesSigningInAlone() = runTest {
        for ((status, code, expected) in listOf(Triple(403, "guest_access_blocked", GuestStart.BLOCKED),
            Triple(429, "guest_limit_reached", GuestStart.FULL), Triple(403, "guest_access_disabled", GuestStart.NOT_OFFERED))) {
            visitsOffered()
            server.enqueue(json("""{"challenge":null}""")); server.enqueue(error(code, status))
            sessions.startVisit(null); take(); take()
            val state = sessions.state.value
            assertEquals(code, expected, state.guestStart)
            assertEquals(SessionPhase.ANONYMOUS, state.phase)
            assertFalse(state.busy); assertFalse(state.refreshRequired); assertNull(state.error)
            assertEquals("$code sets no session-wide wait", 0L, state.retryAtMillis)
            assertEquals(code, expected != GuestStart.NOT_OFFERED, state.public?.guestVisits)
        }
        // The session still works for an ordinary sign-in.
        server.enqueue(signedIn()); sessions.signIn("Alice", "fixture-password", false); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aRefusedCheckSendsNoStart() = runTest {
        visitsOffered()
        server.enqueue(error("guest_access_disabled", 403))
        sessions.startVisit(null)
        assertEquals("/api/v1/guest/challenge.php", take().url.encodedPath)
        assertEquals(GuestStart.NOT_OFFERED, sessions.state.value.guestStart)
        assertEquals(2, server.requestCount)
    }

    @Test fun changedRulesAreReadAgainAndTheVisitIsNotResent() = runTest {
        visitsOffered()
        server.enqueue(json("""{"challenge":null}""")); server.enqueue(error("rules_version_outdated", 409))
        server.enqueue(json(offering().dropLast(1) + publishedRules.replace("\"version\":4", "\"version\":5")))
        sessions.startVisit(4)
        assertEquals(listOf("/api/v1/guest/challenge.php", "/api/v1/guest/start.php", "/api/v1/session.php"),
            List(3) { take().url.encodedPath })
        assertEquals(GuestStart.RULES_CHANGED, sessions.state.value.guestStart)
        assertEquals(5, sessions.state.value.public?.policies?.rules?.version)
        assertEquals(4, server.requestCount)
    }

    /** A lost answer may be a started visit: one session read settles it, never a second start. */
    @Test fun aLostAnswerIsSettledByASessionReadOnly() = runTest {
        for (started in listOf(true, false)) {
            visitsOffered()
            server.enqueue(json("""{"challenge":null}""")); server.enqueue(error("server_error", 500))
            sessions.startVisit(null); take(); take()
            assertEquals(GuestStart.UNKNOWN, sessions.state.value.guestStart)
            assertTrue(sessions.state.value.refreshRequired)
            val before = server.requestCount
            sessions.startVisit(null)
            assertEquals("Nothing starts before the read", before, server.requestCount)
            server.enqueue(json(offering(if (started) guest else "null", b)))
            sessions.refresh()
            assertEquals("/api/v1/session.php", take().url.encodedPath)
            assertEquals(if (started) SessionPhase.GUEST else SessionPhase.ANONYMOUS, sessions.state.value.phase)
            assertEquals(if (started) GuestStart.IDLE else GuestStart.NOT_STARTED, sessions.state.value.guestStart)
            assertEquals(started, sessions.state.value.visitEnds != null)
            if (started) { server.enqueue(json("{}")); sessions.signOut(); take() }
        }
    }

    @Test fun aVisitThatEndsNamesTheGuestUntilTheNextConnection() = runTest {
        visiting()
        server.enqueue(json(offering()))
        sessions.refresh(); take()
        assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
        assertEquals("Guest-k7q2", sessions.state.value.endedVisit?.name)
        server.enqueue(json(offering()))
        sessions.connect(address()); take()
        assertNull(sessions.state.value.endedVisit)
        assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
    }

    /** As on the server, every call is closed to a guest unless it opts in. */
    @Test fun aGuestReachesOnlyWhatOptsIn() = runTest {
        visiting()
        val rooms = io.github.thiesi.chitchat.core.rooms.SessionRoomRepository(sessions)
        server.enqueue(json(roomList))
        assertEquals(1, rooms.list().size)
        assertEquals("/api/v1/rooms/list.php", take().url.encodedPath)
        val before = server.requestCount
        val state = sessions.state.value
        suspend fun closed(block: suspend () -> Unit) {
            try { block(); fail("Open to a guest") } catch (failure: ApiFailure) { assertEquals(FailureKind.EXPIRED, failure.kind) }
        }
        closed { rooms.transferSnapshot(42) }
        closed { rooms.snapshot(42) }
        closed { rooms.invite(42, 8) }
        closed { rooms.candidates(42, "ann") }
        closed { sessions.openAccess(state) }
        closed { io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open() }
        closed { io.github.thiesi.chitchat.core.direct.SessionDirectRepository(sessions).inbox() }
        assertEquals("Refused on the phone", before, server.requestCount)
        assertNull(vault.saved)
    }

    // Signing in with another service in the browser (native-auth.md).
    private val google = """[{"id":"google","label":"Google"}]"""
    private val transaction = "fixture-transaction-000001"
    private fun withProviders(person: String = "null", csrf: String = a, pending: String = "null", handoff: String = "true") =
        bootstrapBody(person, csrf).replace(""""sign_in_providers":[]""", """"sign_in_providers":$google""")
            .replace(""""schema_version":1""", """"schema_version":1,"native_auth_handoff":$handoff""").dropLast(1) + ""","pending_sign_up":$pending}"""
    private suspend fun providersOffered() {
        server.enqueue(json(withProviders(), cookie = "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect(address()); take()
        assertEquals(true, sessions.state.value.public?.browserSignIn)
    }
    private fun started(url: String = server.url("/native-auth.php").toString() + "?transaction_id=$transaction&entry=fixture") =
        json("""{"transaction_id":"$transaction","browser_url":"$url","expires_at":"2026-12-12T09:30:00Z"}""")
    private fun sent(request: mockwebserver3.RecordedRequest, name: String) =
        Regex(""""$name":"([^"]*)"""").find(request.body!!.utf8())?.groupValues?.get(1)
    /** Starts a sign-in and returns its start request and the matching return. */
    private suspend fun waiting(restore: Boolean = false): Pair<mockwebserver3.RecordedRequest, BrowserReturn> {
        providersOffered()
        server.enqueue(started())
        assertNotNull(sessions.startBrowser("google", restore))
        val request = take()
        return request to comingBack(sent(request, "state")!!)
    }
    private fun comingBack(state: String, code: String = "fixture-return-code-0001", from: String = transaction) = BrowserReturn.from(
        "de.networkxxiii.chitchat:/native-auth/callback?code=$code&transaction_id=$from&state=$state", "de.networkxxiii.chitchat")!!
    private fun exchanged(outcome: String, fields: String, purpose: String = "login", status: Int = 200) =
        json("""{"outcome":"$outcome","purpose":"$purpose","csrf_token":"$b",$fields}""", status, "SITE=auth; Secure; HttpOnly; Path=/")

    @Test fun aBrowserSignInNeedsTheServersOffer() = runTest {
        for (value in listOf("false", "null", "\"true\"")) {
            server.enqueue(json(withProviders(handoff = value))); sessions.connect(address()); take()
            assertEquals(value, false, sessions.state.value.public?.browserSignIn)
            assertNull(sessions.startBrowser("google", false))
        }
        providersOffered()
        assertNull("Only a service the server lists", sessions.startBrowser("twitch", false))
        assertEquals(4, server.requestCount)
        assertFalse(sessions.state.value.busy)
    }

    @Test fun aBrowserSignInKeepsItsSecretsAndSignsInWithOneExchange() = runTest {
        val (start, back) = waiting()
        assertEquals("/api/v1/native-auth/start.php", start.url.encodedPath)
        assertEquals("login", sent(start, "purpose")); assertEquals("google", sent(start, "provider")); assertEquals("S256", sent(start, "code_challenge_method"))
        assertNull("The verifier never leaves before the exchange", sent(start, "code_verifier"))
        val shown = sessions.state.value.browser!!
        assertEquals("Google", shown.provider.label); assertFalse(sessions.state.value.busy)
        assertFalse("Not printed", sessions.state.value.toString().contains("entry=fixture"))
        server.enqueue(exchanged("completed", """"user":$user,"restored":false"""))
        sessions.finishBrowser(back)
        val exchange = take()
        assertEquals("/api/v1/native-auth/exchange.php", exchange.url.encodedPath)
        assertEquals(transaction, sent(exchange, "transaction_id")); assertEquals("fixture-return-code-0001", sent(exchange, "code"))
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(sent(exchange, "code_verifier")!!.toByteArray())
        assertEquals(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest), sent(start, "code_challenge"))
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals("Alice", sessions.state.value.user?.username)
        assertNull(sessions.state.value.browser); assertNotNull(vault.saved)
        val before = server.requestCount
        sessions.finishBrowser(back)
        assertEquals("The same return is worth nothing twice", before, server.requestCount)
    }

    @Test fun aReturnThatDoesNotMatchChangesNothing() = runTest {
        val (start, back) = waiting()
        val state = sent(start, "state")!!
        val before = server.requestCount
        sessions.finishBrowser(comingBack("x".repeat(43)))
        sessions.finishBrowser(comingBack(state, from = "another-transaction-0001"))
        assertEquals(before, server.requestCount)
        assertNotNull("Still waiting", sessions.state.value.browser?.page)
        server.enqueue(exchanged("completed", """"user":$user,"restored":false"""))
        sessions.finishBrowser(back); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aReturnThisAppNoLongerKnowsSaysSoAndSendsNothing() = runTest {
        providersOffered()
        sessions.finishBrowser(comingBack("x".repeat(43)))
        assertTrue(sessions.state.value.browserInterrupted)
        assertEquals(1, server.requestCount)
        sessions.selectAuthFlow(AuthFlow.SIGN_IN)
        assertFalse(sessions.state.value.browserInterrupted)
    }

    @Test fun thePageMustBeTheChosenServersOwn() = runTest {
        val port = server.port
        for (url in listOf("https://elsewhere.example/native-auth.php?entry=x", "http://localhost:$port/native-auth.php?entry=x",
            "https://localhost:$port/other.php?entry=x", "https://localhost:1/native-auth.php", "https://me@localhost:$port/native-auth.php")) {
            providersOffered()
            server.enqueue(started(url))
            assertNull(url, sessions.startBrowser("google", false)); take()
            assertNull(url, sessions.state.value.browser)
            assertEquals(url, BrowserProblem.NOT_HERE, sessions.state.value.error?.browserProblem())
            assertEquals("Signing in with a password still works", 0L, sessions.state.value.retryAtMillis)
            assertFalse(sessions.state.value.refreshRequired)
        }
    }

    @Test fun aServerThatDoesNotTrustTheAppLeavesPasswordsUsable() = runTest {
        for ((status, code) in listOf(503 to "native_auth_unavailable", 403 to "native_client_unavailable")) {
            providersOffered()
            server.enqueue(error(code, status))
            assertNull(sessions.startBrowser("google", false)); take()
            assertEquals(code, BrowserProblem.NOT_HERE, sessions.state.value.error?.browserProblem())
            assertEquals(code, 0L, sessions.state.value.retryAtMillis)
            assertEquals(AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        }
        server.enqueue(signedIn()); sessions.signIn("Alice", "fixture-password"); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun aBrowserSignInCanStillNeedTheSecondStep() = runTest {
        val (_, back) = waiting()
        server.enqueue(exchanged("pending_mfa", """"user":null,"mfa_required":true,"methods":["passkey","recovery_code","totp"]""", status = 202))
        sessions.finishBrowser(back); take()
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertEquals(true, sessions.state.value.pendingMfa?.totpOffered)
        assertNull(sessions.state.value.browser); assertNull(vault.saved)
    }

    @Test fun restoringInTheBrowserAsksForThatAndAcceptsNothingElse() = runTest {
        val (start, back) = waiting(restore = true)
        assertEquals("restore", sent(start, "purpose")); assertEquals(AuthFlow.RESTORE, sessions.state.value.authFlow)
        server.enqueue(exchanged("completed", """"user":$user,"restored":true""", purpose = "restore"))
        sessions.finishBrowser(back); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase); assertTrue(sessions.state.value.accountRestored)

        server.enqueue(json("{}")); sessions.signOut(); take()
        val (_, other) = waiting(restore = true)
        server.enqueue(exchanged("completed", """"user":$user,"restored":false"""))
        sessions.finishBrowser(other); take()
        assertEquals(FailureKind.INCOMPATIBLE, sessions.state.value.error?.kind); assertNull(sessions.state.value.user)
    }

    private suspend fun someoneNew() {
        val (_, back) = waiting()
        server.enqueue(exchanged("pending_sign_up", """"user":null,"pending_sign_up":{"id":"google","label":"Google"}""", status = 202))
        sessions.finishBrowser(back); take()
        assertEquals("Google", sessions.state.value.pendingSignUp?.label)
        assertEquals(AuthFlow.REGISTER, sessions.state.value.authFlow); assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        server.enqueue(json("""{"challenge":null}""")); sessions.prepareRegistration(); take()
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
    }

    @Test fun someoneNewChoosesAUsernameAndGetsAnAccountWithoutAPassword() = runTest {
        someoneNew()
        server.enqueue(json("""{"csrf_token":"$c","user":$user}""", 201, "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.register("Alice", "", null)
        val request = take()
        assertEquals("/api/v1/oidc/register.php", request.url.encodedPath); assertEquals(b, request.headers["X-CSRF-Token"])
        assertEquals("Alice", sent(request, "username")); assertFalse(request.body!!.utf8().contains("password"))
        val state = sessions.state.value
        assertEquals(SessionPhase.AUTHENTICATED, state.phase); assertNull(state.pendingSignUp)
        assertNull("This account never has a recovery key", state.recoveryKeyUndelivered)
    }

    @Test fun aTakenUsernameKeepsTheSignUpAndAnExpiredOneStartsAgain() = runTest {
        someoneNew()
        server.enqueue(error("username_taken", 409)); server.enqueue(json("""{"challenge":null}"""))
        sessions.register("Alice", "", null); take()
        assertEquals("username_taken", sessions.state.value.error?.code); assertNotNull(sessions.state.value.pendingSignUp)
        if (sessions.state.value.registration != RegistrationPreparation.READY) { sessions.prepareRegistration() }
        take()
        server.enqueue(error("oidc_sign_up_expired", 400))
        sessions.register("Alicia", "", null); take()
        val state = sessions.state.value
        assertEquals(BrowserProblem.TOO_LATE, state.error?.browserProblem())
        assertNull(state.pendingSignUp); assertEquals(AuthFlow.SIGN_IN, state.authFlow); assertFalse(state.registrationMayHaveSucceeded)
    }

    @Test fun leavingASignUpTellsTheServerAndMakesNoAccount() = runTest {
        someoneNew()
        server.enqueue(json("{}")); sessions.cancelSignUp()
        assertEquals("/api/v1/oidc/cancel-sign-up.php", take().url.encodedPath)
        assertNull(sessions.state.value.pendingSignUp); assertEquals(AuthFlow.SIGN_IN, sessions.state.value.authFlow)
        // An old sign-up the server still remembers isn't taken up again by itself.
        server.enqueue(json(withProviders(pending = """{"id":"google","label":"Google"}"""))); sessions.refresh(); take()
        assertNull(sessions.state.value.pendingSignUp); assertNull(sessions.state.value.error)
    }

    /** A lost exchange may have signed in. One session read settles it; the code is never sent again. */
    @Test fun aLostExchangeIsSettledByOneSessionRead() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        for (case in listOf("in", "new", "nothing")) {
            val (_, back) = waiting()
            server.enqueue(lostResponse())
            server.enqueue(json(withProviders(if (case == "in") user else "null", b, if (case == "new") """{"id":"google","label":"Google"}""" else "null")))
            sessions.finishBrowser(back)
            assertEquals(case, listOf("/api/v1/native-auth/exchange.php", "/api/v1/session.php"), List(2) { take().url.encodedPath })
            val state = sessions.state.value
            assertNull(case, state.browser); assertFalse(case, state.busy); assertFalse(case, state.refreshRequired)
            when (case) {
                "in" -> { assertEquals(SessionPhase.AUTHENTICATED, state.phase); server.enqueue(json("{}")); sessions.signOut(); take() }
                "new" -> { assertEquals("Google", state.pendingSignUp?.label); assertEquals(AuthFlow.REGISTER, state.authFlow) }
                else -> { assertEquals(SessionPhase.ANONYMOUS, state.phase); assertEquals(BrowserProblem.START_AGAIN, state.error?.browserProblem()) }
            }
        }
    }

    @Test fun cancellingStopsTheWaitAtOnceAndALateReturnIsIgnored() = runTest {
        val (_, back) = waiting()
        server.enqueue(json("{}")); sessions.cancelBrowser()
        val request = take()
        assertEquals("/api/v1/native-auth/cancel.php", request.url.encodedPath); assertEquals(transaction, sent(request, "transaction_id"))
        assertNull(sessions.state.value.browser)
        val before = server.requestCount
        sessions.finishBrowser(back)
        assertEquals(before, server.requestCount); assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
        assertFalse("Nothing was interrupted", sessions.state.value.browserInterrupted)
    }

    // Connecting a service, and confirming with one, while signed in: the server replaces the session's ID and token.
    private suspend fun member() {
        login()
        server.enqueue(json(withProviders(user, b))); sessions.refresh(); take()
        assertEquals(true, sessions.state.value.public?.browserSignIn)
    }
    private fun accounts() = io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions)
    private fun replaced(purpose: String, person: String = user) =
        json("""{"outcome":"completed","purpose":"$purpose","csrf_token":"$c","user":$person}""", cookie = "SITE=after; Secure; HttpOnly; Path=/")
    private val methodsList = """{"providers":$google,"identities":[{"provider":"google","label":"Google","linked_at":"2026-10-04T12:00:00+00:00","last_used_at":null}],"has_password":false}"""
    private suspend fun pageShown() = sessions.state.first { it.browser?.page != null }.browser!!

    @Test fun connectingAServiceKeepsTheSignInUnderItsNewIdAndToken() = runTest {
        member()
        val before = sessions.state.value
        val other = sessions.openAccess()
        val access = accounts().open()
        server.enqueue(started())
        val connecting = async { access.connect("google") }
        assertEquals(BrowserPurpose.CONNECT, pageShown().purpose)
        val start = take()
        assertEquals("link", sent(start, "purpose")); assertEquals(b, start.headers["X-CSRF-Token"])
        assertTrue("Waiting holds nothing else up", sessions.state.value.let { !it.busy && it.signedIn } && connecting.isActive)
        server.enqueue(replaced("link"))
        sessions.finishBrowser(comingBack(sent(start, "state")!!)); connecting.await()
        val exchange = take()
        assertEquals("SITE=auth", exchange.headers["Cookie"]); assertEquals(b, exchange.headers["X-CSRF-Token"])
        val after = sessions.state.value
        assertEquals("The same sign-in", before.generation, after.generation)
        assertEquals(SessionPhase.AUTHENTICATED, after.phase); assertNull(after.browser); assertFalse(after.busy); assertNull(after.error)
        assertTrue(vault.saved!!.cookies.single().startsWith("SITE=after"))
        // The flow that waited carries on; another one that still holds the old token sends nothing.
        server.enqueue(json(methodsList))
        assertEquals("Google", access.signInMethods().connected.single().provider.label)
        assertEquals("SITE=after", take().headers["Cookie"])
        val count = server.requestCount
        val stale = runCatching { sessions.authorized(other) { signInPlaces() } }.exceptionOrNull() as ApiFailure
        assertEquals(LocalRefusal.SESSION_NOT_READY, stale.code); assertEquals(count, server.requestCount)
        server.enqueue(json("""{"status":"disconnected"}""")); accounts().open().disconnect("google")
        assertEquals(c, take().headers["X-CSRF-Token"])
    }

    /** Sent with the old cookie, answered after it was replaced: a 401 and a new signed-out cookie mean nothing here. */
    @Test fun aRequestTheReplacementOvertookNeverSignsOut() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        member(); drain()
        val arrived = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        var after: String? = null
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/native-auth/start.php" -> started()
                "/api/v1/native-auth/exchange.php" -> replaced("step_up")
                "/api/v1/account/identities/list.php" -> { after = request.headers["Cookie"]; json(methodsList) }
                else -> { arrived.countDown(); release.await(10, TimeUnit.SECONDS)
                    json("""{"error":{"code":"authentication_required","message":"fixture"}}""", 401, "SITE=stranger; Secure; HttpOnly; Path=/") }
            }
        }
        val access = accounts().open()
        val late = async(Dispatchers.IO) { runCatching { accounts().open().signInPlaces() }.exceptionOrNull() }
        withContext(Dispatchers.IO) { assertTrue(arrived.await(10, TimeUnit.SECONDS)) }
        val confirming = async(Dispatchers.IO) { access.confirmInBrowser("google") }
        pageShown()
        val start = drain().single { it.url.encodedPath.endsWith("start.php") }
        assertEquals("step_up", sent(start, "purpose"))
        sessions.finishBrowser(comingBack(sent(start, "state")!!))
        withContext(Dispatchers.IO) { withTimeout(10_000) { confirming.await() } }
        release.countDown()
        val failure = withContext(Dispatchers.IO) { withTimeout(10_000) { late.await() } } as ApiFailure
        assertEquals("Not news about this sign-in", LocalRefusal.SESSION_NOT_READY, failure.code)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        access.signInMethods()
        assertEquals("SITE=after", after)
    }

    @Test fun aRefusedConfirmationLeavesTheSignInAsItWas() = runTest {
        member()
        for ((code, status) in listOf("code_expired" to 410, "identity_changed" to 409, "passkey_step_up_required" to 403,
            "provider_reauthentication_required" to 403, "rate_limited" to 429)) {
            val access = accounts().open()
            server.enqueue(started())
            val confirming = async { runCatching { access.confirmInBrowser("google") }.exceptionOrNull() }
            pageShown()
            server.enqueue(error(code, status))
            sessions.finishBrowser(comingBack(sent(take(), "state")!!)); take()
            assertEquals(code, (confirming.await() as ApiFailure).code)
            val state = sessions.state.value
            assertTrue(code, state.phase == SessionPhase.AUTHENTICATED && !state.busy && !state.refreshRequired && state.error == null && state.browser == null)
            assertEquals(code, 0L, state.retryAtMillis)
            server.enqueue(json(methodsList)); access.signInMethods()
            assertEquals("Still the old one", "SITE=auth", take().headers["Cookie"])
        }
    }

    /** The old session may be gone with the lost answer. One read says; the code is never sent again. */
    @Test fun aLostReplacementIsSettledByOneSessionRead() = runTest {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        for (kept in listOf(true, false)) {
            member()
            val access = accounts().open()
            server.enqueue(started())
            val connecting = async { runCatching { access.connect("google") }.exceptionOrNull() }
            pageShown()
            val state = sent(take(), "state")!!
            server.enqueue(lostResponse())
            server.enqueue(json(if (kept) withProviders(user, b) else withProviders()))
            sessions.finishBrowser(comingBack(state))
            assertEquals(listOf("/api/v1/native-auth/exchange.php", "/api/v1/session.php"), List(2) { take().url.encodedPath })
            val failure = connecting.await()
            if (kept) {
                assertEquals(BrowserProblem.START_AGAIN, (failure as ApiFailure).browserProblem())
                assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase); assertFalse(sessions.state.value.refreshRequired)
                server.enqueue(json("{}")); sessions.signOut(); take()
            } else assertEquals(SessionPhase.INVALIDATED, sessions.state.value.phase)
            assertNull(sessions.state.value.browser)
        }
    }

    @Test fun notWaitingAnyLongerTellsTheServerOnceAndALateReturnIsIgnored() = runTest {
        member()
        val access = accounts().open()
        server.enqueue(started())
        val connecting = async { access.connect("google") }
        pageShown()
        val start = take()
        server.enqueue(json("{}"))
        connecting.cancelAndJoin()
        val cancel = take()
        assertEquals("/api/v1/native-auth/cancel.php", cancel.url.encodedPath); assertEquals(transaction, sent(cancel, "transaction_id"))
        assertNull(sessions.state.value.browser)
        val count = server.requestCount
        sessions.finishBrowser(comingBack(sent(start, "state")!!))
        assertEquals(count, server.requestCount); assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    /** An operator's setting for browser sign-in (a 503) is no reason to hold the whole session back. */
    @Test fun aServerThatDoesNotKnowTheAppOnlyRefusesThis() = runTest {
        member()
        server.enqueue(error("native_client_unavailable", 503))
        val failure = runCatching { accounts().open().connect("google") }.exceptionOrNull() as ApiFailure; take()
        assertEquals(BrowserProblem.NOT_HERE, failure.browserProblem())
        assertTrue(sessions.state.value.let { it.retryAtMillis == 0L && it.error == null && it.browser == null && it.signedIn })
    }

    @Test fun onlyServicesTheServerOffersCanConfirmAndNoneWithTwoStepSignIn() = runTest {
        member()
        fun status(on: Boolean) = json("""{"mfa":{"enabled":$on,"recovery_codes_remaining":${if (on) 8 else 0}}}""")
        for ((two, list, expected) in listOf(Triple(false, methodsList, listOf("google")), Triple(true, methodsList, emptyList()),
            Triple(false, methodsList.replace(""""provider":"google"""", """"provider":"gone""""), emptyList()),
            Triple(false, methodsList.replace("2026-10-04T12:00:00+00:00", "once"), emptyList()))) {
            server.enqueue(status(two)); server.enqueue(json(list))
            val methods = accounts().open().verificationMethods(); take(); take()
            assertEquals(list, expected, methods.providers.map { it.id })
            assertFalse(methods.hasPassword)
        }
    }

    @Test fun theFirstPasswordAsksForAProofAndThenIsANewSignIn() = runTest {
        login(); drain()
        suspend fun set() = accounts().open().setPassword("new-fixture-value")
        passwordServer({ error("step_up_required", 403) }) { json(bootstrapBody(user, b)) }
        assertEquals("step_up_required", (runCatching { set() }.exceptionOrNull() as ApiFailure).code)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        drain()
        passwordServer({ changed() }) { json(bootstrapBody(userAfter, c)) }
        assertEquals(io.github.thiesi.chitchat.core.account.PasswordChange.Changed, set())
        assertTrue(sessions.state.value.passwordChanged!!.firstPassword)
        assertEquals("""{"current_password":"","new_password":"new-fixture-value"}""",
            drain().single { it.url.encodedPath == "/api/v1/password.php" }.body?.utf8())
    }

    // Passkeys (mfa.md): two POSTs with the phone's own window in between, neither ever resent.
    private class Phone(override val supported: Boolean = true) : io.github.thiesi.chitchat.core.account.Passkeys {
        val asked = mutableListOf<String>()
        val arrived = CompletableDeferred<Unit>()
        var answer: suspend () -> String = { ANSWER }
        override suspend fun use(options: String): String { asked += options; arrived.complete(Unit); return answer() }
        override suspend fun create(options: String): String { asked += "new $options"; return answer() }
        companion object { const val ANSWER = """{"id":"x","type":"public-key","response":{"signature":"s"}}""" }
    }
    private val phone = Phone()
    private val question = """{"challenge":"abc","rpId":"localhost","timeout":300000}"""
    private fun asking(options: String = question) = json("""{"public_key":$options}""")
    private fun passkeyOffer(person: String = "null", csrf: String = a, value: String = "true") = json(bootstrapBody(person, csrf)
        .replace(""""schema_version":1""", """"schema_version":1,"native_passkey_origins":$value"""), cookie = "SITE=anon; Secure; HttpOnly; Path=/")
    private suspend fun offeringPasskeys(with: Phone = phone, value: String = "true") {
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        vault.saved = null
        sessions = SessionRepository(vault, clock, PushTeardown.NONE, elapsed = { elapsedNow }, passkeys = with) { SessionHttp(it, client).also(apis::add) }
        server.enqueue(passkeyOffer(value = value)); sessions.connect(address()); take()
    }
    private suspend fun passkeyPending(restore: Boolean = false) {
        offeringPasskeys()
        server.enqueue(if (!restore) totpPending() else json("""{"csrf_token":"$b","restored":false,"restoration_pending":true,"mfa_required":true,"methods":["passkey","recovery_code","totp"]}""", 202))
        sessions.signIn("Alice", "fixture-password", restore); take()
        assertEquals(true, sessions.state.value.pendingMfa?.passkeyOffered)
    }
    private fun passkeySignedIn(restored: Boolean = false) = json("""{"csrf_token":"$c","user":$user,"mfa_method":"passkey","restored":$restored}""",
        cookie = "SITE=completed; Secure; HttpOnly; Path=/")

    @Test fun passkeysNeedTheServersOfferAndAPhoneThatCanUseThem() = runTest {
        for ((with, value) in listOf(phone to "false", phone to "\"true\"", phone to "null", Phone(supported = false) to "true")) {
            offeringPasskeys(with, value)
            assertEquals(value, false, sessions.state.value.public?.passkeys)
            server.enqueue(totpPending()); sessions.signIn("Alice", "fixture-password"); take()
            assertEquals(PendingMfa(setOf("recovery_code", "totp")), sessions.state.value.pendingMfa)
            val before = server.requestCount
            sessions.completePasskey()
            assertEquals(before, server.requestCount)
        }
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun aPasskeySignsInWithOneQuestionAndOneAnswer() = runTest {
        passkeyPending()
        server.enqueue(asking()); server.enqueue(passkeySignedIn())
        sessions.completePasskey()
        val options = take(); val finish = take()
        assertEquals("/api/v1/mfa/login-options.php", options.url.encodedPath); assertEquals("{}", options.body!!.utf8())
        assertEquals(b, options.headers["X-CSRF-Token"])
        assertEquals(listOf(question), phone.asked)
        assertEquals("/api/v1/mfa/login-finish.php", finish.url.encodedPath)
        assertEquals("""{"credential":${Phone.ANSWER}}""", finish.body!!.utf8())
        val state = sessions.state.value
        assertEquals(SessionPhase.AUTHENTICATED, state.phase); assertNull(state.pendingMfa); assertNotNull(vault.saved)
    }

    @Test fun restoringWithAPasskeyNeedsRestored() = runTest {
        for (restored in listOf(false, true)) {
            passkeyPending(restore = true)
            server.enqueue(asking()); server.enqueue(passkeySignedIn(restored))
            sessions.completePasskey(); take(); take()
            assertEquals(if (restored) SessionPhase.AUTHENTICATED else SessionPhase.INVALIDATED, sessions.state.value.phase)
        }
        assertTrue(sessions.state.value.accountRestored)
    }

    /** Nothing has happened before the answer is sent, and a refusal is definite: every other way in stays open. */
    @Test fun aPasskeyThatComesToNothingLeavesTheSignInPending() = runTest {
        class Case(val code: String, val replies: List<MockResponse>, val offered: Boolean, val answer: suspend () -> String = { Phone.ANSWER })
        fun refused(code: String): suspend () -> String = { throw io.github.thiesi.chitchat.core.account.passkeyRefusal(code) }
        for (case in listOf(
            Case("passkey_cancelled", listOf(asking()), true, refused("passkey_cancelled")),
            Case("passkey_none_here", listOf(asking()), true, refused("passkey_none_here")),
            Case("invalid_passkey_assertion", listOf(asking(), error("invalid_passkey_assertion", 403)), true),
            Case("passkey_failed", listOf(asking()), true) { "not json" },
            // These can't change by trying again, so the passkey isn't offered any more.
            Case("passkey_not_configured", listOf(error("passkey_not_configured", 409)), false),
            Case("webauthn_not_configured", listOf(error("webauthn_not_configured", 503)), false),
            Case("passkey_other_server", listOf(asking(question.replace("localhost", "bank.example"))), false),
            Case("webauthn_origin_mismatch", listOf(asking(), error("webauthn_origin_mismatch", 403)), false))) {
            passkeyPending(); phone.answer = case.answer
            case.replies.forEach(server::enqueue)
            val before = server.requestCount
            sessions.completePasskey()
            repeat(case.replies.size) { take() }
            assertEquals(case.code, before + case.replies.size, server.requestCount)
            val state = sessions.state.value
            assertEquals(case.code, state.error?.code); assertEquals(case.code, SessionPhase.PENDING_MFA, state.phase)
            assertTrue(case.code, !state.busy && !state.refreshRequired && state.retryAtMillis == 0L)
            assertEquals(case.code, case.offered, state.pendingMfa?.passkeyOffered)
        }
        assertFalse("Another server's passkey is never asked for", phone.asked.any { "bank.example" in it })
        server.enqueue(json("""{"csrf_token":"$c","user":$user,"recovery_codes_remaining":6}""", cookie = "SITE=completed; Secure; HttpOnly; Path=/"))
        sessions.completeRecovery("UNUSED-FIXTURE-CODE"); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
    }

    @Test fun onlyALostAnswerNeedsAFreshStartNotALostQuestion() = runTest {
        passkeyPending()
        server.enqueue(lostResponse())
        sessions.completePasskey(); take()
        assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertFalse("Nothing was sent that could have signed in", sessions.state.value.refreshRequired)
        assertFalse(sessions.state.value.busy); assertTrue(phone.asked.isEmpty())
        server.enqueue(asking()); server.enqueue(lostResponse())
        sessions.completePasskey(); take(); take()
        assertTrue("It may have signed in", sessions.state.value.refreshRequired)
        val before = server.requestCount
        sessions.completePasskey()
        assertEquals("Never sent again", before, server.requestCount)
    }

    @Test fun leavingWhileThePhoneAsksFreesTheSignIn() = runTest {
        passkeyPending()
        phone.answer = { kotlinx.coroutines.awaitCancellation() }
        server.enqueue(asking())
        val waiting = async { sessions.completePasskey() }
        phone.arrived.await()
        assertTrue(sessions.state.value.busy)
        waiting.cancel(); waiting.join()
        assertFalse(sessions.state.value.busy); assertEquals(SessionPhase.PENDING_MFA, sessions.state.value.phase)
        assertTrue("It can be used again", sessions.state.value.pendingMfa!!.passkeyOffered)
    }

    private suspend fun passkeyReset() {
        phone.answer = { Phone.ANSWER }
        offeringPasskeys(); resetReady()
        server.enqueue(json("""{"status":"pending_mfa","mfa_required":true,"csrf_token":"$b","methods":["passkey","recovery_code"]}""", 202))
        sessions.resetPassword("Alice", fixtureKey, "new fixture password"); take()
        assertEquals(true, sessions.state.value.reset.pending?.passkeyOffered)
    }

    @Test fun aPendingResetTakesAPasskeyLikeItsOtherCodes() = runTest {
        passkeyReset()
        phone.answer = { throw io.github.thiesi.chitchat.core.account.passkeyRefusal("passkey_cancelled") }
        server.enqueue(asking()); sessions.completeResetPasskey()
        assertEquals("/api/v1/password-reset/mfa-options.php", take().url.encodedPath)
        assertNull("Nothing uncertain", sessions.state.value.reset.outcome); assertNotNull(sessions.state.value.reset.pending)
        server.enqueue(error("passkey_not_configured", 409)); sessions.completeResetPasskey(); take()
        assertEquals(false, sessions.state.value.reset.pending?.passkeyOffered)
        passkeyReset()
        server.enqueue(error("reset_not_pending", 409)); sessions.completeResetPasskey(); take()
        assertEquals(ResetOutcome.EXPIRED, sessions.state.value.reset.outcome); assertNull(sessions.state.value.reset.pending)
        passkeyReset()
        server.enqueue(asking()); server.enqueue(error("server_error", 500)); sessions.completeResetPasskey(); take(); take()
        assertEquals(ResetOutcome.UNCERTAIN, sessions.state.value.reset.outcome)
    }

    @Test fun aPasskeyCompletesThePendingReset() = runTest {
        passkeyReset()
        server.enqueue(asking())
        server.enqueue(json("""{"status":"complete","user":$keyedUser,"csrf_token":"$c","recovery_key":"$fixtureKey"}""", cookie = "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.completeResetPasskey(); take()
        val finish = take()
        assertEquals("/api/v1/password-reset/mfa-finish.php", finish.url.encodedPath)
        assertEquals("""{"credential":${Phone.ANSWER}}""", finish.body!!.utf8())
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(KeyOrigin, sessions.state.value.recoveryKeyOrigin)
    }

    private suspend fun passkeyMember() {
        offeringPasskeys()
        server.enqueue(signedIn()); sessions.signIn("Alice", "fixture-password"); take()
        server.enqueue(passkeyOffer(user, b)); sessions.refresh(); take()
        assertEquals(true, sessions.state.value.public?.passkeys)
    }
    private fun stepUp(method: String) = json("""{"security":{"privileged_step_up":{"active":true,"method":"$method","verified_at":"2026-12-11T00:00:00+00:00","expires_at":"2026-12-11T00:10:00+00:00","max_age_seconds":600}}}""")

    @Test fun aPasskeyConfirmsWhoYouAre() = runTest {
        passkeyMember()
        for ((usable, expected) in listOf("[\"passkey\"]" to true, "[\"totp\"]" to false, "\"passkey\"" to false)) {
            server.enqueue(json("""{"mfa":{"enabled":true,"recovery_codes_remaining":3,"usable_methods":$usable}}"""))
            server.enqueue(json("""{"has_password":true,"providers":[],"identities":[]}"""))
            assertEquals(usable, expected, accounts().open().verificationMethods().passkeyUsable); take(); take()
        }
        server.enqueue(asking()); server.enqueue(stepUp("passkey"))
        accounts().open().confirmWithPasskey()
        assertEquals("/api/v1/mfa/step-up-options.php", take().url.encodedPath)
        val finish = take()
        assertEquals("/api/v1/mfa/step-up-finish.php", finish.url.encodedPath); assertEquals("""{"credential":${Phone.ANSWER}}""", finish.body!!.utf8())
        server.enqueue(error("webauthn_not_configured", 503))
        assertEquals("webauthn_not_configured", (runCatching { accounts().open().confirmWithPasskey() }.exceptionOrNull() as ApiFailure).code); take()
        assertEquals("Says nothing about the rest of the server", 0L, sessions.state.value.retryAtMillis)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        server.enqueue(asking()); server.enqueue(stepUp("password"))
        assertEquals(FailureKind.INCOMPATIBLE, (runCatching { accounts().open().confirmWithPasskey() }.exceptionOrNull() as ApiFailure).kind)
    }

    @Test fun addingAPasskeySendsItsNameAndKeepsTheFirstCodes() = runTest {
        passkeyMember()
        val options = """{"challenge":"abc","rp":{"id":"localhost","name":"Chat"}}"""
        server.enqueue(asking(options))
        server.enqueue(json("""{"mfa":{},"recovery_codes":["0123-4567-89AB-CDEF-0123-4567"]}""", 201))
        val access = accounts().open()
        val credential = access.createPasskey()
        assertEquals("/api/v1/account/mfa/register-options.php", take().url.encodedPath)
        assertEquals(listOf("new $options"), phone.asked)
        assertEquals(1, access.addPasskey("My phone", credential).values.size)
        val finish = take()
        assertEquals("/api/v1/account/mfa/register-finish.php", finish.url.encodedPath)
        assertEquals("""{"label":"My phone","credential":${Phone.ANSWER}}""", finish.body!!.utf8())
        // An account that has codes keeps them: the server then answers with an empty list, never without one.
        server.enqueue(json("""{"mfa":{},"recovery_codes":[]}""", 201))
        assertEquals(0, access.addPasskey("Tablet", credential).values.size)
    }

    private class MemoryVault : SessionVault {
        var saved: SavedSession? = null
        var failWrites = false
        var failReads = false
        var failClears = false
        var clearStarted: CompletableDeferred<Unit>? = null
        var clearGate: CompletableDeferred<Unit>? = null
        override suspend fun read(): SavedSession? { if (failReads) throw IOException("fixture"); return saved }
        var saves = 0
        override suspend fun save(session: SavedSession) { saves++; if (failWrites) throw IOException("fixture"); saved = session }
        override suspend fun clear() {
            clearStarted?.complete(Unit)
            clearGate?.await()
            if (failClears) throw IOException("fixture")
            saved = null
        }
    }
    private class TestClock(var now: Long = 1_790_000_000_000) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(now)
    }
}
