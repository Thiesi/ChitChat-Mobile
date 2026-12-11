package io.github.thiesi.chitchat.core.admin

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SavedSession
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.SessionVault
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Looking after a server over fixture TLS (ChitChat v3.10.0 docs/api/admin.md). */
class AdministrationProtocolTest {
    private lateinit var server: MockWebServer
    private lateinit var sessions: SessionRepository
    private lateinit var repository: SessionAdminRepository
    private val clients = mutableListOf<SessionHttp>()
    private val csrf = "b".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        sessions = SessionRepository(Vault()) { SessionHttp(it, client).also(clients::add) }
        repository = SessionAdminRepository(sessions)
    }
    @After fun stop() { clients.forEach(SessionHttp::close); server.close() }
    private fun json(body: String, status: Int = 200, vararg headers: Pair<String, String>) = MockResponse.Builder()
        .code(status).addHeader("Content-Type", "application/json").body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build()
    private fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
    private suspend fun login(): SessionState {
        server.enqueue(json("""{"csrf_token":"${"a".repeat(64)}","user":null,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}}""",
            200, "Set-Cookie" to "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address); take()
        server.enqueue(json("""{"csrf_token":"$csrf","user":{"id":7,"username":"Viewer","roles":["super_admin"],"session_version":1,"guest":false},"mfa_required":false}""",
            200, "Set-Cookie" to "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Viewer", "fixture-password"); take()
        return sessions.state.value
    }
    private suspend fun failure(action: suspend () -> Unit): ApiFailure {
        try { action(); error("Expected typed failure") } catch (failure: ApiFailure) { return failure }
    }

    private fun person(id: Long, name: String = "Person$id", ban: String = "null", mute: String = "null", closing: String = "null", last: String = "null") =
        """{"id":$id,"username":"$name","roles":["member"],"created_at":"2026-01-02 10:00:00+00","last_login_at":$last,"active_ban":$ban,"active_mute":$mute,"closing":$closing}"""
    private fun page(vararg people: String, next: String = "null") =
        """{"users":[${people.joinToString(",")}],"counts":{"all":12,"staff":3,"banned":1,"muted":2,"closing":0},"next_cursor":$next}"""

    @Test fun peopleAreAskedForInTheServersOwnWords() = runTest {
        val session = login()
        server.enqueue(json(page(
            person(8, ban = """{"reason":"Private reason","expires_at":null,"starts_at":"2026-03-01 09:00:00+00","created_by":{"id":7,"username":"Viewer"}}"""),
            person(9, mute = """{"scope":"room","room":{"id":4,"name":"Lounge"},"expires_at":"2026-12-24 18:00:00+00","room_mute_count":3}""", last = "\"2026-12-10 08:00:00.25+00\""),
            person(10, mute = """{"scope":"everywhere","room":null,"expires_at":null,"room_mute_count":0}""", closing = """{"purge_at":"2027-01-01 00:00:00+00"}"""), next = "\"abc_-1\"")))
        val first = repository.people(session, PeopleQuery())
        assertEquals("/api/v1/admin/users.php?limit=50&sort=id", take().target)
        val (banned, muted, closing) = first.people
        assertEquals("Private reason", banned.ban!!.reason); assertNull(banned.ban!!.until); assertEquals("Viewer", banned.ban!!.by); assertNull(banned.lastSignIn)
        assertEquals("Lounge", muted.mute!!.room); assertEquals(3, muted.mute!!.rooms); assertEquals(Instant.parse("2026-12-10T08:00:00.250Z"), muted.lastSignIn)
        assertNull(closing.mute!!.room); assertEquals(Instant.parse("2027-01-01T00:00:00Z"), closing.closes)
        assertEquals(12, first.counts[PeopleFilter.EVERYONE]); assertEquals(0, first.counts[PeopleFilter.CLOSING])
        server.enqueue(json(page(person(11))))
        val query = PeopleQuery("Pe_r.s-1", PeopleFilter.MUTED, PeopleSort.RECENT)
        assertNull(repository.people(session, query, first.next).next)
        assertEquals("/api/v1/admin/users.php?limit=50&sort=last_sign_in&search=Pe_r.s-1&filter=muted&cursor=abc_-1", take().target)
        assertFalse("No search word in any string", query.toString().contains("Pe_r"))
        // Something no username can start with isn't sent at all.
        val sent = server.requestCount
        for (text in listOf("a b", "a&limit=1", "ä", "x".repeat(33))) assertEquals(400, failure { repository.people(session, PeopleQuery(text)) }.status)
        assertEquals(sent, server.requestCount)
    }

    @Test fun aListThatCantBeTrustedIsRefused() = runTest {
        val session = login()
        for (body in listOf(page(person(8), person(8)), page(next = "\"abc\""), page(person(8), next = "\"a&b\""),
            page(person(8, mute = """{"scope":"room","room":null,"expires_at":null,"room_mute_count":1}""")),
            page(person(8)).replace("\"active_ban\":null,", ""), page(person(8)).replace("\"muted\":2,", ""))) {
            server.enqueue(json(body))
            assertEquals(body, FailureKind.INCOMPATIBLE, failure { repository.people(session, PeopleQuery()) }.kind); take()
        }
    }

    @Test fun aWaitForTheListHoldsUpNothingElse() = runTest {
        val session = login()
        server.enqueue(json("""{"error":{"code":"rate_limited","message":"x","retry_after_seconds":30}}""", 429, "Retry-After" to "30"))
        val refused = failure { repository.people(session, PeopleQuery()) }; take()
        assertTrue(refused.isRateBudgetRefusal()); assertTrue(RateBudget.ADMIN_USER_SEARCH in sessions.state.value.rateWaits)
        val sent = server.requestCount
        assertTrue(failure { repository.people(session, PeopleQuery()) }.isRateBudgetRefusal()); assertEquals(sent, server.requestCount)
        server.enqueue(json(status())); repository.status(sessions.state.value); take()
    }

    private fun status(push: String = """"push":{"status":"ok"},""", backups: String = """"backups":{"status":"overdue","latest_success":{"finished_at":"2026-12-01T03:00:00+00:00"}},""",
        run: String = """{"finished_at":"2026-12-11 03:00:00+00"}""", free: String = "5000") =
        """{"status":{"application":{"name":"x","version":"3.10.0","environment":"production"},"database":{"name":"x","size_bytes":1000,"query_latency_ms":0.412},
            "attachments":{"tracked_files":4,"tracked_bytes":2048,"disk_total_bytes":$free,"disk_free_bytes":$free},
            "realtime":{"active_sse_connections":3,"active_sse_users":2,"active_presence_users":1},"security":{"failed_logins_24h":6},
            "maintenance":{"latest_successful_destructive_run":$run,"overdue":false},$push$backups"generated_at":"2026-12-11T10:00:00+00:00"}}"""

    @Test fun theServersStatusIsReadOnlyAndWhatItDoesntSayStaysUnknown() = runTest {
        val session = login()
        server.enqueue(json(status()))
        val known = repository.status(session)
        take().let { assertEquals("/api/v1/admin/system-status.php", it.target); assertEquals("GET", it.method) }
        assertEquals("3.10.0", known.version); assertEquals(2048L, known.fileBytes); assertEquals(5000L, known.diskFree); assertEquals(2L, known.connectedPeople)
        assertEquals(6L, known.failedSignIns); assertEquals(PushHealth.OK, known.push); assertEquals(BackupHealth.OVERDUE, known.backups)
        assertEquals(Instant.parse("2026-12-11T03:00:00Z"), known.lastCleanup); assertEquals(Instant.parse("2026-12-01T03:00:00Z"), known.lastBackup)
        server.enqueue(json(status(push = """"push":{"status":"from_the_future"},""", backups = "", run = "null", free = "null")))
        val less = repository.status(session); take()
        assertNull(less.push); assertNull(less.backups); assertNull(less.lastCleanup); assertNull(less.diskFree); assertNull(less.diskTotal)
        server.enqueue(json(status().replace("\"overdue\":false", "\"overdue\":\"false\"")))
        assertEquals(FailureKind.INCOMPATIBLE, failure { repository.status(session) }.kind)
    }

    @Test fun theLockdownIsOnePostThatSaysExactlyWhatWasAskedFor() = runTest {
        val session = login()
        server.enqueue(json("""{"lockdown":{"enabled":false,"message":"Default","custom_message":null,"since":null}}"""))
        val off = repository.lockdown(session)
        assertEquals("/api/v1/admin/settings/lockdown/get.php", take().target)
        assertFalse(off.on); assertNull(off.custom); assertNull(off.signedOut)
        server.enqueue(json("""{"lockdown":{"enabled":true,"message":"Back at ten","custom_message":"Back at ten","since":"2026-12-11 10:00:00+00","signed_out":4}}"""))
        val on = repository.setLockdown(session, true, "Back at ten", signOutOthers = true)
        take().let {
            assertEquals("/api/v1/admin/settings/lockdown/update.php", it.target); assertEquals("POST", it.method); assertEquals(csrf, it.headers["X-CSRF-Token"])
            assertEquals("""{"enabled":true,"message":"Back at ten","sign_out_others":true}""", it.body!!.utf8())
        }
        assertTrue(on.on); assertEquals(4, on.signedOut); assertEquals("Back at ten", on.custom)
        server.enqueue(json("""{"error":{"code":"step_up_required","message":"x"}}""", 403))
        assertEquals("step_up_required", failure { repository.setLockdown(session, false, null, false) }.code)
        assertEquals("""{"enabled":false,"message":null,"sign_out_others":false}""", take().body!!.utf8())
        // An answer about the opposite of what was asked for isn't an answer.
        server.enqueue(json("""{"lockdown":{"enabled":true,"message":"x","custom_message":null,"since":null,"signed_out":0}}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { repository.setLockdown(session, false, null, false) }.kind)
    }

    @Test fun whoIsOfferedWhat() {
        fun user(role: String, guest: Boolean = false) = SessionUser(7, "Viewer", listOf(role), 1, guest)
        assertTrue(mayAdminister(user("super_admin")) && mayLockDown(user("super_admin")))
        assertTrue(mayAdminister(user("admin"))); assertFalse(mayLockDown(user("admin")))
        for (other in listOf(user("chat_admin"), user("global_moderator"), user("member"), user("admin", guest = true), null)) { assertFalse(mayAdminister(other)); assertFalse(mayLockDown(other)) }
    }

    private class Vault : SessionVault {
        var saved: SavedSession? = null
        override suspend fun read() = saved
        override suspend fun save(session: SavedSession) { saved = session }
        override suspend fun clear() { saved = null }
    }
}
