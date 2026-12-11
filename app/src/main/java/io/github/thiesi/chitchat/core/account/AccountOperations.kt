package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.flow.StateFlow

/** [totpUsable] (#436): MFA is on and the status's `totp.enabled` and `totp.available` are both true. */
data class VerificationMethods(val mfaEnabled: Boolean, val hasPassword: Boolean, val recoveryCodesRemaining: Int,
    val totpUsable: Boolean = false)

/** The step-up dialog's proof (#436). PASSWORD and RECOVERY_CODE keep their pre-#436 calls and checks. */
enum class StepUpProof { PASSWORD, RECOVERY_CODE, TOTP }

/** Whether [methods] allow [proof] at all; a VM refuses (sends nothing) otherwise. */
fun StepUpProof.allowedBy(methods: VerificationMethods): Boolean = when (this) {
    StepUpProof.PASSWORD -> !methods.mfaEnabled && methods.hasPassword
    StepUpProof.RECOVERY_CODE -> methods.mfaEnabled && methods.recoveryCodesRemaining > 0
    StepUpProof.TOTP -> methods.mfaEnabled && methods.totpUsable
}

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
