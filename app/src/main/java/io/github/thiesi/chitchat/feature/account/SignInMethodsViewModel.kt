package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.SignInMethods
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.withStepUp
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SignInProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the last change came to; the list itself is always read again afterwards. */
sealed interface MethodsOutcome {
    data class Connected(val label: String) : MethodsOutcome
    data class Disconnected(val label: String) : MethodsOutcome
    /** The server kept it: nothing else lets the person in. */
    data object LastWayIn : MethodsOutcome
    /** The answer was lost: the list below shows what's true now. */
    data object Unconfirmed : MethodsOutcome
    class Failed(val failure: ApiFailure) : MethodsOutcome
}

data class SignInMethodsUiState(
    val methods: SignInMethods? = null,
    val loading: Boolean = false,
    val loadError: ApiFailure? = null,
    /** The service being connected or disconnected. */
    val working: String? = null,
    val outcome: MethodsOutcome? = null,
)

/**
 * The ways into this account. Memory only. Each change is one request, never resent; whatever it came to, the list is
 * read again and is the truth. Leaving the screen ends what's waiting; going to the browser for it doesn't.
 */
class SignInMethodsViewModel(private val operations: AccountOperations) : ViewModel() {
    private val mutable = MutableStateFlow(SignInMethodsUiState())
    val state = mutable.asStateFlow()
    private val gate = StepUpGate(viewModelScope)
    val stepUp = gate.prompt
    private var identity = operations.session.value.identity()
    private var job: Job? = null
    /** A disconnect is on its way to the server. It's never cut off, only no longer shown once the screen is left. */
    private var sending = false
    private var left = false

    init {
        viewModelScope.launch {
            operations.session.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; stop(); mutable.value = SignInMethodsUiState() }
            }
        }
    }

    /** Opening the screen, returning to it, or Try again. */
    fun load() {
        left = false
        if (mutable.value.working != null || mutable.value.loading || !ready()) return
        begin { read(operations.open()) }
    }

    /** The person confirms it in their browser; [cancel] stops waiting. */
    fun connect(provider: SignInProvider) {
        if (mutable.value.methods?.connected?.any { it.provider.id == provider.id } != false) return
        act(provider) { access ->
            withStepUp({ access.connect(provider.id) }, { gate.await(access) })
            MethodsOutcome.Connected(provider.label)
        }
    }

    fun disconnect(provider: SignInProvider) {
        val methods = mutable.value.methods ?: return
        if (methods.isLast(provider.id) || methods.connected.none { it.provider.id == provider.id }) return
        act(provider) { access ->
            withStepUp({ sending = true; try { access.disconnect(provider.id) } finally { sending = false } }, {
                // Refused for want of a proof, so nothing changed, and nobody is here to give one.
                if (left) { reset(); throw CancellationException("The screen was left") }
                gate.await(access)
            })
            MethodsOutcome.Disconnected(provider.label)
        }
    }

    fun verify(secret: String, proof: StepUpProof) = gate.verify(secret, proof)

    /** Cancel, in the dialog or while the browser is waited for: nothing was changed. */
    fun cancel() {
        if (mutable.value.working == null || sending) return
        stop()
        mutable.value = mutable.value.copy(working = null)
    }

    /** The app stopped. What waits for the person stays: they're in their browser, or fetching a code. The rest is [leave]. */
    fun background() {
        if (gate.prompt.value?.busy == false || operations.session.value.browser != null) return
        leave()
    }

    /** A change already sent still settles, and the list is read again after it. */
    fun leave() {
        if (sending) { left = true; return }
        stop()
        reset()
    }

    private fun reset() { mutable.value = SignInMethodsUiState(methods = mutable.value.methods) }

    private fun ready() = identity != null && operations.session.value.let { it.identity() == identity && !it.updateRequired }

    private fun act(provider: SignInProvider, request: suspend (AccountAccess) -> MethodsOutcome) {
        if (mutable.value.working != null || !ready()) return
        left = false
        job?.cancel() // A list read in flight would show the list from before.
        mutable.value = mutable.value.copy(working = provider.id, loading = false, outcome = null, loadError = null)
        begin {
            var access: AccountAccess? = null
            val outcome = try {
                access = operations.open()
                request(access)
            } catch (failure: ApiFailure) {
                when {
                    failure.code == "last_sign_in_method" -> MethodsOutcome.LastWayIn
                    failure.code == "identity_not_found" -> MethodsOutcome.Disconnected(provider.label) // Already gone.
                    failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.INCOMPATIBLE) && access != null ||
                        (failure.status ?: 0) >= 500 && failure.status != 503 -> MethodsOutcome.Unconfirmed
                    else -> MethodsOutcome.Failed(failure)
                }
            }
            mutable.value = mutable.value.copy(working = null, outcome = outcome)
            if (access != null) read(access)
        }
    }

    private suspend fun read(access: AccountAccess) {
        mutable.value = mutable.value.copy(loading = true, loadError = null)
        mutable.value = try { mutable.value.copy(methods = access.signInMethods(), loading = false) }
            // After a change whose answer was lost, the old list would claim too much.
            catch (failure: ApiFailure) { mutable.value.copy(methods = null, loading = false, loadError = failure) }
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
            initializer { SignInMethodsViewModel(operations) }
        }
    }
}
