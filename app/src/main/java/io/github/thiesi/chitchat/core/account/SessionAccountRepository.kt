package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository

internal class SessionAccountRepository(private val sessions: SessionRepository) : AccountOperations {
    override val session = sessions.state
    override suspend fun dismissRecoveryKeyNotice(expected: io.github.thiesi.chitchat.core.session.SessionState) =
        sessions.clearRecoveryKeyUndelivered(expected)
    override suspend fun dismissPasswordChanged(expected: io.github.thiesi.chitchat.core.session.SessionState) =
        sessions.dismissPasswordChanged(expected)
    override suspend fun checkClosure() = sessions.checkClosure()
    override suspend fun dismissClosure() = sessions.dismissClosure()
    override suspend fun open(): AccountAccess {
        val access = sessions.openAccess()
        return object : AccountAccess {
            override fun ensureCurrent() = sessions.ensureCurrent(access)
            override suspend fun export() = sessions.authorized(access, RateBudget.PERSONAL_DATA_EXPORT) { personalExport(access.csrf, access.userId) }
            override suspend fun verificationMethods() = sessions.authorized(access) { verificationMethods() }
            override suspend fun verifyPassword(password: String) = sessions.authorized(access, RateBudget.PRIVILEGED_STEP_UP) { verifyPassword(password, access.csrf) }
            override suspend fun createRecoveryKey(): CreatedRecoveryKey {
                val created = sessions.authorized(access, RateBudget.RECOVERY_KEY_MANAGEMENT) { createRecoveryKey(access.csrf) }
                sessions.recoveryKeyCreated(access, created.createdAt)
                return created
            }
            override suspend fun closeAccount() = sessions.closeAccount(access)
            override suspend fun changePassword(current: String, next: String) = sessions.changePassword(access, current, next)
            override suspend fun signInPlaces() = sessions.authorized(access) { signInPlaces() }
            override suspend fun signOutPlace(id: String) =
                sessions.authorized(access, RateBudget.SESSIONS_MANAGEMENT) { revokePlace(id, access.csrf) }
            override suspend fun signOutOtherPlaces() =
                sessions.authorized(access, RateBudget.SESSIONS_MANAGEMENT) { revokeOtherPlaces(access.csrf) }
            override suspend fun twoStepStatus() = sessions.authorized(access) { twoStepStatus() }
            override suspend fun beginAuthenticator() = sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { beginAuthenticator(access.csrf) }
            // Three server policies count a confirm, so its 429 keeps the session-wide wait (like verifyTotp).
            override suspend fun confirmAuthenticator(setup: AuthenticatorSetup, code: String) =
                sessions.authorized(access) { confirmAuthenticator(setup.id, code, access.csrf) }
            override suspend fun cancelAuthenticator(setup: AuthenticatorSetup) =
                sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { cancelAuthenticator(setup.id, access.csrf) }
            override suspend fun removeAuthenticator() = sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { removeAuthenticator(access.csrf) }
            override suspend fun renamePasskey(id: Long, label: String) =
                sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { renamePasskey(id, label, access.csrf) }
            override suspend fun removePasskey(id: Long) = sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { removePasskey(id, access.csrf) }
            override suspend fun replaceRecoveryCodes() = sessions.authorized(access, RateBudget.MFA_MANAGEMENT) { replaceRecoveryCodes(access.csrf) }
            override suspend fun turnOffTwoStep() = sessions.turnOffTwoStep(access)
            override suspend fun recoveryKeyAfterRefresh() = try { sessions.recoveryKeyAfterRefresh(access) }
                catch (_: io.github.thiesi.chitchat.core.network.ApiFailure) { null }
            override suspend fun verifyTotp(code: String) = sessions.authorized(access) { verifyTotp(code, access.csrf) }
            override suspend fun verifyRecovery(code: String): Int {
                val remaining = sessions.authorized(access, RateBudget.MFA_RECOVERY) { verifyRecovery(code.trim(), access.csrf) }
                sessions.recoveryConsumed(access, remaining)
                return remaining
            }
        }
    }
}
