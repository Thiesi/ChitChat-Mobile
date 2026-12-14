package io.github.thiesi.chitchat.core.ui

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.busyRefusal
import org.junit.Assert.*
import org.junit.Test

class AttachmentSendFailureTest {
    private fun http(status: Int, code: String? = null, retry: Long? = null, max: Long? = null) =
        ApiFailure(FailureKind.HTTP, status, code, retry, max)

    @Test fun definiteOutcomesKeepTheServersMeaning() {
        assertEquals(5L, (attachmentSendFailure(http(413, "attachment_too_large", max = 5), false) as AttachmentSendFailure.TooLarge).maxBytes)
        // A proxy's non-JSON 413 is still a definite size refusal, with an unknown limit.
        assertNull((attachmentSendFailure(http(413), false) as AttachmentSendFailure.TooLarge).maxBytes)
        assertSame(AttachmentSendFailure.TypeRefused, attachmentSendFailure(http(415, "attachment_type_not_allowed"), false))
        assertSame(AttachmentSendFailure.TypeRefused, attachmentSendFailure(http(415, "attachment_type_unknown"), false))
        assertSame(AttachmentSendFailure.Empty, attachmentSendFailure(http(400, "attachment_empty"), false))
        assertEquals(90L, (attachmentSendFailure(http(429, "rate_limited", retry = 90), false) as AttachmentSendFailure.RateLimited).retryAfterSeconds)
        assertNull((attachmentSendFailure(http(429, "rate_limited"), false) as AttachmentSendFailure.RateLimited).retryAfterSeconds)
        assertSame(AttachmentSendFailure.Membership, attachmentSendFailure(http(403, "membership_required"), false))
        assertSame("404 room_not_found is its own definite refusal (ChitChat #326)",
            AttachmentSendFailure.RoomUnavailable, attachmentSendFailure(http(404, "room_not_found"), false))
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(http(400, "validation_error"), false))
        assertSame(AttachmentSendFailure.Unavailable, attachmentSendFailure(http(403, "direct_message_unavailable"), false))
        assertSame(AttachmentSendFailure.UsernameChange, attachmentSendFailure(http(403, "username_change_required"), false)) // #438
        assertSame(AttachmentSendFailure.NotAllowed, attachmentSendFailure(http(403, "upload_trust_required"), false)) // #496
        assertSame("#496: the app's own refusal reads the same, never the session's not-ready line", AttachmentSendFailure.NotAllowed,
            attachmentSendFailure(ApiFailure(FailureKind.HTTP, code = io.github.thiesi.chitchat.core.session.LocalRefusal.UPLOADS_NOT_ALLOWED), false))
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(http(403, "forbidden"), false))
    }

    @Test fun onlyStatuslessTransportFailuresReadAsNotSent() {
        // These reach the card only when the body was provably incomplete; otherwise the state is UNKNOWN.
        listOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.TLS).forEach {
            assertSame(AttachmentSendFailure.NotSent, attachmentSendFailure(ApiFailure(it), false))
        }
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(http(502), false))
    }

    @Test fun policyBlockWinsAndNoErrorMeansNoLine() {
        assertSame(AttachmentSendFailure.PolicyChanged, attachmentSendFailure(http(413), true))
        assertNull(attachmentSendFailure(null, false))
    }

    @Test fun issue442FTheAppsOwnRefusalBeforeTheUploadIsLocalRefusedNeverRejected() {
        for (failure in listOf(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED),
            ApiFailure(FailureKind.STORAGE, code = LocalRefusal.SESSION_STORAGE_UNAVAILABLE),
            ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY), busyRefusal())) {
            val mapped = attachmentSendFailure(failure, false)
            assertTrue("${failure.code}", mapped is AttachmentSendFailure.LocalRefused)
            assertSame("The screen words the same failure", failure, (mapped as AttachmentSendFailure.LocalRefused).failure)
        }
        // A policy block still wins over everything.
        assertSame(AttachmentSendFailure.PolicyChanged,
            attachmentSendFailure(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY), true))
    }

    @Test fun issue442FOtherRefusalsKeepTheirMeaning() {
        // Guards: the local budget gate is a 429 (RateLimited), a dropped connection is NotSent, the server's own
        // csrf_failed and an unknown code stay Rejected, and a phone storage failure without the code is not local.
        val gate = ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 40, localGate = true,
            gatedBudget = RateBudget.values().first())
        assertEquals(40L, (attachmentSendFailure(gate, false) as AttachmentSendFailure.RateLimited).retryAfterSeconds)
        assertSame(AttachmentSendFailure.NotSent, attachmentSendFailure(ApiFailure(FailureKind.NETWORK), false))
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(http(403, "csrf_failed"), false))
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(http(400, "validation_error"), false))
        assertSame(AttachmentSendFailure.Rejected, attachmentSendFailure(ApiFailure(FailureKind.STORAGE), false))
        assertTrue(attachmentSendFailure(http(413, "attachment_too_large", max = 5), false) is AttachmentSendFailure.TooLarge)
    }

    @Test fun captionLimitCountsTrimmedCodePoints() {
        assertFalse(captionTooLong(" " + "a".repeat(4_000) + "\n"))
        assertTrue(captionTooLong("a".repeat(4_001)))
        assertFalse(captionTooLong("📎".repeat(4_000)))
    }
}
