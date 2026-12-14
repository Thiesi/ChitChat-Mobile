package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.browserProblem
import io.github.thiesi.chitchat.core.session.isServerRateBudget
import kotlinx.coroutines.flow.StateFlow

/** [totpUsable] (#436): MFA is on and the status's `totp.enabled` and `totp.available` are both true. */
data class VerificationMethods(val mfaEnabled: Boolean, val hasPassword: Boolean, val recoveryCodesRemaining: Int,
    val totpUsable: Boolean = false,
    /** Connected services that can confirm it's the person, in their browser. The server takes them only without two-step sign-in. */
    val providers: List<SignInProvider> = emptyList(),
    /** The account has a passkey, the server takes it from the app, and this phone can use passkeys. */
    val passkeyUsable: Boolean = false)

/** The step-up dialog's proof (#436). PASSWORD and RECOVERY_CODE keep their pre-#436 calls and checks. */
enum class StepUpProof { PASSWORD, RECOVERY_CODE, TOTP,
    /** A connected service, in the person's browser; the "secret" is its ID. The dialog isn't busy while it waits for them. */
    PROVIDER,
    /** A passkey, in the phone's own window; there's no "secret". Like [PROVIDER], the dialog isn't busy meanwhile. */
    PASSKEY }

/** Whether [methods] allow [proof] at all; a VM refuses (sends nothing) otherwise. */
fun StepUpProof.allowedBy(methods: VerificationMethods): Boolean = when (this) {
    StepUpProof.PASSWORD -> !methods.mfaEnabled && methods.hasPassword
    StepUpProof.RECOVERY_CODE -> methods.mfaEnabled && methods.recoveryCodesRemaining > 0
    StepUpProof.TOTP -> methods.mfaEnabled && methods.totpUsable
    StepUpProof.PROVIDER -> !methods.mfaEnabled && methods.providers.isNotEmpty()
    StepUpProof.PASSKEY -> methods.mfaEnabled && methods.passkeyUsable
}

/** Checking a typed proof takes a moment and holds the dialog. The others take as long as the person does, and Cancel works. */
internal val StepUpProof.holdsDialog: Boolean get() = this != StepUpProof.PROVIDER && this != StepUpProof.PASSKEY

/** One proof, sent once. Returns the recovery codes left after one was spent, else null. */
internal suspend fun AccountAccess.prove(secret: String, proof: StepUpProof): Int? = when (proof) {
    StepUpProof.RECOVERY_CODE -> verifyRecovery(secret)
    StepUpProof.PASSWORD -> { verifyPassword(secret); null }
    StepUpProof.TOTP -> { verifyTotp(secret); null }
    StepUpProof.PROVIDER -> { confirmInBrowser(secret); null }
    StepUpProof.PASSKEY -> { confirmWithPasskey(); null }
}

/** A refusal of this [proof] alone: the dialog stays and says why, and the action behind it still waits. */
internal fun ApiFailure.refusesProof(proof: StepUpProof): Boolean =
    if (proof == StepUpProof.PROVIDER) browserProblem() != null || isServerRateBudget() || localGate
    else if (proof == StepUpProof.PASSKEY) passkeyProblem() != null || isServerRateBudget() || localGate
    else code == "step_up_invalid_credentials" || code == "invalid_recovery_code" || code == "invalid_totp"

/** Message contents never enter UI state, saved state, logs or an app-owned disk file. */
class PersonalExport(val bytes: ByteArray)

