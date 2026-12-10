package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #426 B (PL, TL): where a registration refusal shows. Field refusals sit under their field, every other refusal of the
 * form first in the block above Create, and everything else stays on the screen's top line, as before.
 */
class RegistrationRefusalPlaceTest {
    /** A refusal register() published: [SessionState.registrationRefusal] is the same object as the error. */
    private fun register(failure: ApiFailure?, phase: SessionPhase = SessionPhase.ANONYMOUS, flow: AuthFlow = AuthFlow.REGISTER) =
        SessionState(phase = phase, authFlow = flow, error = failure, registrationRefusal = failure, registrationAttempt = 1)
    /** A failure from preparing a check: with no tap yet, or after a tapped refusal whose line it replaced. */
    private fun prepare(failure: ApiFailure, earlierRefusal: ApiFailure? = null) = SessionState(phase = SessionPhase.ANONYMOUS,
        authFlow = AuthFlow.REGISTER, error = failure, registrationRefusal = earlierRefusal,
        registrationAttempt = if (earlierRefusal == null) 0 else 1)
    private fun http(status: Int, code: String?) = ApiFailure(FailureKind.HTTP, status, code)

    @Test fun fieldRefusalsGoUnderTheirField() {
        assertEquals(RefusalPlace.USERNAME, register(http(409, "username_taken")).registrationRefusalPlace())
        assertEquals(RefusalPlace.USERNAME, register(http(400, "invalid_username")).registrationRefusalPlace())
        assertEquals(RefusalPlace.PASSWORD, register(http(400, "weak_password")).registrationRefusalPlace())
        assertEquals(RefusalPlace.BIRTH_DATE, register(http(400, "invalid_birth_date")).registrationRefusalPlace())
    }

