package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.SessionPhase
import org.junit.Assert.assertEquals
import org.junit.Test

/** #426 (PL): the top error line names Refresh session only in the phases where that button is on screen. */
class AuthErrorTextTest {
    private val network = ApiFailure(FailureKind.NETWORK)
    private val timeout = ApiFailure(FailureKind.TIMEOUT)
    private val csrf = ApiFailure(FailureKind.HTTP, 403, "csrf_failed")
    private val local = ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED)

    @Test fun theMfaStepNeverNamesRefreshSession() {
        // A dropped recovery-code POST keeps refreshRequired (mfa/login-recovery rotates the session); its action is
        // mfa_restart_needed's "Cancel this attempt", and the form has no Refresh session.
        for (failure in listOf(network, timeout))
            assertEquals(R.string.network_error_unconfirmed, authErrorText(failure, SessionPhase.PENDING_MFA, refreshRequired = true))
        for (failure in listOf(csrf, local))
            assertEquals(R.string.session_refresh_needed_short, authErrorText(failure, SessionPhase.PENDING_MFA, refreshRequired = true))
    }

    @Test fun phasesWithRefreshSessionNameIt() {
        for (phase in listOf(SessionPhase.ANONYMOUS, SessionPhase.AUTHENTICATED)) {
            assertEquals(R.string.network_error_refresh, authErrorText(network, phase, refreshRequired = true))
            assertEquals(R.string.session_refresh_needed, authErrorText(csrf, phase, refreshRequired = true))
        }
    }

    /** ANONYMOUS shows Refresh session only while a refresh is needed; a refusal still shown after that names no button. */
    @Test fun anonymousNamesRefreshSessionOnlyWhileItsButtonShows() {
        assertEquals(R.string.session_refresh_needed_short, authErrorText(csrf, SessionPhase.ANONYMOUS, refreshRequired = false))
        assertEquals(R.string.session_refresh_needed_short, authErrorText(local, SessionPhase.ANONYMOUS, refreshRequired = false))
        assertEquals(R.string.session_refresh_needed, authErrorText(csrf, SessionPhase.AUTHENTICATED, refreshRequired = false))
    }

    @Test fun phasesWithoutItStateWhatsTrue() {
        for (phase in listOf(SessionPhase.INVALIDATED, SessionPhase.GUEST, SessionPhase.SIGNED_OUT)) {
            assertEquals(R.string.network_error_unconfirmed, authErrorText(network, phase, refreshRequired = true))
            assertEquals(R.string.session_refresh_needed_short, authErrorText(csrf, phase, refreshRequired = true))
        }
    }

    /** A 401 and the live stream carry the same code; any other ended sign-in keeps the plain line. */
    @Test fun signedOutFromAnotherDeviceSaysSo() {
        for (failure in listOf(ApiFailure(FailureKind.EXPIRED, code = "session_revoked"), ApiFailure(FailureKind.HTTP, 401, "session_revoked")))
            assertEquals(R.string.session_revoked, authErrorText(failure, SessionPhase.INVALIDATED, refreshRequired = false))
        for (failure in listOf(ApiFailure(FailureKind.EXPIRED), ApiFailure(FailureKind.HTTP, 401, "authentication_required")))
            assertEquals(R.string.session_expired, authErrorText(failure, SessionPhase.INVALIDATED, refreshRequired = false))
    }

    @Test fun noRefreshNeededMeansThePlainNetworkLine() {
        for (phase in SessionPhase.entries) assertEquals(R.string.network_error, authErrorText(network, phase, refreshRequired = false))
    }
}
