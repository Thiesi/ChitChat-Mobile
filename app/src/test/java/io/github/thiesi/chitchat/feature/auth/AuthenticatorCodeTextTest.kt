package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.PendingMfa
import io.github.thiesi.chitchat.core.session.PendingReset
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.feature.account.accountErrorRes
import io.github.thiesi.chitchat.feature.account.exportErrorRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #436 T2: the authenticator's lines (account-security.md, PL g) and the autofill hint (PL: the 2FA-app hint, never SMS). */
class AuthenticatorCodeTextTest {
    private val wrong = ApiFailure(FailureKind.HTTP, 403, "invalid_totp")

    @Test fun aWrongCodeHasItsOwnLineOnEveryMapper() {
        for (phase in listOf(SessionPhase.PENDING_MFA, SessionPhase.ANONYMOUS))
            assertEquals(R.string.invalid_totp, authErrorText(wrong, phase, refreshRequired = false))
        assertEquals(R.string.invalid_totp, accountErrorRes(wrong))
        assertEquals(R.string.invalid_totp, exportErrorRes(wrong))
    }

    @Test fun theUnavailableLineEndsWithARecoveryCodeOnlyWhileOneCanBeEntered() {
        assertEquals(R.string.totp_unavailable_use_recovery, totpUnavailableText(recoveryOffered = true))
        assertEquals(R.string.totp_unavailable_try_later, totpUnavailableText(recoveryOffered = false))
        val signIn = SessionState(phase = SessionPhase.PENDING_MFA)
        assertTrue("An unknown list keeps today's recovery form", signIn.recoveryCodeOffered())
        assertTrue(signIn.copy(pendingMfa = PendingMfa(setOf("recovery_code", "totp"))).recoveryCodeOffered())
        assertFalse(signIn.copy(pendingMfa = PendingMfa(setOf("totp"))).recoveryCodeOffered())
        val reset = SessionState(phase = SessionPhase.ANONYMOUS)
        assertFalse("The pending reset's own list decides", reset.copy(pendingMfa = PendingMfa(setOf("recovery_code")),
            reset = reset.reset.copy(pending = PendingReset(listOf("passkey", "totp"), null))).recoveryCodeOffered())
        assertTrue(reset.copy(reset = reset.reset.copy(pending = PendingReset(listOf("recovery_code", "totp"), null))).recoveryCodeOffered())
    }

    @Test fun theHintIsTheAuthenticatorAppsOneTimeCodeNeverSms() {
        assertEquals("2faAppOTPCode", AUTHENTICATOR_CODE_HINT)
        assertFalse(AUTHENTICATOR_CODE_HINT.contains("sms", ignoreCase = true))
    }
}