interface AccountAccess {
    fun ensureCurrent()
    suspend fun export(): PersonalExport
    suspend fun verificationMethods(): VerificationMethods
    suspend fun verifyPassword(password: String)
    suspend fun verifyRecovery(code: String): Int
    /** #436: one `mfa/step-up-totp.php` POST, never resent; unmapped (three rate policies), so a 429 is session-wide. */
    suspend fun verifyTotp(code: String): Unit = error("Not supported by this fixture")
    /** Confirms with a connected service in the person's browser; returns once they're back and the server accepted it. */
    suspend fun confirmInBrowser(provider: String): Unit = error("Not supported by this fixture")
    /** Confirms with a passkey in the phone's own window. */
    suspend fun confirmWithPasskey(): Unit = error("Not supported by this fixture")
    /** Connects a service the same way, after a step-up. */
    suspend fun connect(provider: String): Unit = error("Not supported by this fixture")
    suspend fun signInMethods(): SignInMethods = error("Not supported by this fixture")
    /** One `unlink.php` POST after a step-up. */
    suspend fun disconnect(provider: String): Unit = error("Not supported by this fixture")
    /** The first password of an account that has none: like a change, with a step-up instead of the current one. */
    suspend fun setPassword(next: String): PasswordChange = error("Not supported by this fixture")
    /** One `account/recovery-key.php` POST; the confirmed date reaches the session state, the key only the caller. */
    suspend fun createRecoveryKey(): CreatedRecoveryKey
    /**
     * The Unknown re-read: one ordinary, generation-fenced session refresh, then the adopted status. Null when the refresh
     * was skipped (busy) or failed, which means unresolved; never a raw GET whose CSRF the session doesn't adopt.
     */
    suspend fun recoveryKeyAfterRefresh(): RecoveryKeyStatus? = null
    /**
     * Delete account: one `account/close.php` POST, never resent (D1). Returns the typed outcome; only a live session's
     * `403 step_up_required` is thrown, for `withStepUp`.
     */
    suspend fun closeAccount(): ClosureResult = error("Not supported by this fixture")
    /** One `password.php` POST, never resent. Once started it always settles, even if the caller is cancelled. */
    suspend fun changePassword(current: String, next: String): PasswordChange = error("Not supported by this fixture")
    /** Where the account is signed in: a GET. */
    suspend fun signInPlaces(): SignInPlaces = error("Not supported by this fixture")
    suspend fun signOutPlace(id: String): Unit = error("Not supported by this fixture")
    /** Throws `403 step_up_required` for `withStepUp`. */
    suspend fun signOutOtherPlaces(): Int = error("Not supported by this fixture")
    // Two-step sign-in (mfa.md, totp.md). Every write is one POST, never resent, and throws `403 step_up_required`.
    suspend fun twoStepStatus(): TwoStepStatus = error("Not supported by this fixture")
    suspend fun beginAuthenticator(): AuthenticatorSetup = error("Not supported by this fixture")
    /** Returns the account's first recovery codes, or none when it already has some. */
    suspend fun confirmAuthenticator(setup: AuthenticatorSetup, code: String): RecoveryCodes = error("Not supported by this fixture")
    suspend fun cancelAuthenticator(setup: AuthenticatorSetup): Unit = error("Not supported by this fixture")
    suspend fun removeAuthenticator(): Unit = error("Not supported by this fixture")
    /** The phone saves a new passkey for this account; the server doesn't know it yet. Returns the phone's reply. */
    suspend fun createPasskey(): String = error("Not supported by this fixture")
    /** Adds what [createPasskey] returned. The account's first recovery codes, or none when it already has some. */
    suspend fun addPasskey(label: String, credential: String): RecoveryCodes = error("Not supported by this fixture")
    suspend fun renamePasskey(id: Long, label: String): Unit = error("Not supported by this fixture")
    suspend fun removePasskey(id: Long): Unit = error("Not supported by this fixture")
    suspend fun replaceRecoveryCodes(): RecoveryCodes = error("Not supported by this fixture")
    /** Once started it always settles, like [changePassword]: the server replaces this phone's sign-in too. */
    suspend fun turnOffTwoStep(): SignInRenewal = error("Not supported by this fixture")
}

interface AccountOperations {
    val session: StateFlow<SessionState>
    suspend fun open(): AccountAccess
    /** Go there or Not now on "didn't reach this phone": the notice ends for this runtime (PL O4a2b). */
    suspend fun dismissRecoveryKeyNotice(expected: SessionState) {}
    /** "Password changed" was read: the notice leaves memory. */
    suspend fun dismissPasswordChanged(expected: SessionState) {}
    /** Check after an Unknown deletion: one session read, never a resend (D1, TL C2). */
    suspend fun checkClosure() {}
    /** Done on a deletion outcome, or starting again after "wasn't deleted": it leaves memory (D1, TL C4). */
    suspend fun dismissClosure() {}
}

/** Only a definite server step-up rejection permits one retry, never an ambiguous write. */
internal suspend fun <T> withStepUp(operation: suspend () -> T, verify: suspend () -> Unit): T {
    try { return operation() }
    catch (failure: ApiFailure) {
        if (failure.status != 403 || failure.code != "step_up_required") throw failure
    }
    verify()
    return operation()
}
