package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.LocalRefusal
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
    private fun register(failure: ApiFailure?, phase: SessionPhase = SessionPhase.ANONYMOUS, flow: AuthFlow = AuthFlow.REGISTER) =
        SessionState(phase = phase, authFlow = flow, error = failure)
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
            http(400, "registration_rejected"), http(408, "registration_challenge_timeout"),
            http(409, "rules_version_outdated"), http(403, "rules_acceptance_required"),
            http(400, "validation_error"), http(400, null), http(403, "forbidden"), http(404, null),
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
            http(401, null), http(429, "rate_limited"), http(503, null), http(500, null),
            http(403, "registration_disabled"),
        )
        for (failure in top) {
            assertNull("${failure.kind} ${failure.status} ${failure.code}", register(failure).registrationRefusalPlace())
            assertFalse(register(failure).registrationOwnsError())
        }
        // registration_unknown isn't an error at all: registrationMayHaveSucceeded keeps its own top line.
        assertFalse(register(null).copy(registrationMayHaveSucceeded = true).registrationOwnsError())
    }

    @Test fun signInResetAndOtherPhasesAreUntouched() {
        val taken = http(409, "username_taken")
        assertTrue(register(taken).registrationOwnsError())
        for (flow in listOf(AuthFlow.SIGN_IN, AuthFlow.RESET, AuthFlow.RESTORE))
            assertFalse(flow.name, register(taken, flow = flow).registrationOwnsError())
        for (phase in SessionPhase.entries.filter { it != SessionPhase.ANONYMOUS })
            assertFalse(phase.name, register(taken, phase = phase).registrationOwnsError())
    }
}
