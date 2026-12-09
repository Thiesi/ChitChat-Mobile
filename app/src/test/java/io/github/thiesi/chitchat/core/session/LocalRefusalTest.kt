package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #426: the local refusal names the reason at throw time (PL copy 2-4), never the server's csrf_failed. */
class LocalRefusalTest {
    private val base = SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED)

    @Test fun storageThenRefreshThenTheWaitThenStillConnecting() {
        val all = base.copy(storageWarning = true, refreshRequired = true, retryAtMillis = 2_000, busy = true)
        assertEquals(FailureKind.STORAGE, all.notReadyFailure(1_000).kind)
        val refresh = all.copy(storageWarning = false).notReadyFailure(1_000)
        assertEquals(LocalRefusal.SESSION_REFRESH_REQUIRED, refresh.code); assertNull(refresh.status)
        val wait = all.copy(storageWarning = false, refreshRequired = false).notReadyFailure(1_000)
        assertEquals(429, wait.status); assertNull(wait.code)
        val busy = all.copy(storageWarning = false, refreshRequired = false, retryAtMillis = 0).notReadyFailure(1_000)
        assertEquals(LocalRefusal.SESSION_NOT_READY, busy.code); assertNull(busy.status)
        for (failure in listOf(refresh, wait, busy)) assertFalse(failure.code == "csrf_failed")
    }

    @Test fun refreshSessionEndsTheServersRefusalAndTheLocalOne() {
        assertTrue(ApiFailure(FailureKind.HTTP, 403, "csrf_failed").needsSessionRefresh())
        assertTrue(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED).needsSessionRefresh())
        assertFalse(ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY).needsSessionRefresh())
        assertFalse(ApiFailure(FailureKind.STORAGE).needsSessionRefresh())
    }

    /** #428: only the app's own refusals before a request are local; server answers and a file sink's STORAGE are not. */
    @Test fun onlyTheAppsOwnRefusalsAreLocal() {
        val flagged = listOf(base.copy(refreshRequired = true), base.copy(storageWarning = true), base).map { it.flagRefusal() }
        assertEquals(listOf(LocalRefusal.SESSION_REFRESH_REQUIRED, LocalRefusal.SESSION_STORAGE_UNAVAILABLE,
            LocalRefusal.SESSION_NOT_READY), flagged.map { it.code })
        for (failure in flagged) { assertTrue(failure.isLocalRefusal()); assertNull("Never a server status", failure.status) }
        assertEquals(FailureKind.STORAGE, flagged[1].kind)
        for (failure in listOf(ApiFailure(FailureKind.HTTP, 403, "csrf_failed"), ApiFailure(FailureKind.STORAGE),
            ApiFailure(FailureKind.HTTP, 429), ApiFailure(FailureKind.HTTP, 429, "rate_limited", 5, localGate = true),
            ApiFailure(FailureKind.EXPIRED), ApiFailure(FailureKind.NETWORK)))
            assertFalse(failure.isLocalRefusal())
    }
}