    @Test fun otherRefusalsOfTheFormGoInTheBlockAboveCreate() {
        val block = listOf(
            http(400, "registration_too_fast"), http(400, "registration_challenge_expired"),
            http(400, "registration_challenge_missing"), http(400, "registration_challenge_failed"),
            http(400, "registration_rejected"),
            http(409, "rules_version_outdated"), http(403, "rules_acceptance_required"),
            http(400, "validation_error"), http(400, null), http(403, "forbidden"), http(404, null),
            // #445 (TL, PL): register.php's own 429 is definite, its wait in the block, no top countdown.
            http(429, "rate_limited"), ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 120), http(429, null),
        )
        for (failure in block) assertEquals(failure.code, RefusalPlace.BLOCK, register(failure).registrationRefusalPlace())
    }

    @Test fun transportSessionWaitsAndClosedSignUpStayOnTheTopLine() {
        val top = listOf(
            ApiFailure(FailureKind.NETWORK), ApiFailure(FailureKind.TIMEOUT), ApiFailure(FailureKind.STORAGE),
            ApiFailure(FailureKind.TLS), ApiFailure(FailureKind.REDIRECT), ApiFailure(FailureKind.INCOMPATIBLE),
            ApiFailure(FailureKind.EXPIRED),
            http(403, "csrf_failed"),
            ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED),
            ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY),
            ApiFailure(FailureKind.STORAGE, code = LocalRefusal.SESSION_STORAGE_UNAVAILABLE),
            http(401, null), http(503, null), http(500, null), http(503, "service_unavailable"),
            http(403, "registration_disabled"),
        )
        for (failure in top) {
            assertNull("${failure.kind} ${failure.status} ${failure.code}", register(failure).registrationRefusalPlace())
            assertFalse(register(failure).registrationOwnsError())
        }
        // registration_unknown isn't an error at all: registrationMayHaveSucceeded keeps its own top line.
        assertFalse(register(null).copy(registrationMayHaveSucceeded = true).registrationOwnsError())
    }

    /**
     * TL, PL: a failure from preparing a check never has a field or block place, at form open (no tap) or in the fresh
     * check after a tapped refusal or the expired proof, whatever its code; it stays on the top line. The solver's 408
     * is null even if it were ever published by register().
     */
    @Test fun preparationFailuresStayOnTheTopLine() {
        val timeout = http(408, "registration_challenge_timeout")
        val expired = http(400, "registration_challenge_expired")
        assertNull("408 on the first prepare, no tap", prepare(timeout).registrationRefusalPlace())
        assertNull("408 in the fresh check after a tap", prepare(timeout, http(409, "username_taken")).registrationRefusalPlace())
        assertNull("408 in the fresh check after the expired proof", prepare(timeout, expired).registrationRefusalPlace())
        assertNull("408 from register itself", register(timeout).registrationRefusalPlace())
        for (failure in listOf(http(500, "internal_error"), http(400, "invalid_json"), http(400, null), http(404, null),
            http(429, "rate_limited"), ApiFailure(FailureKind.NETWORK), http(409, "username_taken"), http(400, "weak_password"),
            http(400, "registration_too_fast"), http(400, "registration_challenge_failed"))) {
            assertNull("${failure.status} ${failure.code}, first prepare", prepare(failure).registrationRefusalPlace())
            assertNull("${failure.status} ${failure.code}, after a tap", prepare(failure, expired).registrationRefusalPlace())
        }
        // An equal but different object is still not register()'s refusal.
        assertNull(prepare(http(409, "username_taken"), http(409, "username_taken")).registrationRefusalPlace())
    }

    @Test fun theSolversTimeoutHasItsOwnTopLineString() {
        assertEquals(io.github.thiesi.chitchat.R.string.registration_check_timeout,
            authErrorText(http(408, "registration_challenge_timeout"), SessionPhase.ANONYMOUS, refreshRequired = false))
    }

    /** TL, PL: "wasn't created" only from register()'s own refusal; any other registration_* code is neutral by the row. */
    @Test fun anUnownedRegistrationCodeOnTheTopLineIsNeutralAndNamesOnlyAShownControl() {
        fun at(state: SessionState) = registrationTopLineText(state.error!!, state)
        val failed = http(400, "registration_challenge_failed")
        // A preparation failure: FAILED, with the Refresh anti-bot check row.
        assertEquals(io.github.thiesi.chitchat.R.string.registration_check_timeout,
            at(prepare(failed).copy(registration = RegistrationPreparation.FAILED)))
        // register() with a 401 carrying one: a definite reply, so a fresh check follows (PREPARING, then READY): no row.
        val unauthorized = http(401, "registration_challenge_failed")
        for (no in listOf(RegistrationPreparation.PREPARING, RegistrationPreparation.READY))
            assertEquals(no.name, io.github.thiesi.chitchat.R.string.registration_check_resubmit, at(register(unauthorized).copy(registration = no)))
        // The same error after that fresh check failed: FAILED, the row is back.
        assertEquals(io.github.thiesi.chitchat.R.string.registration_check_timeout,
            at(register(unauthorized).copy(registration = RegistrationPreparation.FAILED)))
        // register() with a 5xx carrying one: uncertain, FAILED (registration_unknown shows beside it).
        val unknown = register(http(502, "registration_rejected")).copy(registration = RegistrationPreparation.FAILED,
            registrationMayHaveSucceeded = true)
        assertNull(unknown.registrationRefusalPlace())
        assertEquals(io.github.thiesi.chitchat.R.string.registration_check_timeout, at(unknown))
        // An unowned registration_too_fast is neutral too.
        assertEquals(io.github.thiesi.chitchat.R.string.registration_check_timeout,
            at(prepare(http(400, "registration_too_fast")).copy(registration = RegistrationPreparation.IDLE)))
        // register()'s own refusal keeps "wasn't created" (the block's line), and other codes keep their mapping.
        for (owned in listOf(failed, http(400, "registration_too_fast")))
            assertNull(owned.code, at(register(owned).copy(registration = RegistrationPreparation.READY)))
        for (other in listOf(http(403, "registration_disabled"), http(429, "registration_rate_limited"),
            http(503, "registration_unavailable"), http(409, "username_taken"), ApiFailure(FailureKind.NETWORK)))
            assertNull("${other.status} ${other.code}", at(prepare(other).copy(registration = RegistrationPreparation.FAILED)))
        // Sign-in and other flows are untouched.
        assertNull(at(prepare(failed).copy(authFlow = AuthFlow.SIGN_IN, registration = RegistrationPreparation.FAILED)))
    }

    /** The PL's D: one bring's rect from the sizes at the bring (null brings the whole Column). */
    @Test fun theBringFitsTheColumnOrEndsAtTheLineOrStartsAtALongLine() {
        assertNull("fits", refusalBringRect(320f, 152f, 116f, 36f, 284f))
        assertNull("exactly fits", refusalBringRect(320f, 284f, 116f, 36f, 284f))
        assertEquals("taller: the viewport-high slice ending at the line's bottom",
            androidx.compose.ui.geometry.Rect(0f, 86f, 320f, 348f), refusalBringRect(320f, 348f, 92f, 256f, 262f))
        assertEquals("the line alone taller: the viewport-high slice from its top",
            androidx.compose.ui.geometry.Rect(0f, 92f, 320f, 354f), refusalBringRect(320f, 400f, 92f, 308f, 262f))
        assertNull("no viewport measured", refusalBringRect(320f, 348f, 92f, 256f, 0f))
    }

    @Test fun signInResetAndOtherPhasesAreUntouched() {
        val taken = http(409, "username_taken")
        assertTrue(register(taken).registrationOwnsError())
        for (flow in listOf(AuthFlow.SIGN_IN, AuthFlow.RESET, AuthFlow.RESTORE))
            assertFalse(flow.name, register(taken, flow = flow).registrationOwnsError())
        // #445 guard: Sign in's (and every other flow's) 429 stays on the top line with its countdown.
        for (flow in listOf(AuthFlow.SIGN_IN, AuthFlow.RESET, AuthFlow.RESTORE))
            assertFalse(flow.name, register(http(429, "rate_limited"), flow = flow).registrationOwnsError())
        for (phase in SessionPhase.entries.filter { it != SessionPhase.ANONYMOUS })
            assertFalse(phase.name, register(taken, phase = phase).registrationOwnsError())
    }
}
