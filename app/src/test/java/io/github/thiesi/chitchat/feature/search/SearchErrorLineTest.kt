package io.github.thiesi.chitchat.feature.search

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.busyRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #442 (h): the inline line under a failed search (PL 7548643886, narrowed for search on 2026-12-10). */
class SearchErrorLineTest {
    @Test fun refreshAndStorageRefusalsGiveNoInlineLine() {
        // message_search_session already shows for the same cause, with Search and Retry disabled.
        assertNull(searchErrorRes(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED)))
        assertNull(searchErrorRes(ApiFailure(FailureKind.STORAGE, code = LocalRefusal.SESSION_STORAGE_UNAVAILABLE)))
    }

    @Test fun stillConnectingGivesThePlainLine() {
        assertEquals(R.string.session_not_ready_plain, searchErrorRes(busyRefusal()))
        assertEquals(R.string.session_not_ready_plain, searchErrorRes(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)))
    }

    @Test fun everyOtherFailureKeepsItsLine() {
        assertEquals(R.string.message_search_validation, searchErrorRes(ApiFailure(FailureKind.HTTP, 400, "validation_error")))
        assertEquals(R.string.message_search_rate, searchErrorRes(ApiFailure(FailureKind.HTTP, 429)))
        assertEquals(R.string.message_search_access_lost, searchErrorRes(ApiFailure(FailureKind.HTTP, 403, "forbidden")))
        assertEquals(R.string.message_search_access_lost, searchErrorRes(ApiFailure(FailureKind.HTTP, 404)))
        assertEquals(R.string.message_search_incompatible, searchErrorRes(ApiFailure(FailureKind.INCOMPATIBLE)))
        // The server's csrf_failed and a phone storage failure without the refusal's code keep the general line.
        assertEquals(R.string.message_search_error, searchErrorRes(ApiFailure(FailureKind.HTTP, 403, "csrf_failed")))
        assertEquals(R.string.message_search_error, searchErrorRes(ApiFailure(FailureKind.STORAGE)))
        assertEquals(R.string.message_search_error, searchErrorRes(ApiFailure(FailureKind.NETWORK)))
        assertEquals(R.string.message_search_error, searchErrorRes(ApiFailure(FailureKind.EXPIRED)))
    }
}
