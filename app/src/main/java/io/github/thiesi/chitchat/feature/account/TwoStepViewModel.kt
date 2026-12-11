package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.AuthenticatorSetup
import io.github.thiesi.chitchat.core.account.PasskeyProblem
import io.github.thiesi.chitchat.core.account.RecoveryCodes
import io.github.thiesi.chitchat.core.account.SignInRenewal
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.TwoStepStatus
import io.github.thiesi.chitchat.core.account.authenticatorCode
import io.github.thiesi.chitchat.core.account.passkeyProblem
import io.github.thiesi.chitchat.core.account.withStepUp
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.isTotpUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the last action came to; the status is always read again afterwards and is the truth. */
sealed interface TwoStepOutcome {
    data object AuthenticatorOn : TwoStepOutcome
    /** It's on, but the answer with the account's first recovery codes was lost. */
    data object OnWithoutCodes : TwoStepOutcome
    data object AuthenticatorRemoved : TwoStepOutcome
    data object PasskeyAdded : TwoStepOutcome
    /** It's there, but the answer with the account's first recovery codes was lost. */
    data object PasskeyWithoutCodes : TwoStepOutcome
    /** Nothing changed on the server. */
    data class PasskeyNotAdded(val problem: PasskeyProblem) : TwoStepOutcome
    data object PasskeyRenamed : TwoStepOutcome
    data object PasskeyRemoved : TwoStepOutcome
    /** Removing it would leave no second step: the note beside it says what to do instead. */
    data object LastMethod : TwoStepOutcome
    data object AuthenticatorUnavailable : TwoStepOutcome
    /** New recovery codes may exist, but they never arrived. */
    data object CodesLost : TwoStepOutcome
    data object NotTurnedOff : TwoStepOutcome
    data object Unconfirmed : TwoStepOutcome
    class Failed(val failure: ApiFailure) : TwoStepOutcome
}

sealed interface SetupProblem {
    data object WrongCode : SetupProblem
    /** The five minutes are over; only Start again follows. */
    data object Expired : SetupProblem
    /** The answer was lost; only Check follows, and the code is never sent again. */
    data object Unknown : SetupProblem
    /** Check found it wasn't turned on; only Start again follows. */
    data object NotTurnedOn : SetupProblem
    class Failed(val failure: ApiFailure) : SetupProblem
}

/** The setup on screen. [before] is the authenticator's date when it started, to tell a replacement from the old one. */
data class SetupUi(val setup: AuthenticatorSetup, val replacing: Boolean, val first: Boolean, val before: String?, val busy: Boolean = false,
    val problem: SetupProblem? = null,
    /** Its screen was opened, so coming back to Two-step sign-in doesn't open it again. */
    val opened: Boolean = false,
    /** The same through Start again: a screen closes only the setup it showed. */
    val token: Any = Any())

data class TwoStepUiState(
    val status: TwoStepStatus? = null,
    val loading: Boolean = false,
    val loadError: ApiFailure? = null,
    /** An action on the Two-step screen is running. */
    val working: Boolean = false,
    val outcome: TwoStepOutcome? = null,
    val setup: SetupUi? = null,
    /** Codes to show once; [codesReplaced] when older ones stopped working. */
    val codes: RecoveryCodes? = null,
    val codesReplaced: Boolean = false,
)

/**
 * Two-step sign-in (account-security.md). Secrets and codes stay in memory. Every write is one request, never resent.
 * Leaving a screen ends a wait for proof, never a request already on its way: a confirm or new codes must still be able
 * to show the codes that only this answer carries.
 */
class TwoStepViewModel(private val operations: AccountOperations) : ViewModel() {
    private val mutable = MutableStateFlow(TwoStepUiState())
    val state = mutable.asStateFlow()
    private val gate = StepUpGate(viewModelScope)
    val stepUp = gate.prompt
    private var identity = operations.session.value.identity()
    private var job: Job? = null
    /** The setup screen was left while its request was on its way. */
    private var closing = false

