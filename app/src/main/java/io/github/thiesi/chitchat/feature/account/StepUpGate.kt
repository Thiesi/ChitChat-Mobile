package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.allowedBy
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.isTotpUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the step-up dialog shows while a sensitive action waits for it. */
data class StepUpPrompt(val methods: VerificationMethods, val busy: Boolean = false, val error: ApiFailure? = null)

/**
 * The `verify` half of `withStepUp` for a view model: [await] shows the prompt and suspends until a proof is accepted, with
 * the export's rules (AccountViewModel). A wrong proof stays in the dialog; anything else fails the waiting action.
 * Every proof is one request, never resent. [cancel] ends the wait and any proof in flight.
 */
internal class StepUpGate(private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow<StepUpPrompt?>(null)
    val prompt = mutable.asStateFlow()
    private var waiting: CompletableDeferred<Unit>? = null
    private var access: AccountAccess? = null
    private var proofJob: Job? = null

    suspend fun await(current: AccountAccess) {
        val methods = current.verificationMethods()
        current.ensureCurrent()
        val gate = CompletableDeferred<Unit>()
        waiting = gate; access = current
        mutable.value = StepUpPrompt(methods)
        try { gate.await(); current.ensureCurrent() }
        finally { if (waiting === gate) { waiting = null; access = null; mutable.value = null } }
    }

    fun verify(secret: String, proof: StepUpProof) {
        val gate = waiting ?: return
        val current = access ?: return
        val shown = mutable.value ?: return
        if (shown.busy || secret.isEmpty() || !proof.allowedBy(shown.methods)) return
        mutable.value = shown.copy(busy = true, error = null)
        fun still(next: StepUpPrompt) { if (waiting === gate) mutable.value = next }
        proofJob = scope.launch {
            try {
                when (proof) {
                    StepUpProof.RECOVERY_CODE -> current.verifyRecovery(secret)
                    StepUpProof.PASSWORD -> current.verifyPassword(secret)
                    StepUpProof.TOTP -> current.verifyTotp(secret)
                }
                gate.complete(Unit)
            } catch (cancelled: CancellationException) { gate.cancel(cancelled); throw cancelled }
            catch (failure: ApiFailure) {
                when {
                    failure.code in setOf("step_up_invalid_credentials", "invalid_recovery_code", "invalid_totp") ->
                        still(shown.copy(error = failure))
                    proof == StepUpProof.TOTP && failure.isTotpUnavailable() ->
                        still(shown.copy(methods = shown.methods.copy(totpUsable = false), error = failure))
                    failure.code == "passkey_step_up_required" -> try {
                        still(StepUpPrompt(current.verificationMethods().copy(mfaEnabled = true)))
                    } catch (next: ApiFailure) { gate.completeExceptionally(next) }
                    else -> gate.completeExceptionally(failure)
                }
            }
        }
    }

    fun cancel() { proofJob?.cancel(); waiting?.cancel() }
}
