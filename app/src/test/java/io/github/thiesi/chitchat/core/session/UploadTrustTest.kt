package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.feature.account.accountErrorRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #496 (upload-trust.md): how `session.php`'s `uploads_allowed` is read, and the refusals that carry its meaning. */
class UploadTrustTest {
    private fun body(value: String?) = if (value == null) """{"csrf_token":"x"}""" else """{"csrf_token":"x","uploads_allowed":$value}"""

    @Test fun onlyExactlyTrueAllowsUploads() {
        for (version in listOf("3.24.0", "3.10.0", null)) {
            assertTrue(uploadsAllowed(body("true"), version))
            for (value in listOf("false", "null", "\"true\"", "1", "{}", "[true]"))
                assertFalse("$value on $version", uploadsAllowed(body(value), version))
        }
    }

    @Test fun aMissingFieldIsNotAllowedOnlyWhereTheSettingExists() {
        assertFalse("3.24.0 always sends it, so missing is not allowed", uploadsAllowed(body(null), "3.24.0"))
        assertFalse(uploadsAllowed(body(null), "3.24.1-beta"))
        assertFalse(uploadsAllowed(body(null), "4.0.0"))
        assertTrue("An older server has no such setting: uploads stay as they were", uploadsAllowed(body(null), "3.23.9"))
        assertTrue(uploadsAllowed(body(null), "3.10.0"))
        assertTrue("An unreadable version is treated as older", uploadsAllowed(body(null), null))
        assertTrue(uploadsAllowed(body(null), "next"))
        assertFalse("A body that isn't an object allows nothing", uploadsAllowed("[]", "3.10.0"))
        assertFalse(uploadsAllowed("not json", "3.10.0"))
    }

    @Test fun theSettingStartsAt3240() {
        assertFalse(uploadTrustServer("3.23.99"))
        assertTrue(uploadTrustServer("3.24.0"))
        assertTrue(uploadTrustServer("3.100.0"))
        assertFalse(uploadTrustServer("2.99.99"))
        assertFalse(uploadTrustServer(null))
    }

    @Test fun onlyTheExactRefusalReadsAsUploadTrust() {
        assertTrue(ApiFailure(FailureKind.HTTP, 403, "upload_trust_required").isUploadTrustRefusal())
        assertTrue("The app's own refusal before any request", ApiFailure(FailureKind.HTTP, code = LocalRefusal.UPLOADS_NOT_ALLOWED).isUploadTrustRefusal())
        assertFalse(ApiFailure(FailureKind.HTTP, 403, "forbidden").isUploadTrustRefusal())
        assertFalse(ApiFailure(FailureKind.HTTP, 400, "upload_trust_required").isUploadTrustRefusal())
        assertFalse("A server can't claim the local code", ApiFailure(FailureKind.HTTP, 403, LocalRefusal.UPLOADS_NOT_ALLOWED).isUploadTrustRefusal())
        assertFalse(ApiFailure(FailureKind.HTTP, code = LocalRefusal.UPLOADS_NOT_ALLOWED).isLocalRefusal())
    }

    @Test fun aRefusedPictureSaysWhy() {
        assertEquals(R.string.picture_not_allowed, accountErrorRes(ApiFailure(FailureKind.HTTP, 403, "upload_trust_required")))
        assertEquals(R.string.request_rejected, accountErrorRes(ApiFailure(FailureKind.HTTP, 403, "forbidden")))
    }
}