    init {
        viewModelScope.launch {
            operations.session.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; stop(); mutable.value = TwoStepUiState() }
            }
        }
    }

    /** Opening Privacy and security or Two-step sign-in, returning to it, or Try again. */
    fun load() {
        if (mutable.value.working || mutable.value.loading || mutable.value.setup?.busy == true || !ready()) return
        begin({ mutable.value = mutable.value.copy(loading = false, loadError = it) }) { read(operations.open()) }
    }

    /** Set up, or set up on a new phone. */
    fun beginSetup() {
        val status = mutable.value.status ?: return
        if (mutable.value.setup != null) return
        act({ TwoStepOutcome.Failed(it) }) { access ->
            val setup = withStepUp({ access.beginAuthenticator() }, { gate.await(access) })
            mutable.value = mutable.value.copy(setup = SetupUi(setup, replacing = status.authenticator != null, first = !status.enabled,
                before = status.authenticator?.createdAt))
            null
        }
    }

    fun setupOpened() { mutable.value = mutable.value.let { it.copy(setup = it.setup?.copy(opened = true)) } }

    /** New data after an expired or lost setup; the old key is worthless by then. */
    fun startAgain() {
        val shown = mutable.value.setup ?: return
        if (shown.busy || shown.problem != SetupProblem.Expired && shown.problem != SetupProblem.NotTurnedOn || !ready()) return
        setup(shown) { access -> shown.copy(setup = withStepUp({ access.beginAuthenticator() }, { gate.await(access) }), problem = null) }
    }

    fun confirm(typed: String) {
        val shown = mutable.value.setup ?: return
        val code = authenticatorCode(typed) ?: return
        if (shown.busy || shown.problem.let { it != null && it !is SetupProblem.WrongCode && it !is SetupProblem.Failed } || !ready()) return
        setup(shown) { access ->
            val codes = withStepUp({ access.confirmAuthenticator(shown.setup, code) }, { gate.await(access) })
            mutable.value = mutable.value.copy(outcome = if (shown.first && codes.values.isEmpty()) TwoStepOutcome.OnWithoutCodes
                else TwoStepOutcome.AuthenticatorOn, codes = codes.takeIf { it.values.isNotEmpty() }, codesReplaced = false, setup = null)
            read(access)
            null
        }
    }

    /** After a lost answer: the status says whether this setup was turned on. */
    fun checkSetup() {
        val shown = mutable.value.setup ?: return
        if (shown.busy || shown.problem != SetupProblem.Unknown || !ready()) return
        setup(shown) { access ->
            val status = access.twoStepStatus()
            mutable.value = mutable.value.copy(status = status)
            val on = status.authenticator != null && (!shown.replacing || status.authenticator.createdAt != shown.before)
            if (on) {
                mutable.value = mutable.value.copy(setup = null,
                    outcome = if (shown.first) TwoStepOutcome.OnWithoutCodes else TwoStepOutcome.AuthenticatorOn)
                null
            } else shown.copy(problem = SetupProblem.NotTurnedOn)
        }
    }

    /** Leaving the setup: the key is forgotten and the server told once. A confirm on its way still settles. */
    fun closeSetup(token: Any?) {
        val shown = mutable.value.setup?.takeIf { it.token === token } ?: return
        if (gate.prompt.value != null) stop()
        else if (shown.busy) { closing = true; return }
        mutable.value = mutable.value.copy(setup = null)
        if (shown.problem in setOf(SetupProblem.Expired, SetupProblem.NotTurnedOn, SetupProblem.Unknown) || !ready()) return
        viewModelScope.launch {
            try { operations.open().cancelAuthenticator(shown.setup) } catch (_: ApiFailure) { } // It expires on its own.
        }
    }

    fun removeAuthenticator() {
        if (mutable.value.status?.canRemoveAuthenticator == true) act(::refused) { access ->
            withStepUp({ access.removeAuthenticator() }, { gate.await(access) }); TwoStepOutcome.AuthenticatorRemoved
        }
    }

    /**
     * A new passkey: the phone saves it in its own window, then the server gets it once. If that answer is lost, the list
     * says whether it's there.
     */
    fun addPasskey(label: String) {
        val before = mutable.value.status ?: return
        val name = passkeyName(label) ?: return
        if (!before.passkeysOffered) return
        act({ failure -> failure.passkeyProblem()?.let { TwoStepOutcome.PasskeyNotAdded(it) } ?: TwoStepOutcome.Failed(failure) }) { access ->
            val credential = withStepUp({ access.createPasskey() }, { gate.await(access) })
            try {
                val codes = withStepUp({ access.addPasskey(name, credential) }, { gate.await(access) })
                mutable.value = mutable.value.copy(codes = codes.takeIf { it.values.isNotEmpty() }, codesReplaced = false)
                if (!before.enabled && codes.values.isEmpty()) TwoStepOutcome.PasskeyWithoutCodes else TwoStepOutcome.PasskeyAdded
            } catch (failure: ApiFailure) {
                if (!failure.maybeSent() || failure.passkeyProblem() != null) throw failure
                val now = try { access.twoStepStatus() } catch (_: ApiFailure) { null }
                if (!before.enabled && now?.enabled == true) TwoStepOutcome.PasskeyWithoutCodes else TwoStepOutcome.Unconfirmed
            }
        }
    }

    private fun passkeyName(label: String) = label.trim().takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= PASSKEY_NAME_MAX }

    fun renamePasskey(id: Long, label: String) {
        val name = passkeyName(label) ?: return
        act(::refused) { access -> withStepUp({ access.renamePasskey(id, name) }, { gate.await(access) }); TwoStepOutcome.PasskeyRenamed }
    }

    fun removePasskey(id: Long) {
        if (mutable.value.status?.canRemovePasskey == true) act(::refused) { access ->
            withStepUp({ access.removePasskey(id) }, { gate.await(access) }); TwoStepOutcome.PasskeyRemoved
        }
    }

    fun replaceCodes() = act({ if (it.maybeSent()) TwoStepOutcome.CodesLost else refused(it) }) { access ->
        val codes = withStepUp({ access.replaceRecoveryCodes() }, { gate.await(access) })
        mutable.value = mutable.value.copy(codes = codes, codesReplaced = true)
        null
    }

    /** On success this phone has a new sign-in, and the Rooms screen says what happened. */
    fun turnOff() = act(::refused) { access ->
        when (val renewal = withStepUp({ access.turnOffTwoStep() }, { gate.await(access) })) {
            SignInRenewal.Renewed -> null
            SignInRenewal.NotChanged -> TwoStepOutcome.NotTurnedOff
            SignInRenewal.Unknown -> TwoStepOutcome.Unconfirmed
            is SignInRenewal.Refused -> TwoStepOutcome.Failed(renewal.failure)
        }
    }

    fun codesSaved() { mutable.value = mutable.value.copy(codes = null) }

    fun verify(secret: String, proof: StepUpProof) = gate.verify(secret, proof)

    /** The dialog's Cancel: the request was refused for want of a proof, so nothing changed. */
    fun cancelVerification() {
        if (gate.prompt.value == null) return
        stop()
        mutable.value = mutable.value.copy(working = false, setup = mutable.value.setup?.copy(busy = false))
    }

    /** Leaving Two-step sign-in. */
    fun leave() {
        if (mutable.value.setup != null) return // The setup has its own screen and its own end.
        cancelVerification()
        if (!mutable.value.working) mutable.value = mutable.value.copy(outcome = null)
    }

    private fun ready() = identity != null && operations.session.value.let { it.identity() == identity && !it.updateRequired }

    private fun refused(failure: ApiFailure): TwoStepOutcome = when {
        failure.code == "last_mfa_method" || failure.code == "last_passkey" -> TwoStepOutcome.LastMethod
        failure.code == "totp_not_found" || failure.code == "passkey_not_found" || failure.maybeSent() -> TwoStepOutcome.Unconfirmed
        else -> TwoStepOutcome.Failed(failure)
    }

    /** One action on the Two-step screen; whatever it came to, the status is read again. */
    private fun act(failed: (ApiFailure) -> TwoStepOutcome, request: suspend (AccountAccess) -> TwoStepOutcome?) {
        if (mutable.value.working || mutable.value.setup != null || !ready()) return
        job?.cancel() // A status read in flight would show the status from before.
        mutable.value = mutable.value.copy(working = true, loading = false, loadError = null, outcome = null)
        begin({ mutable.value = mutable.value.copy(working = false, outcome = TwoStepOutcome.Failed(it)) }) {
            val access = operations.open()
            val outcome = try { request(access) } catch (failure: ApiFailure) {
                if (failure.isTotpUnavailable()) TwoStepOutcome.AuthenticatorUnavailable else failed(failure)
            }
            mutable.value = mutable.value.copy(working = false, outcome = outcome)
            if (mutable.value.setup == null && outcome !is TwoStepOutcome.Failed) read(access)
        }
    }

    /** One step of the setup. [step] returns the setup to keep showing, or null when it has ended. */
    private fun setup(shown: SetupUi, step: suspend (AccountAccess) -> SetupUi?) {
        val busy = shown.copy(busy = true, problem = null)
        closing = false
        mutable.value = mutable.value.copy(setup = busy)
        val checking = shown.problem == SetupProblem.Unknown
        fun settle(next: SetupUi?) {
            // Left meanwhile: nothing more to show there, so what's known goes to the Two-step screen.
            if (closing && next != null) {
                mutable.value = mutable.value.copy(setup = null,
                    outcome = if (next.problem == SetupProblem.Unknown) TwoStepOutcome.Unconfirmed else null)
                load()
            } else if (next != null) mutable.value = mutable.value.copy(setup = next)
            closing = false
        }
        fun failed(failure: ApiFailure) {
            if (failure.isTotpUnavailable() && !checking) {
                mutable.value = mutable.value.copy(setup = null, outcome = TwoStepOutcome.AuthenticatorUnavailable)
                return
            }
            settle(shown.copy(problem = when {
                checking -> SetupProblem.Unknown // The status read failed.
                failure.code == "invalid_totp" || failure.code == "validation_error" -> SetupProblem.WrongCode
                failure.code == "totp_enrollment_expired" -> SetupProblem.Expired
                // Start again only asks for new data: nothing to check, so the same choice stays.
                shown.problem == SetupProblem.Expired || shown.problem == SetupProblem.NotTurnedOn -> shown.problem
                failure.maybeSent() -> SetupProblem.Unknown
                else -> SetupProblem.Failed(failure)
            }))
        }
        begin(::failed) { settle(step(operations.open())) }
    }

    private suspend fun read(access: AccountAccess) {
        mutable.value = mutable.value.copy(loading = true, loadError = null)
        mutable.value = try { mutable.value.copy(status = access.twoStepStatus(), loading = false) }
            // After a change, the old status would claim too much.
            catch (failure: ApiFailure) { mutable.value.copy(status = null, loading = false, loadError = failure) }
    }

    /** One job at a time on the main thread. */
    private fun begin(failed: (ApiFailure) -> Unit, block: suspend () -> Unit) {
        val mine = identity
        job = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: ApiFailure) { if (identity == mine) failed(failure) }
        }
    }

    private fun stop() { job?.cancel(); job = null; gate.cancel() }

    companion object {
        const val PASSKEY_NAME_MAX = 80
        fun factory(operations: AccountOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { TwoStepViewModel(operations) }
        }
    }
}

/** The request may have reached the server and changed something there. */
private fun ApiFailure.maybeSent() =
    kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.INCOMPATIBLE) || (status ?: 0) >= 500
