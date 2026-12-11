package io.github.thiesi.chitchat.core.moderation

import io.github.thiesi.chitchat.core.network.*
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.SessionProfileRepository
import io.github.thiesi.chitchat.core.profile.changedProfile
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.*
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** What the profile offers and what each decision sends, over fixture TLS (ChitChat v3.10.0 docs/api/admin.md, guest-access.md). */
class ModerationProtocolTest {
    private lateinit var server: MockWebServer
    private lateinit var sessions: SessionRepository
    private lateinit var repository: SessionModerationRepository
    private val clients = mutableListOf<SessionHttp>()
    private val csrf = "b".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        sessions = SessionRepository(Vault()) { SessionHttp(it, client).also(clients::add) }
        repository = SessionModerationRepository(sessions)
    }
    @After fun stop() { clients.forEach(SessionHttp::close); server.close() }
    private fun json(body: String, status: Int = 200, vararg headers: Pair<String, String>) = MockResponse.Builder()
        .code(status).addHeader("Content-Type", "application/json").body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build()
    private fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
    private suspend fun login(vararg headers: Pair<String, String>): SessionState {
        server.enqueue(json("""{"csrf_token":"${"a".repeat(64)}","user":null,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}}""",
            200, "Set-Cookie" to "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address); take()
        server.enqueue(json("""{"csrf_token":"$csrf","user":{"id":7,"username":"Viewer","roles":["global_moderator"],"session_version":1,"guest":false},"mfa_required":false}""",
            200, "Set-Cookie" to "SITE=auth; Secure; HttpOnly; Path=/", *headers))
        sessions.signIn("Viewer", "fixture-password"); take()
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        return sessions.state.value
    }
    private suspend fun failure(action: suspend () -> Unit): ApiFailure {
        try { action(); error("Expected typed failure") } catch (failure: ApiFailure) { return failure }
    }
    /** Sends [action], answers with [reply], and returns the path and the body without its end time, which is checked apart. */
    private suspend fun sent(session: SessionState, action: ModerationAction, reply: String): Pair<String, JsonObject> {
        server.enqueue(json(reply)); repository.act(session, action)
        val request = take()
        assertEquals("POST", request.method); assertEquals(csrf, request.headers["X-CSRF-Token"])
        return request.url.encodedPath.removePrefix("/api/v1/") to Json.parseToJsonElement(request.body!!.utf8()).jsonObject
    }
    private fun body(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun eachDecisionIsItsOwnRequest() = runTest {
        val session = login(); val before = server.requestCount
        val mute = """{"mute":{"id":5,"room_id":43}}"""
        fun action(kind: ModerationKind, restriction: Long? = null, span: ModerationSpan? = null, reason: String = "", announce: Boolean = false) =
            ModerationAction(kind, 8, 43, restriction, span, reason, announce)
        val cases = listOf(
            Triple(action(ModerationKind.MUTE_IN_ROOM, span = ModerationSpan.OPEN, reason = " Spam ", announce = true), mute,
                "moderation/mute.php" to """{"user_id":8,"room_id":43,"expires_at":null,"reason":" Spam ","announce":true}"""),
            Triple(action(ModerationKind.MUTE_EVERYWHERE, span = ModerationSpan.OPEN, announce = true), """{"mute":{"id":5,"room_id":null}}""",
                "moderation/mute.php" to """{"user_id":8,"room_id":null,"expires_at":null,"reason":"","announce":false}"""),
            Triple(action(ModerationKind.UNMUTE_IN_ROOM, restriction = 5), """{"status":"unmuted"}""", "moderation/unmute.php" to """{"mute_id":5}"""),
            Triple(action(ModerationKind.BAN, span = ModerationSpan.OPEN, reason = "Spam", announce = true), """{"status":"banned"}""",
                "admin/ban.php" to """{"target_user_id":8,"expires_at":null,"reason":"Spam","room_id":43,"announce":true}"""),
            Triple(action(ModerationKind.UNBAN), """{"status":"unbanned"}""", "admin/unban.php" to """{"target_user_id":8}"""),
            Triple(action(ModerationKind.SIGN_OUT), """{"status":"kicked"}""", "admin/kick.php" to """{"target_user_id":8}"""),
            Triple(action(ModerationKind.REMOVE_PICTURE), """{"status":"removed"}""", "account/avatar/remove.php" to """{"user_id":8}"""),
            Triple(action(ModerationKind.REQUIRE_NAME, reason = "Rules"), """{"user":{"id":8,"username":"member-k7q2"}}""",
                "moderation/require-username-change.php" to """{"user_id":8,"reason":"Rules"}"""),
            Triple(action(ModerationKind.END_VISIT), """{"status":"ended"}""", "moderation/guest-end.php" to """{"user_id":8}"""),
            Triple(action(ModerationKind.BLOCK_CONNECTION, span = ModerationSpan.DAY, reason = "Spam"), """{"status":"blocked"}""",
                "moderation/guest-block.php" to """{"user_id":8,"duration_seconds":86400,"reason":"Spam"}"""))
        for ((action, reply, expected) in cases) {
            val (path, body) = sent(session, action, reply)
            assertEquals(expected.first, path); assertEquals("${action.kind}", body(expected.second), body)
        }
        assertEquals("One request each", before + cases.size, server.requestCount)
    }

    @Test fun anEndIsCountedOnTheServersClock() = runTest {
        // This server is two days ahead of the phone.
        val there = Instant.now().plus(Duration.ofDays(2))
        val date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(there.atOffset(java.time.ZoneOffset.UTC))
        val session = login("Date" to date)
        val (_, body) = sent(session, ModerationAction(ModerationKind.BAN, 8, null, span = ModerationSpan.DAY), """{"status":"banned"}""")
        val end = Instant.parse(body.getValue("expires_at").jsonPrimitive.content)
        assertTrue("$end", Duration.between(there.plus(Duration.ofDays(1)), end).abs() < Duration.ofMinutes(2))
    }

    @Test fun anUnexpectedAnswerIsNoConfirmationAndNothingIsSentAgain() = runTest {
        val session = login(); val before = server.requestCount
        val action = ModerationAction(ModerationKind.UNBAN, 8)
        server.enqueue(json("""{"status":"banned"}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { repository.act(session, action) }.kind); take()
        server.enqueue(json("""{"error":{"code":"forbidden","message":"Private"}}""", 403))
        val refused = failure { repository.act(session, action) }; take()
        assertEquals(403, refused.status); assertFalse(refused.toString().contains("Private"))
        assertEquals(before + 2, server.requestCount)
        failure { repository.act(session, ModerationAction(ModerationKind.BAN, 8, span = ModerationSpan.DAY, reason = "a".repeat(501))) }
        assertEquals("Too long never leaves the phone", before + 2, server.requestCount)
    }

    @Test fun onlyTheSharedBudgetWaits() = runTest {
        val session = login()
        server.enqueue(json("""{"error":{"code":"rate_limited","message":"Private"}}""", 429, "Retry-After" to "30"))
        assertTrue(failure { repository.act(session, ModerationAction(ModerationKind.END_VISIT, 8)) }.isRateBudgetRefusal()); take()
        val before = server.requestCount
        assertEquals(429, failure { repository.act(session, ModerationAction(ModerationKind.REQUIRE_NAME, 8, reason = "Rules")) }.status)
        assertEquals("Refused here", before, server.requestCount)
        server.enqueue(json("""{"status":"unbanned"}""")); repository.act(session, ModerationAction(ModerationKind.UNBAN, 8)); take()
        assertEquals("The session carries on", 0L, sessions.state.value.retryAtMillis)
    }

    private val facts = """{"room":{"id":43,"name":"Lounge","member_role":"member","can_set_moderator":false,"can_remove":true,"can_mute":true,
        "mute":{"id":5,"reason":"Spam","expires_at":"2026-12-12 09:30:00+00"}},
        "everywhere":{"can_kick":true,"can_ban":false,"can_mute":true,"can_require_username_change":true,"username_change_required":false,"ban":null,"mute":null}}"""

    @Test fun theProfileSaysWhatMayBeDone() = runTest {
        val session = login()
        server.enqueue(json(changedProfile("moderation", Json.parseToJsonElement(facts))))
        val powers = SessionProfileRepository(sessions).load(session, ProfileRequest(8, 43)).moderation!!; take()
        assertEquals("Lounge", powers.room!!.roomName); assertNull(powers.guest)
        assertEquals(Instant.parse("2026-12-12T09:30:00Z"), powers.room!!.mute!!.until)
        assertEquals(listOf(ModerationKind.UNMUTE_IN_ROOM, ModerationKind.REMOVE_FROM_ROOM), powers.roomKinds())
        assertEquals(listOf(ModerationKind.MUTE_EVERYWHERE, ModerationKind.REQUIRE_NAME, ModerationKind.SIGN_OUT), powers.serverKinds())
    }

    /** Anything unusable offers nothing, and the card still opens. */
    @Test fun unusableFactsOfferNothing() = runTest {
        val session = login(); val profiles = SessionProfileRepository(sessions)
        val bad = listOf(null, "null", "[]", "\"yes\"", facts.replace("\"can_mute\":true", "\"can_mute\":\"true\""), facts.replace("\"id\":43", "\"id\":44"),
            facts.replace("\"id\":5", "\"id\":0"), facts.replace("2026-12-12 09:30:00+00", "Private time"))
        for (raw in bad) {
            server.enqueue(json(changedProfile("moderation", raw?.let(Json::parseToJsonElement))))
            val snapshot = profiles.load(session, ProfileRequest(8, 43)); take()
            assertEquals(8L, snapshot.profile.id); assertNull("$raw", snapshot.moderation)
        }
    }

    private class Vault : SessionVault {
        var saved: SavedSession? = null
        override suspend fun read() = saved
        override suspend fun save(session: SavedSession) { saved = session }
        override suspend fun clear() { saved = null }
    }
}
