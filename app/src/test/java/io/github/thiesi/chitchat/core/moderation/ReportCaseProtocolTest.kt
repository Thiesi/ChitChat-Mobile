package io.github.thiesi.chitchat.core.moderation

import io.github.thiesi.chitchat.core.network.*
import io.github.thiesi.chitchat.core.reports.ReportCategory
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.*
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The report queue over fixture TLS (ChitChat v3.10.0 docs/api/moderation-reports.md). */
class ReportCaseProtocolTest {
    private lateinit var server: MockWebServer
    private lateinit var sessions: SessionRepository
    private lateinit var repository: SessionReportCaseRepository
    private val clients = mutableListOf<SessionHttp>()
    private val csrf = "b".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        sessions = SessionRepository(Vault()) { SessionHttp(it, client).also(clients::add) }
        repository = SessionReportCaseRepository(sessions)
    }
    @After fun stop() { clients.forEach(SessionHttp::close); server.close() }
    private fun json(body: String, status: Int = 200, vararg headers: Pair<String, String>) = MockResponse.Builder()
        .code(status).addHeader("Content-Type", "application/json").body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build()
    private fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
    private suspend fun login(): SessionState {
        server.enqueue(json("""{"csrf_token":"${"a".repeat(64)}","user":null,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}}""",
            200, "Set-Cookie" to "SITE=anon; Secure; HttpOnly; Path=/"))
        sessions.connect((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address); take()
        server.enqueue(json("""{"csrf_token":"$csrf","user":{"id":7,"username":"Viewer","roles":["global_moderator"],"session_version":1,"guest":false},"mfa_required":false}""",
            200, "Set-Cookie" to "SITE=auth; Secure; HttpOnly; Path=/"))
        sessions.signIn("Viewer", "fixture-password"); take()
        return sessions.state.value
    }
    private suspend fun failure(action: suspend () -> Unit): ApiFailure {
        try { action(); error("Expected typed failure") } catch (failure: ApiFailure) { return failure }
    }

    private fun summary(id: Long = 9, kind: String = "\"message\"", message: String = "\"room\"", room: String = """{"id":4,"name":"Lounge"}""",
        status: String = "open", assigned: String = "null", code: String = "null", closed: String = "null") =
        """"id":$id,"subject_kind":$kind,"message_kind":$message,"message_id":148,"room":$room,"subject":{"id":8,"username":"Private name"},
            "status":"$status","assigned_to":$assigned,"resolution_code":$code,"report_count":2,"first_reported_at":"2026-07-18 12:00:00+00",
            "last_reported_at":"2026-07-18 12:03:00.5+00","resolved_at":$closed"""
    private fun report(id: Long, body: String = "\"Private words\"", edited: String = "null", attachment: String = "null", category: String = "spam") =
        """{"id":$id,"reporter":{"id":${id + 20},"username":"Reporter $id"},"category":"$category","details":${if (id == 1L) "\" \"" else "\"Private details\""},
            "evidence_body":$body,"evidence":{"message_type":"text","created_at":"2026-07-18 11:00:00+00","edited_at":$edited,"room_id":4,"room_name":"Lounge","attachment":$attachment},
            "created_at":"2026-07-18 12:00:00+00"}"""
    private fun messageCase(status: String = "open", reports: String = report(1), assigned: String = "null", code: String = "null") =
        """{"case":{${summary(status = status, assigned = assigned, code = code)},"resolution_note":null,"resolved_by":null,"reports":[$reports]}}"""
    private val personCase = """{"case":{${summary(kind = "\"user\"", message = "null", room = """{"id":4,"name":"Old room","available":false}""",
        status = "resolved", code = "\"profile_picture_removed\"", closed = "\"2026-07-19 08:00:00+00\"")},
        "snapshot":{"username":"Name then","avatar_url":"/api/v1/moderation/case-avatar.php?case_id=9"},"avatar_changed_since_report":true,
        "resolution_note":"Private note","resolved_by":{"id":7,"username":"Viewer"},
        "reports":[{"id":1,"reporter":{"id":21,"username":"Reporter"},"category":"offensive_profile_picture","details":null,"created_at":"2026-07-18 12:00:00+00"}]}}"""

    @Test fun eachFilterIsOneRequestAndPagesContinue() = runTest {
        val session = login()
        server.enqueue(json("""{"cases":[{${summary(9)}},{${summary(7, message = "\"direct\"", room = "null")}}],"has_more":true,"next_before_id":7}"""))
        val page = repository.cases(session, CaseFilter())
        assertEquals("/api/v1/moderation/cases.php?status=open&limit=50", take().target)
        assertEquals(listOf(CaseSubject.ROOM_MESSAGE, CaseSubject.DIRECT_MESSAGE), page.cases.map { it.about })
        assertEquals(7L, page.nextBefore); assertNull(page.counts)
        assertTrue(page.cases.first().room!!.available); assertEquals(Instant.parse("2026-07-18T12:03:00.500Z"), page.cases.first().lastAt)
        server.enqueue(json("""{"cases":[{${summary(3, kind = "\"user\"", message = "null", room = "null", status = "in_review", assigned = """{"id":7,"username":"Viewer"}""")}}],
            "has_more":false,"next_before_id":null,"counts":{"open":0,"in_review":1,"resolved":0,"dismissed":4}}"""))
        val person = repository.cases(session, CaseFilter(status = null, people = true, personId = 8), before = 7)
        assertEquals("/api/v1/moderation/cases.php?status=all&limit=50&before_id=7&subject_kind=user&subject_user_id=8", take().target)
        assertEquals(4, person.counts!![CaseStatus.DISMISSED]); assertEquals("Viewer", person.cases.single().assignedTo!!.username)
    }

    @Test fun anAnswerThatCantBeTrustedIsRefused() = runTest {
        val session = login()
        for (body in listOf(
            """{"cases":[{${summary(7)}},{${summary(9)}}],"has_more":false,"next_before_id":null}""", // Not newest first.
            """{"cases":[{${summary(9)}}],"has_more":true,"next_before_id":null}""",
            """{"cases":[{${summary(9, status = "lost")}}],"has_more":false,"next_before_id":null}""")) {
            server.enqueue(json(body))
            assertEquals(FailureKind.INCOMPATIBLE, failure { repository.cases(session, CaseFilter()) }.kind); take()
        }
        // Everyone's reports never pass as one person's.
        server.enqueue(json("""{"cases":[{${summary(9)}}],"has_more":false,"next_before_id":null}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { repository.cases(session, CaseFilter(personId = 8)) }.kind); take()
    }

    @Test fun aMessageIsShownAsItWasReportedEachTime() = runTest {
        val session = login()
        server.enqueue(json(messageCase(reports = listOf(report(1), report(2), report(3, body = "\"Other words\"", edited = "\"2026-07-18 11:30:00+00\""),
            report(4, body = "null", attachment = """{"name":"holiday.jpg","mime_type":"image/jpeg","size_bytes":2048}""", category = "from_the_future")).joinToString(","))))
        val detail = repository.case(session, 9)
        assertEquals("/api/v1/moderation/case.php?case_id=9", take().target)
        assertEquals(listOf("Private words", "Other words", null), detail.messages.map { it.text })
        assertEquals(listOf(false, true, false), detail.messages.map { it.edited }); assertEquals(2048L, detail.messages.last().file!!.bytes)
        assertNull("Blank details say nothing", detail.reports.first().details); assertEquals("Private details", detail.reports[1].details)
        assertEquals(ReportCategory.SPAM, detail.reports.first().category); assertNull(detail.reports.last().category)
        assertNull(detail.nameThen); assertFalse(detail.hasPicture)
        for (text in listOf(detail.messages.toString(), detail.reports.toString())) { assertFalse(text.contains("Private")); assertFalse(text.contains("holiday")) }
        server.enqueue(json(messageCase()))
        assertEquals("Another report's answer", FailureKind.INCOMPATIBLE, failure { repository.case(session, 10) }.kind)
    }

    @Test fun aPersonsReportKeepsWhoTheyWere() = runTest {
        val session = login()
        server.enqueue(json(personCase))
        val detail = repository.case(session, 9); take()
        assertEquals(CaseSubject.PERSON, detail.case.about); assertFalse(detail.case.room!!.available)
        assertEquals("Name then", detail.nameThen); assertTrue(detail.hasPicture); assertTrue(detail.pictureChanged)
        assertEquals(CaseOutcome.PICTURE_REMOVED, detail.case.outcome); assertEquals("Private note", detail.note); assertEquals(7L, detail.closedBy!!.id)
        assertTrue(detail.messages.isEmpty()); assertNotNull(detail.case.closedAt)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "image/webp").body(Buffer().write(byteArrayOf(1, 2, 3))).build())
        assertArrayEquals(byteArrayOf(1, 2, 3), repository.picture(session, 9))
        assertEquals("/api/v1/moderation/case-avatar.php?case_id=9", take().target)
        server.enqueue(json("""{"error":{"code":"moderation_avatar_not_found","message":"Private"}}""", 404))
        assertNull(repository.picture(session, 9))
    }

    @Test fun claimingAndClosingAreOneRequestEach() = runTest {
        val session = login(); val before = server.requestCount
        server.enqueue(json(messageCase("in_review", assigned = """{"id":7,"username":"Viewer"}""")))
        assertEquals(CaseStatus.IN_REVIEW, repository.claim(session, 9, true).case.status)
        take().let { assertEquals("/api/v1/moderation/claim.php", it.target); assertEquals(csrf, it.headers["X-CSRF-Token"])
            assertEquals(Json.parseToJsonElement("""{"case_id":9,"claim":true}"""), Json.parseToJsonElement(it.body!!.utf8())) }
        for ((outcome, note, sent) in listOf(Triple(CaseOutcome.NO_VIOLATION, "  ", """"status":"dismissed","resolution_code":"no_violation","resolution_note":null"""),
            Triple(CaseOutcome.OTHER, "Talked to them", """"status":"resolved","resolution_code":"other","resolution_note":"Talked to them""""))) {
            server.enqueue(json(messageCase(outcome.status.wire, code = "\"${outcome.wire}\"")))
            assertEquals(outcome, repository.close(session, 9, outcome, note).case.outcome)
            take().let { assertEquals("/api/v1/moderation/resolve.php", it.target)
                assertEquals(Json.parseToJsonElement("""{"case_id":9,$sent}"""), Json.parseToJsonElement(it.body!!.utf8())) }
        }
        failure { repository.close(session, 9, CaseOutcome.OTHER, " ") }; failure { repository.close(session, 9, CaseOutcome.USER_WARNED, "a".repeat(1_001)) }
        assertEquals(before + 3, server.requestCount)
    }

    @Test fun theReportedMessageCanBeRemovedOnlyWhileTheRoomStillHasIt() = runTest {
        val session = login(); server.enqueue(json(messageCase())); val case = repository.case(session, 9).case; take()
        fun mutation(deleted: Boolean, moderate: String) = """{"messages":[{"id":148,"body":${if (deleted) "null" else "\"Private words\""},"type":"text","edited_at":null,
            "deleted":$deleted,"deletion_kind":${if (deleted) "\"author\"" else "null"},"can_edit":false,"can_delete":false$moderate,"mentions":[],"reactions":[]}]}"""
        for ((body, state) in listOf(mutation(false, ""","can_moderate":true""") to ReportedMessageState.REMOVABLE, mutation(false, "") to ReportedMessageState.THERE,
            mutation(true, ""","can_moderate":false""") to ReportedMessageState.GONE, """{"messages":[]}""" to ReportedMessageState.GONE)) {
            server.enqueue(json(body)); assertEquals(state, repository.message(session, case))
            assertEquals("/api/v1/rooms/message-mutations.php?room_id=4&message_ids=148", take().target)
        }
        server.enqueue(json("""{"status":"deleted"}""")); repository.removeMessage(session, case)
        take().let { assertEquals("/api/v1/rooms/delete-message.php", it.target)
            assertEquals(Json.parseToJsonElement("""{"message_id":148,"reason":"Report case #9"}"""), Json.parseToJsonElement(it.body!!.utf8())) }
    }

    @Test fun readingAndDecidingWaitApart() = runTest {
        val session = login()
        server.enqueue(json("""{"error":{"code":"rate_limited","message":"Private"}}""", 429, "Retry-After" to "30"))
        assertTrue(failure { repository.cases(session, CaseFilter()) }.isRateBudgetRefusal()); take()
        val before = server.requestCount
        assertEquals(429, failure { repository.case(session, 9) }.status); assertEquals(before, server.requestCount)
        server.enqueue(json(messageCase())); repository.claim(session, 9, false); take()
        assertEquals(0L, sessions.state.value.retryAtMillis)
    }

    @Test fun onlyPeopleWhoMayHaveReportsAsk() {
        fun user(vararg roles: String, guest: Boolean = false) = SessionUser(7, "Viewer", roles.toList(), 1, guest)
        fun room(role: String?) = RoomInfo(4, "lounge", "Lounge", "", "public", 0, 0, 7, role, false, "none")
        assertTrue(mayReviewReports(user("global_moderator"), emptyList()))
        assertTrue(mayReviewReports(user("member"), listOf(room("member"), room("moderator"))))
        assertFalse(mayReviewReports(user("member"), listOf(room("member"), room(null))))
        assertFalse(mayReviewReports(user("guest", guest = true), emptyList())); assertFalse(mayReviewReports(null, listOf(room("owner"))))
        assertFalse(CaseOutcome.PICTURE_REMOVED in CaseOutcome.offered(CaseSubject.ROOM_MESSAGE)); assertEquals(CaseOutcome.entries, CaseOutcome.offered(CaseSubject.PERSON))
    }

    private class Vault : SessionVault {
        var saved: SavedSession? = null
        override suspend fun read() = saved
        override suspend fun save(session: SavedSession) { saved = session }
        override suspend fun clear() { saved = null }
    }
}
