package io.github.thiesi.chitchat.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.moderation.CaseFilter
import io.github.thiesi.chitchat.core.moderation.CaseOutcome
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.ReportCaseDetail
import io.github.thiesi.chitchat.core.moderation.ReportCaseOperations
import io.github.thiesi.chitchat.core.moderation.ReportedMessageState
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.feature.account.answerLost
import io.github.thiesi.chitchat.feature.account.awaitReady
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Closing a report: one outcome, and a note for the other moderators. Nothing is chosen beforehand. */
data class CloseForm(val outcome: CaseOutcome? = null, val note: String = "") {
    val noteRequired get() = outcome == CaseOutcome.OTHER
    val tooLong get() = ReportDetails.tooLong(note)
    val complete get() = outcome != null && !tooLong && (!noteRequired || ReportDetails.wire(note) != null)
    override fun toString() = "CloseForm"
}

/** One thing to do with the report itself. */
sealed interface CaseStep {
    data object Claim : CaseStep
    data object Release : CaseStep
    class Close(val outcome: CaseOutcome, val note: String) : CaseStep
    /** The reported message leaves the room. The report stays as it is. */
    data object RemoveMessage : CaseStep
}
/** Whether the report already is the way [step] asked for, with [me] as the one who did it; a removal shows in [message]. */
internal fun ReportCaseDetail.has(step: CaseStep, me: Long?, message: ReportedMessageState? = null): Boolean = when (step) {
    CaseStep.Claim -> case.status == CaseStatus.IN_REVIEW && case.assignedTo?.id == me
    CaseStep.Release -> case.status == CaseStatus.OPEN && case.assignedTo == null
    is CaseStep.Close -> case.status == step.outcome.status && case.outcome == step.outcome && closedBy?.id == me
    CaseStep.RemoveMessage -> message == ReportedMessageState.GONE
}
enum class StepResult { DONE, REFUSED,
    /** The answer was lost, and the report read afterwards isn't the way that was asked for. */
    NOT_THERE,
    /** The answer was lost and the report couldn't be read either: nothing more is sent until it has been. */
    UNSURE }
class StepOutcome(val step: CaseStep, val result: StepResult, val failure: ApiFailure? = null)

enum class PictureThen { NONE, LOADING, SHOWN, FAILED }

data class ReportCaseUi(
    val id: Long = 0, val detail: ReportCaseDetail? = null, val loading: Boolean = false, val error: ApiFailure? = null,
    /** The report is gone, or this account may not see it any more. */
    val gone: Boolean = false,
    val picture: PictureThen = PictureThen.NONE, val pictureBytes: ByteArray? = null,
    /** A reported room message as it is today; null for anything else, and until the server has said. */
    val message: ReportedMessageState? = null,
    /** "Remove this message?" is being asked. */
    val removing: Boolean = false,
    /** What else was reported about the person, this report included; null when the server didn't say. */
    val history: Map<CaseStatus, Int>? = null,
    val form: CloseForm? = null, val working: CaseStep? = null, val outcome: StepOutcome? = null,
    val limit: RateLimitNotice? = null, val refusals: Int = 0,
    /** Looking up what this account may do to the person, and the answer until the sheet has taken it. */
    val looking: Boolean = false, val person: ProfileSnapshot? = null, val personError: ApiFailure? = null, val powerless: Boolean = false,
) {
    val canStep get() = detail != null && !gone && working == null && !loading && outcome?.result != StepResult.UNSURE
    override fun toString() = "ReportCaseUi"
}

/**
 * One report (docs/design/moderation.md). Claiming, releasing and closing are one POST each, never resent; a lost answer is
 * settled by reading the report once. Closing only records what came of it: doing something to the person is a separate,
 * explicit step with its own sheet. What was sent always finishes. Evidence stays in memory while the report is open.
 */
