package io.github.thiesi.chitchat.feature.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.withStepUp
import io.github.thiesi.chitchat.core.admin.AdminOperations
import io.github.thiesi.chitchat.core.admin.LOCKDOWN_MESSAGE_MAX
import io.github.thiesi.chitchat.core.admin.Lockdown
import io.github.thiesi.chitchat.core.admin.ServerStatus
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.feature.account.StepUpGate
import io.github.thiesi.chitchat.feature.account.answerLost
import io.github.thiesi.chitchat.feature.account.awaitReady
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ServerStatusUi(val status: ServerStatus? = null, val loading: Boolean = false, val error: ApiFailure? = null, val refused: Boolean = false)

/** How the server is doing: one read when the screen comes up and one for each Refresh. Nothing polls. */
class ServerStatusViewModel(private val operations: AdminOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(ServerStatusUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    private var reading: Job? = null

    init {
        viewModelScope.launch { session.collect { if (it.identity() != identity) { identity = it.identity(); leave() } } }
    }

    fun load() {
        if (identity == null || reading?.isActive == true) return
        mutable.value = mutable.value.copy(loading = true, error = null, refused = false)
        reading = viewModelScope.launch {
            mutable.value = try { ServerStatusUi(operations.status(session.awaitReady(identity))) }
                catch (failure: ApiFailure) { if (failure.status == 403) ServerStatusUi(refused = true) else mutable.value.copy(loading = false, error = failure) }
        }
    }
    fun leave() { reading?.cancel(); reading = null; mutable.value = ServerStatusUi() }

    companion object {
        fun factory(operations: AdminOperations): ViewModelProvider.Factory = viewModelFactory { initializer { ServerStatusViewModel(operations) } }
    }
}

/** Turning the lockdown on, or changing it while it's on. Signing people out is never chosen beforehand. */
data class LockdownForm(val message: String = "", val signOutOthers: Boolean = false) {
    val tooLong get() = ReportDetails.length(message) > LOCKDOWN_MESSAGE_MAX
    val words get() = ReportDetails.wire(message)
    override fun toString() = "LockdownForm"
}
/** What was asked for. */
class LockdownChange(val on: Boolean, val message: String?, val signOutOthers: Boolean)
enum class LockdownResult { DONE, REFUSED,
    /** The answer was lost, and the server read afterwards isn't the way that was asked for. */
    NOT_THERE,
    /** The answer was lost and the server couldn't be read either: nothing more is sent until it has been. */
    UNSURE }
class LockdownOutcome(val change: LockdownChange, val result: LockdownResult, val signedOut: Int? = null, val failure: ApiFailure? = null)

data class LockdownUi(val lockdown: Lockdown? = null, val loading: Boolean = false, val error: ApiFailure? = null, val refused: Boolean = false,
    val form: LockdownForm? = null,
    /** "Turn off lockdown?" is being asked. */
    val ending: Boolean = false, val working: LockdownChange? = null, val outcome: LockdownOutcome? = null) {
    val canChange get() = lockdown != null && working == null && !loading && error == null && outcome?.result != LockdownResult.UNSURE
    override fun toString() = "LockdownUi"
}

/**
 * The maintenance lockdown. Each change is one POST through `withStepUp`, never resent; a lost answer is settled by reading
 * the lockdown once. Leaving while the password is being asked for drops the change, which was refused until then; one that
 * was sent always finishes.
 */
class LockdownViewModel(private val operations: AdminOperations, private val accounts: AccountOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(LockdownUi())
    val state = mutable.asStateFlow()
    private val gate = StepUpGate(viewModelScope)
    val stepUp = gate.prompt
    private var identity = session.value.identity()
    /** Raised whenever the screen goes or another account takes over, so a late answer reaches nobody. */
    private var visit = 0L
    private var reading: Job? = null
    private var changing: Job? = null

    init {
        viewModelScope.launch { session.collect { if (it.identity() != identity) { identity = it.identity(); clear() } } }
    }

    /** Opening, returning, Try again, and Check after a lost answer. */
    fun load() {
        val value = mutable.value
        if (identity == null || value.loading || value.working != null) return
        val here = visit
        mutable.value = value.copy(loading = true, error = null, refused = false)
        reading = viewModelScope.launch { read(here) }
    }

    private suspend fun read(here: Long) {
        try {
            val now = operations.lockdown(session.awaitReady(identity))
            if (here != visit) return
            val open = mutable.value.outcome?.takeIf { it.result == LockdownResult.UNSURE }
            mutable.value = mutable.value.let { it.copy(lockdown = now, loading = false, outcome = if (open == null) it.outcome else
                LockdownOutcome(open.change, if (now.on == open.change.on && (!now.on || now.custom == open.change.message?.let(ReportDetails::phpTrim))) LockdownResult.DONE else LockdownResult.NOT_THERE)) }
        } catch (failure: ApiFailure) {
            if (here == visit) mutable.value = if (failure.status == 403) LockdownUi(refused = true) else mutable.value.copy(loading = false, error = failure)
        }
    }

    /** Turn on…, or Change… while it's on: the message people see now is already there. */
    fun start() { if (mutable.value.canChange) mutable.value = mutable.value.let { it.copy(form = LockdownForm(it.lockdown?.custom.orEmpty()), outcome = null) } }
    fun edit(change: (LockdownForm) -> LockdownForm) {
        val value = mutable.value
        if (value.working == null) value.form?.let { mutable.value = value.copy(form = change(it)) }
    }
    fun cancelForm() { if (mutable.value.working == null) mutable.value = mutable.value.copy(form = null, outcome = null) }
    fun confirm() { val form = mutable.value.form ?: return; if (!form.tooLong) change(LockdownChange(true, form.words, form.signOutOthers)) }

    fun askToEnd() { if (mutable.value.canChange && mutable.value.lockdown?.on == true) mutable.value = mutable.value.copy(ending = true, outcome = null) }
    fun keep() { mutable.value = mutable.value.copy(ending = false) }
    /** The message stays saved for the next time. */
    fun end() { if (mutable.value.ending) change(LockdownChange(false, mutable.value.lockdown?.custom, false)) }

    fun verify(secret: String, proof: StepUpProof) = gate.verify(secret, proof)
    /** The server refused the change until it knew who was asking, so nothing happened. */
    fun cancelVerification() {
        if (gate.prompt.value == null) return
        changing?.cancel(); gate.cancel()
        mutable.value = mutable.value.copy(working = null)
    }

    private fun change(change: LockdownChange) {
        val value = mutable.value
        if (!value.canChange) return
        val here = visit
        mutable.value = value.copy(working = change, ending = false, outcome = null)
        changing = viewModelScope.launch {
            var sent = false
            try {
                val now = withStepUp({
                    val ready = session.awaitReady(identity)
                    sent = true
                    operations.setLockdown(ready, change.on, change.message, change.signOutOthers)
                }, { sent = false; gate.await(accounts.open()) })
                if (here == visit) mutable.value = mutable.value.copy(working = null, form = null, lockdown = now,
                    outcome = LockdownOutcome(change, LockdownResult.DONE, now.signedOut?.takeIf { change.signOutOthers }))
            } catch (failure: ApiFailure) {
                if (here != visit) return@launch
                val lost = sent && failure.answerLost()
                mutable.value = mutable.value.let { it.copy(working = null, loading = lost, form = it.form.takeIf { _ -> !lost },
                    outcome = LockdownOutcome(change, if (lost) LockdownResult.UNSURE else LockdownResult.REFUSED, failure = failure)) }
                if (lost) read(here)
            }
        }
    }

    /** The screen is gone for good. */
    fun leave() { if (mutable.value != LockdownUi()) clear() }
    private fun clear() {
        visit++
        reading?.cancel()
        if (gate.prompt.value != null) { changing?.cancel(); gate.cancel() }
        mutable.value = LockdownUi()
    }

    companion object {
        fun factory(operations: AdminOperations, accounts: AccountOperations): ViewModelProvider.Factory = viewModelFactory { initializer { LockdownViewModel(operations, accounts) } }
    }
}
