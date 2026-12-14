package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.withStepUp
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PasswordUiState(val sending: Boolean = false, val outcome: PasswordChange? = null)

/**
 * Change password, or set the first one. The passwords pass through: only a first one waits here, in memory, while the
 * person confirms it's them, since the server asks for that instead of a current password. A started change always settles in the session
 * layer, so leaving the screen or the app cancels nothing; a success arrives as a new sign-in ([SessionState.passwordChanged]).
 */
class PasswordViewModel(private val operations: AccountOperations) : ViewModel() {
    private val mutable = MutableStateFlow(PasswordUiState())
    val state = mutable.asStateFlow()
    private var identity = operations.session.value.identity()
    private var attempt = 0L
    private val gate = StepUpGate(viewModelScope)
    val stepUp = gate.prompt
    private var job: Job? = null

    init {
        viewModelScope.launch {
            operations.session.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; attempt++; gate.cancel(); mutable.value = PasswordUiState() }
                // A later session read settled it: the old sign-in still works, so nothing changed.
                else if (mutable.value.outcome == PasswordChange.Unknown && !session.busy && !session.passwordUnconfirmed)
                    mutable.value = PasswordUiState(outcome = PasswordChange.NotChanged)
            }
        }
    }

    fun change(current: String, next: String) = send { it.changePassword(current, next) }

    /** The first password of an account that signs in with another service. */
    fun set(next: String) = send { access -> withStepUp({ access.setPassword(next) }, { gate.await(access) }) }

    fun verify(secret: String, proof: StepUpProof) = gate.verify(secret, proof)

    /** The dialog's Cancel, or the screen left under it: the server asked for a proof first, so nothing changed. */
    fun cancelVerification() { if (gate.prompt.value != null) { job?.cancel(); gate.cancel() } }

    private fun send(request: suspend (AccountAccess) -> PasswordChange) {
        if (mutable.value.sending || identity == null || operations.session.value.identity() != identity || operations.session.value.busy) return
        val mine = ++attempt
        mutable.value = PasswordUiState(sending = true)
        job = viewModelScope.launch {
            val outcome = try { request(operations.open()) }
                catch (cancelled: CancellationException) { if (attempt == mine) mutable.value = PasswordUiState(); throw cancelled }
                catch (failure: ApiFailure) { PasswordChange.Failed(failure) } // Refused before anything was sent.
            if (attempt == mine) mutable.value = PasswordUiState(outcome = outcome.takeUnless { it == PasswordChange.Changed })
        }
    }

    /** The form was edited, or the screen left: an old refusal no longer describes it. An unsettled change stays said. */
    fun edited() { if (!mutable.value.sending && mutable.value.outcome != PasswordChange.Unknown) mutable.value = PasswordUiState() }

    fun dismissChanged(expected: SessionState) { viewModelScope.launch { operations.dismissPasswordChanged(expected) } }

    companion object {
        fun factory(operations: AccountOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { PasswordViewModel(operations) }
        }
    }
}

/** The signed-in member an account screen's state belongs to. */
internal data class AccountIdentity(val generation: Long, val userId: Long, val version: Int)

internal fun SessionState.identity(): AccountIdentity? = user?.takeIf { phase == SessionPhase.AUTHENTICATED }
    ?.let { AccountIdentity(generation, it.id, it.sessionVersion) }