class ReportCaseViewModel(private val operations: ReportCaseOperations, private val profiles: ProfileOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(ReportCaseUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    /** Raised whenever another report or account takes over, so a late answer reaches nobody. */
    private var visit = 0L
    private var reading: Job? = null
    private var extras: Job? = null
    private var looking: Job? = null

    init {
        viewModelScope.launch {
            session.collect { if (it.identity() != identity) { identity = it.identity(); clear() } }
        }
    }

    /** The report's screen came up, or came back. */
    fun open(id: Long) {
        if (id <= 0 || identity == null) return
        if (mutable.value.id != id) { clear(); mutable.value = ReportCaseUi(id = id) }
        load()
    }
    fun leave() { if (mutable.value.id != 0L) clear() }

    /** Opening, returning, Try again, and Check after a lost answer: one GET, then the picture and the history once. */
    fun load() {
        val value = mutable.value
        if (value.id == 0L || value.working != null || value.loading) return
        val here = visit
        mutable.value = value.copy(loading = true, error = null)
        reading = viewModelScope.launch {
            try { read(here) } finally { if (here == visit) mutable.value = mutable.value.copy(loading = false) }
        }
    }

    private suspend fun read(here: Long) {
        try {
            val fresh = operations.case(session.awaitReady(identity), mutable.value.id)
            if (here != visit) return
            val open = mutable.value.outcome?.takeIf { it.result == StepResult.UNSURE }
            // Whether the message is gone is the room's to say, not the report's.
            val message = if (open?.step != CaseStep.RemoveMessage) null else try { operations.message(session.awaitReady(identity), fresh.case) }
                catch (failure: ApiFailure) { if (here == visit) mutable.value = mutable.value.copy(error = failure); return }
            if (here != visit) return
            val done = open != null && fresh.has(open.step, identity?.userId, message)
            mutable.value = mutable.value.let { it.copy(detail = fresh, message = message ?: it.message, error = null, form = it.form.takeIf { _ -> !fresh.case.status.closed },
                outcome = if (open == null) it.outcome else StepOutcome(open.step, if (done) StepResult.DONE else StepResult.NOT_THERE)) }
            more(here, fresh)
        } catch (failure: ApiFailure) {
            if (here != visit) return
            mutable.value = if (failure.status == 403 || failure.status == 404) ReportCaseUi(id = mutable.value.id, gone = true, outcome = mutable.value.outcome
                ?.takeIf { it.result == StepResult.DONE }) else mutable.value.copy(error = failure)
        }
    }

    /** The picture from the first report and the person's other reports. Neither holds up the report itself. */
    private fun more(here: Long, detail: ReportCaseDetail) {
        if (extras?.isActive == true) return
        val picture = detail.hasPicture && mutable.value.pictureBytes == null
        val case = detail.case
        val message = case.about == CaseSubject.ROOM_MESSAGE && case.room != null && case.messageId != null && mutable.value.message != ReportedMessageState.GONE
        val counting = mutable.value.history == null
        if (!picture && !message && !counting) return
        if (picture) mutable.value = mutable.value.copy(picture = PictureThen.LOADING)
        extras = viewModelScope.launch {
            if (picture) {
                val bytes = try { operations.picture(session.awaitReady(identity), detail.case.id) } catch (_: ApiFailure) { null }
                if (here != visit) return@launch
                mutable.value = mutable.value.copy(picture = if (bytes == null) PictureThen.FAILED else PictureThen.SHOWN, pictureBytes = bytes)
            }
            if (message) {
                val now = try { operations.message(session.awaitReady(identity), case) } catch (_: ApiFailure) { null }
                if (here != visit) return@launch
                mutable.value = mutable.value.copy(message = now)
            }
            if (!counting) return@launch
            val counts = try { operations.cases(session.awaitReady(identity), CaseFilter(status = null, personId = detail.case.person.id), limit = 1).counts }
                catch (_: ApiFailure) { null }
            if (here == visit) mutable.value = mutable.value.copy(history = counts)
        }
    }

    fun claim() = step(CaseStep.Claim)
    fun askToRemove() { if (mutable.value.canStep && mutable.value.message == ReportedMessageState.REMOVABLE)
        mutable.value = mutable.value.copy(removing = true, outcome = null) }
    fun keepMessage() { mutable.value = mutable.value.copy(removing = false) }
    fun removeMessage() { if (mutable.value.removing) step(CaseStep.RemoveMessage) }
    fun release() = step(CaseStep.Release)

    fun startClosing() { if (mutable.value.canStep && mutable.value.detail?.case?.status?.closed == false)
        mutable.value = mutable.value.copy(form = CloseForm(), outcome = null, limit = null) }
    fun edit(change: (CloseForm) -> CloseForm) {
        val value = mutable.value
        val form = value.form ?: return
        if (value.working == null) mutable.value = value.copy(form = change(form), limit = value.limit?.takeIf { it.knownWait })
    }
    fun cancelClosing() { if (mutable.value.working == null) mutable.value = mutable.value.copy(form = null, limit = null) }
    fun close() {
        val form = mutable.value.form?.takeIf { it.complete } ?: return
        step(CaseStep.Close(form.outcome ?: return, form.note))
    }

    private fun step(step: CaseStep) {
        val value = mutable.value
        if (!value.canStep) return
        val here = visit
        mutable.value = value.copy(working = step, removing = false, outcome = null, limit = null, error = null)
        viewModelScope.launch {
            var sent = false
            try {
                val ready = session.awaitReady(identity)
                if (here != visit) return@launch
                sent = true
                val fresh = when (step) {
                    CaseStep.Claim -> operations.claim(ready, value.id, true)
                    CaseStep.Release -> operations.claim(ready, value.id, false)
                    is CaseStep.Close -> operations.close(ready, value.id, step.outcome, step.note)
                    CaseStep.RemoveMessage -> { operations.removeMessage(ready, checkNotNull(value.detail).case); null }
                }
                if (here != visit) return@launch
                if (fresh == null) {
                    mutable.value = mutable.value.copy(working = null, message = ReportedMessageState.GONE, outcome = StepOutcome(step, StepResult.DONE))
                    return@launch
                }
                // The counts include this report, so they're asked for again.
                mutable.value = mutable.value.copy(working = null, form = null, detail = fresh, outcome = StepOutcome(step, StepResult.DONE), history = null)
                more(here, fresh)
            } catch (failure: ApiFailure) {
                if (here != visit) return@launch
                val lost = sent && failure.answerLost()
                if (!lost && failure.isRateBudgetRefusal()) {
                    mutable.value = mutable.value.let { it.copy(working = null, refusals = it.refusals + 1,
                        limit = RateLimitNotice(RateBudget.MODERATION_ACTION, failure.retryAfterSeconds != null)) }
                    return@launch
                }
                // Another moderator was faster, or this account lost the report: the form is about something that's over.
                val changed = failure.status in setOf(403, 404, 409)
                mutable.value = mutable.value.let { it.copy(working = null, loading = lost || changed, form = it.form.takeIf { _ -> !lost && !changed },
                    outcome = StepOutcome(step, if (lost) StepResult.UNSURE else StepResult.REFUSED, failure)) }
                if (!lost && !changed) return@launch
                read(here)
                if (here == visit) mutable.value = mutable.value.copy(loading = false)
            } finally {
                if (here == visit && mutable.value.working === step) mutable.value = mutable.value.copy(working = null)
            }
        }
    }

    /** Take action…: one profile GET, in the room the report is about, says what this account may do to the person. */
    fun look() {
        val value = mutable.value
        val case = value.detail?.case ?: return
        if (value.looking || value.working != null || case.person.id == identity?.userId) return
        val here = visit
        mutable.value = value.copy(looking = true, person = null, personError = null, powerless = false)
        looking = viewModelScope.launch {
            try {
                val room = case.room?.takeIf { it.available && case.about != CaseSubject.DIRECT_MESSAGE }?.id
                val found = profiles.load(session.awaitReady(identity), ProfileRequest(case.person.id, room))
                if (here == visit) mutable.value = mutable.value.copy(looking = false, person = found.takeIf { it.offersModeration() }, powerless = !found.offersModeration())
            } catch (failure: ApiFailure) {
                if (here == visit) mutable.value = mutable.value.copy(looking = false, personError = failure)
            }
        }
    }
    /** The sheet has taken [person] over, or couldn't. */
    fun looked(person: ProfileSnapshot) { if (mutable.value.person === person) mutable.value = mutable.value.copy(person = null) }

    private fun clear() { visit++; reading?.cancel(); extras?.cancel(); looking?.cancel(); mutable.value = ReportCaseUi() }

    companion object {
        fun factory(operations: ReportCaseOperations, profiles: ProfileOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { ReportCaseViewModel(operations, profiles) }
        }
    }
}
