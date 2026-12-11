package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.SignInPlaces
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.withStepUp
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the last sign-out came to; the list itself is always read again afterwards. */
sealed interface PlacesOutcome {
    /** One place ([count] null) or all [count] others. */
    data class SignedOut(val count: Int?) : PlacesOutcome
    /** The answer was lost: the list below shows what's true now. */
    data object Unconfirmed : PlacesOutcome
    class Failed(val failure: ApiFailure) : PlacesOutcome
}

data class SignInPlacesUiState(
    val places: SignInPlaces? = null,
    val loading: Boolean = false,
    val loadError: ApiFailure? = null,
    /** A sign-out is running: the place's ID, or "" for all others. */
    val working: String? = null,
    val outcome: PlacesOutcome? = null,
)

/**
 * Where you're signed in. Memory only. Each sign-out is one request, never resent; whatever it came to, the list is read
 * again and is the truth. Leaving the screen cancels what's running (configuration change doesn't).
 */
class SignInPlacesViewModel(private val operations: AccountOperations) : ViewModel() {
    private val mutable = MutableStateFlow(SignInPlacesUiState())
    val state = mutable.asStateFlow()
    private val gate = StepUpGate(viewModelScope)
    val stepUp = gate.prompt
    private var identity = operations.session.value.identity()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            operations.session.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; stop(); mutable.value = SignInPlacesUiState() }
            }
        }
    }

    /** Opening the screen, returning to it, or Try again. */
    fun load() {
        if (mutable.value.working != null || mutable.value.loading || !ready()) return
        begin { read(operations.open()) }
    }

    fun signOut(id: String) {
        val known = mutable.value.places?.others?.any { it.id == id } == true
        if (known) act(id) { access -> access.signOutPlace(id); null }
    }

    fun signOutOthers() {
        if (mutable.value.places?.others?.isNotEmpty() == true)
            act("") { access -> withStepUp({ access.signOutOtherPlaces() }, { gate.await(access) }) }
    }

    fun verify(secret: String, proof: StepUpProof) = gate.verify(secret, proof)

    /** The dialog's Cancel: the request was refused for want of a proof, so nothing was signed out. */
    fun cancelVerification() { if (gate.prompt.value != null) { stop(); mutable.value = mutable.value.copy(working = null) } }

    /** The app stopped: a proof still waiting for its code stays (it may be in an authenticator app); the rest is [leave]. */
    fun background() {
        if (gate.prompt.value?.busy == false) return
        leave()
    }

    fun leave() {
        stop()
        mutable.value = SignInPlacesUiState(places = mutable.value.places)
    }

    private fun ready() = identity != null && operations.session.value.let { it.identity() == identity && !it.updateRequired }

    private fun act(target: String, request: suspend (AccountAccess) -> Int?) {
        if (mutable.value.working != null || !ready()) return
        job?.cancel() // A list read in flight would show the list from before.
        mutable.value = mutable.value.copy(working = target, loading = false, outcome = null, loadError = null)
        begin {
            var access: AccountAccess? = null
            val outcome = try {
                access = operations.open()
                PlacesOutcome.SignedOut(request(access)).takeUnless { target.isNotEmpty() && it.count != null } ?: PlacesOutcome.SignedOut(null)
            } catch (failure: ApiFailure) {
                when {
                    failure.code == "session_not_found" -> PlacesOutcome.SignedOut(null) // Already gone.
                    failure.code == "current_session" -> null
                    failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.INCOMPATIBLE) && access != null ||
                        (failure.status ?: 0) >= 500 -> PlacesOutcome.Unconfirmed
                    else -> PlacesOutcome.Failed(failure)
                }
            }
            mutable.value = mutable.value.copy(working = null, outcome = outcome)
            if (outcome !is PlacesOutcome.Failed && access != null) read(access)
        }
    }

    private suspend fun read(access: AccountAccess) {
        mutable.value = mutable.value.copy(loading = true, loadError = null)
        mutable.value = try { mutable.value.copy(places = access.signInPlaces(), loading = false) }
            // After a sign-out whose answer was lost, the old list would claim too much.
            catch (failure: ApiFailure) { mutable.value.copy(places = null, loading = false, loadError = failure) }
    }

    /** One job at a time on the main thread; cancelled, it leaves no half state behind. */
    private fun begin(block: suspend () -> Unit) {
        val expected = identity
        job = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: ApiFailure) { if (identity == expected) mutable.value = mutable.value.copy(loading = false, working = null, loadError = failure) }
        }
    }

    private fun stop() { job?.cancel(); job = null; gate.cancel() }

    companion object {
        fun factory(operations: AccountOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { SignInPlacesViewModel(operations) }
        }
    }
}
