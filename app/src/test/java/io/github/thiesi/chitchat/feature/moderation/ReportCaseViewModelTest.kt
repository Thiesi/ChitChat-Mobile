package io.github.thiesi.chitchat.feature.moderation

import io.github.thiesi.chitchat.core.moderation.CaseFilter
import io.github.thiesi.chitchat.core.moderation.CaseOutcome
import io.github.thiesi.chitchat.core.moderation.CasePage
import io.github.thiesi.chitchat.core.moderation.CasePerson
import io.github.thiesi.chitchat.core.moderation.CaseReport
import io.github.thiesi.chitchat.core.moderation.CaseRoom
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.PersonModeration
import io.github.thiesi.chitchat.core.moderation.ReportCase
import io.github.thiesi.chitchat.core.moderation.ReportCaseDetail
import io.github.thiesi.chitchat.core.moderation.ReportCaseOperations
import io.github.thiesi.chitchat.core.moderation.ReportedMessageState
import io.github.thiesi.chitchat.core.moderation.ServerPowers
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Reports and their queue: explicit reads, one request per decision, and a lost answer settled by reading. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportCaseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = Server()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.opened(): ReportCaseViewModel {
        val model = ReportCaseViewModel(server, server); advanceUntilIdle()
        model.open(9); advanceUntilIdle()
        assertNotNull(model.state.value.detail)
        return model
    }
    private val ReportCaseViewModel.result get() = state.value.outcome?.result

    @Test fun aReportComesWithItsPictureAndHistoryOnce() = runTest(dispatcher) {
        server.picture = byteArrayOf(1)
        val model = opened()
        assertEquals(PictureThen.SHOWN, model.state.value.picture); assertEquals(3, model.state.value.history!![CaseStatus.RESOLVED])
        assertEquals(listOf("case 9", "picture 9", "cases null 8"), server.calls)
        model.load(); advanceUntilIdle()
        assertEquals("Coming back reads only the report", "case 9", server.calls.last()); assertEquals(4, server.calls.size)
        // Neither of the two holds up the report.
        server.extraFailure = ApiFailure(FailureKind.NETWORK)
        model.open(10); advanceUntilIdle()
        assertEquals(10L, model.state.value.detail!!.case.id); assertEquals(PictureThen.FAILED, model.state.value.picture)
        assertNull(model.state.value.history); assertNull(model.state.value.error)
    }

    @Test fun claimingIsSentOnceAndALostAnswerIsRead() = runTest(dispatcher) {
        val model = opened(); server.calls.clear()
        server.after = { throw ApiFailure(FailureKind.TIMEOUT) }
        model.claim(); model.claim(); advanceUntilIdle()
        assertEquals(StepResult.DONE, model.result); assertEquals(listOf("claim 9 true", "case 9"), server.calls)
        assertEquals(7L, model.state.value.detail!!.case.assignedTo!!.id)
        server.works = false
        model.release(); advanceUntilIdle(); assertEquals(StepResult.NOT_THERE, model.result)
        // Nobody knows: nothing more goes out until Check has read it.
        server.after = { server.readFailure = ApiFailure(FailureKind.NETWORK); throw ApiFailure(FailureKind.NETWORK) }
        model.release(); advanceUntilIdle(); assertEquals(StepResult.UNSURE, model.result)
        val sent = server.sent
        model.release(); model.startClosing(); advanceUntilIdle(); assertEquals(sent, server.sent); assertNull(model.state.value.form)
        server.readFailure = null; model.load(); advanceUntilIdle()
        assertEquals(StepResult.NOT_THERE, model.result); assertTrue(model.state.value.canStep); assertEquals(sent, server.sent)
    }

    @Test fun someoneElseWasFaster() = runTest(dispatcher) {
        val model = opened()
        server.works = false; server.after = { server.holder = CasePerson(5, "Mara"); server.status = CaseStatus.IN_REVIEW
            throw ApiFailure(FailureKind.HTTP, 409, "moderation_case_assigned") }
        model.claim(); advanceUntilIdle()
        assertEquals(StepResult.REFUSED, model.result); assertEquals("Mara", model.state.value.detail!!.case.assignedTo!!.username)
        // The same outcome by another moderator isn't this one's.
        assertFalse(server.detail(9).has(CaseStep.Claim, 7))
    }

    @Test fun closingNeedsAnOutcomeAndTheOtherOneANote() = runTest(dispatcher) {
        val model = opened()
        model.startClosing(); assertFalse(model.state.value.form!!.complete)
        model.close(); advanceUntilIdle(); assertEquals(0, server.sent)
        model.edit { it.copy(outcome = CaseOutcome.OTHER) }; assertFalse(model.state.value.form!!.complete)
        model.edit { it.copy(note = "a".repeat(1_001)) }; assertFalse(model.state.value.form!!.complete)
        model.edit { it.copy(note = "Private note") }; assertTrue(model.state.value.form!!.complete)
        server.after = { throw ApiFailure(FailureKind.HTTP, 400, "validation_error") }; server.works = false
        model.close(); advanceUntilIdle()
        assertEquals("What was typed stays", "Private note", model.state.value.form!!.note); assertEquals(StepResult.REFUSED, model.result)
        server.after = null; server.works = true
        model.close(); advanceUntilIdle()
        assertEquals(CaseStatus.RESOLVED, model.state.value.detail!!.case.status); assertNull(model.state.value.form)
        assertFalse(model.state.value.toString().contains("Private")); assertFalse(CloseForm(note = "Private").toString().contains("Private"))
        model.startClosing(); assertNull("It's closed", model.state.value.form)
    }

    @Test fun takingActionAsksWhatMayBeDoneInThatRoom() = runTest(dispatcher) {
        val model = opened()
        model.look(); model.look(); advanceUntilIdle()
        assertEquals(8L to 4L, server.asked.single().let { it.userId to it.roomId })
        val person = model.state.value.person!!
        model.looked(person); assertNull(model.state.value.person)
        server.powers = false; model.look(); advanceUntilIdle()
        assertTrue(model.state.value.powerless); assertNull(model.state.value.person)
        server.room = CaseRoom(4, "Lounge", false); model.load(); advanceUntilIdle(); model.look(); advanceUntilIdle()
        assertEquals(8L, server.asked.last().userId); assertNull("A deleted room is only a name", server.asked.last().roomId)
    }

    @Test fun theReportedMessageIsRemovedOnceAfterOneQuestion() = runTest(dispatcher) {
        server.about = CaseSubject.ROOM_MESSAGE; server.message = ReportedMessageState.THERE
        val model = opened(); model.askToRemove(); assertFalse("Not this account's to remove", model.state.value.removing)
        server.message = ReportedMessageState.REMOVABLE; model.load(); advanceUntilIdle(); server.calls.clear()
        model.removeMessage(); advanceUntilIdle(); assertEquals(0, server.sent)
        model.askToRemove(); model.keepMessage(); model.removeMessage(); advanceUntilIdle(); assertEquals(0, server.sent)
        // The answer gets lost, and the room says it's gone.
        server.after = { throw ApiFailure(FailureKind.TIMEOUT) }
        model.askToRemove(); model.removeMessage(); model.removeMessage(); advanceUntilIdle()
        assertEquals(StepResult.DONE, model.result); assertEquals(ReportedMessageState.GONE, model.state.value.message)
        assertEquals(listOf("remove 9", "case 9", "message 9"), server.calls)
        assertEquals("The report itself stays open", CaseStatus.OPEN, model.state.value.detail!!.case.status)
        model.askToRemove(); assertFalse(model.state.value.removing)
    }

    @Test fun losingAccessTakesTheEvidenceAway() = runTest(dispatcher) {
        val model = opened()
        server.readFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden"); model.load(); advanceUntilIdle()
        assertTrue(model.state.value.gone); assertNull(model.state.value.detail); assertNull(model.state.value.pictureBytes)
    }

    @Test fun leavingForgetsTheReportButASentDecisionFinishes() = runTest(dispatcher) {
        val model = opened(); server.hold = CompletableDeferred()
        model.claim(); advanceUntilIdle(); model.leave()
        assertEquals(ReportCaseUi(), model.state.value)
        server.hold!!.complete(Unit); advanceUntilIdle()
        assertTrue(server.finished); assertEquals(ReportCaseUi(), model.state.value)
        model.open(9); advanceUntilIdle(); server.session.value = server.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals(ReportCaseUi(), model.state.value)
    }

    @Test fun theQueueReadsOnlyWhenAsked() = runTest(dispatcher) {
        val queue = ReportQueueViewModel(server); advanceUntilIdle()
        assertTrue(server.calls.isEmpty())
        queue.count(); advanceUntilIdle(); assertEquals(OpenReports(2, true), queue.state.value.open)
        queue.load(); advanceUntilIdle(); assertEquals(listOf(9L, 7L), queue.state.value.cases!!.map { it.id })
        queue.more(); queue.more(); advanceUntilIdle()
        assertEquals(listOf(9L, 7L, 3L), queue.state.value.cases!!.map { it.id }); assertNull(queue.state.value.nextBefore)
        queue.showStatus(CaseStatus.RESOLVED); assertNull("Another list's rows never stand in", queue.state.value.cases); advanceUntilIdle()
        queue.showStatus(CaseStatus.RESOLVED); queue.showKind(true); advanceUntilIdle()
        assertEquals(listOf("cases OPEN null", "cases OPEN null", "cases OPEN null before 7", "cases RESOLVED null", "cases RESOLVED null"), server.calls)
        queue.about(CasePerson(8, "Otis")); advanceUntilIdle()
        assertEquals("cases null 8", server.calls.last()); assertEquals(CaseFilter(status = null, personId = 8), queue.state.value.filter)
        queue.leave(); assertEquals(ReportQueueUi(open = OpenReports(2, true)), queue.state.value)
    }

    @Test fun onlyTheServersNoTakesTheEntryAway() = runTest(dispatcher) {
        val queue = ReportQueueViewModel(server); advanceUntilIdle()
        queue.count(); advanceUntilIdle()
        server.extraFailure = ApiFailure(FailureKind.NETWORK); queue.count(); advanceUntilIdle(); assertNotNull(queue.state.value.open)
        server.extraFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden"); queue.count(); advanceUntilIdle(); assertNull(queue.state.value.open)
        queue.load(); advanceUntilIdle(); assertTrue(queue.state.value.refused); assertNull(queue.state.value.cases)
    }

    private class Server : ReportCaseOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("global_moderator"), 1, false)))
        var status = CaseStatus.OPEN; var holder: CasePerson? = null; var outcome: CaseOutcome? = null; var room = CaseRoom(4, "Lounge", true)
        var picture: ByteArray? = null; var powers = true
        val calls = mutableListOf<String>(); val asked = mutableListOf<ProfileRequest>()
        var about = CaseSubject.PERSON; var message = ReportedMessageState.THERE
        var sent = 0; var works = true; var finished = false
        var after: (() -> Unit)? = null
        var readFailure: ApiFailure? = null; var extraFailure: ApiFailure? = null
        var hold: CompletableDeferred<Unit>? = null

        private fun case(id: Long) = ReportCase(id, about, 148, room, CasePerson(8, "Otis"), status, holder, outcome, 1, AT, AT, null)
        fun detail(id: Long) = ReportCaseDetail(case(id), listOf(CaseReport(1, CasePerson(21, "Pia"), null, "Private details", null, AT)), "Otis", picture != null, false,
            null, CasePerson(7, "Viewer").takeIf { status.closed })
        override suspend fun cases(expected: SessionState, filter: CaseFilter, before: Long?, limit: Int): CasePage {
            calls += "cases ${filter.status} ${filter.personId}" + (before?.let { " before $it" } ?: ""); extraFailure?.let { throw it }
            val counts = filter.personId?.let { CaseStatus.entries.associateWith { status -> status.ordinal + 1 } }
            return if (before == null) CasePage(listOf(case(9), case(7)), 7, counts) else CasePage(listOf(case(3)), null, counts)
        }
        override suspend fun case(expected: SessionState, id: Long): ReportCaseDetail { calls += "case $id"; readFailure?.let { throw it }; return detail(id) }
        override suspend fun picture(expected: SessionState, id: Long): ByteArray? { calls += "picture $id"; extraFailure?.let { throw it }; return picture }
        override suspend fun message(expected: SessionState, case: ReportCase): ReportedMessageState { calls += "message ${case.id}"; return message }
        override suspend fun removeMessage(expected: SessionState, case: ReportCase) = send("remove ${case.id}") { message = ReportedMessageState.GONE }
        private suspend fun send(what: String, change: () -> Unit) { calls += what; sent++; hold?.await(); if (works) change(); after?.invoke(); finished = true }
        override suspend fun claim(expected: SessionState, id: Long, claim: Boolean): ReportCaseDetail {
            send("claim $id $claim") { status = if (claim) CaseStatus.IN_REVIEW else CaseStatus.OPEN; holder = CasePerson(7, "Viewer").takeIf { claim } }
            return detail(id)
        }
        override suspend fun close(expected: SessionState, id: Long, outcome: CaseOutcome, note: String): ReportCaseDetail {
            send("close $id") { status = outcome.status; this.outcome = outcome }
            return detail(id)
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot {
            asked += request
            return ProfileSnapshot(BasicProfile(8, "Otis", "2026-10-19 10:00:00+00", null, false, false, null, false), request.roomId, true, null,
                if (powers) PersonModeration(null, ServerPowers(true, true, true, true, false, null, null), null) else null)
        }
    }
    private companion object { val AT: Instant = Instant.parse("2026-12-01T10:00:00Z") }
}
