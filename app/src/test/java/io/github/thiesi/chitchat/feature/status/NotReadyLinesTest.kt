package io.github.thiesi.chitchat.feature.status

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.guidelinesFailureRes
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.busyRefusal
import io.github.thiesi.chitchat.feature.account.accountErrorRes
import io.github.thiesi.chitchat.feature.account.exportErrorRes
import io.github.thiesi.chitchat.feature.account.ignoreErrorRes
import io.github.thiesi.chitchat.feature.account.typingErrorRes
import io.github.thiesi.chitchat.feature.notifications.notificationErrorRes
import io.github.thiesi.chitchat.feature.profile.profileErrorRes
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #442 (PL J 3): every not-ready refusal (the busy one with sessionBusy, and the token-less or policy-less one without)
 * reaches each site's ruled line, never session_expired or session_not_available; a real expiry or 401 is unchanged.
 */
class NotReadyLinesTest {
    private val notReady = listOf("busy" to busyRefusal(), "plain" to ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY))
    private val sites: List<Triple<String, (ApiFailure) -> Int, Int>> = listOf(
        Triple("ignore", ::ignoreErrorRes, R.string.session_not_ready),
        Triple("typing", ::typingErrorRes, R.string.session_not_ready),
        Triple("guidelines", ::guidelinesFailureRes, R.string.session_not_ready),
        Triple("account", { f -> accountErrorRes(f) }, R.string.session_not_ready),
        Triple("account dialog", { f -> accountErrorRes(f, refreshShown = false) }, R.string.session_not_ready),
        Triple("export", ::exportErrorRes, R.string.export_not_ready),
        Triple("notifications", ::notificationErrorRes, R.string.session_not_ready_plain),
        Triple("profile", ::profileErrorRes, R.string.session_not_ready_plain))

    @Test fun eachNotReadyRefusalReachesItsSitesRuledLine() {
        for ((site, mapper, line) in sites) for ((name, failure) in notReady)
            assertEquals("$site, $name", line, mapper(failure))
    }

    @Test fun aRealExpiryOrUnauthorizedKeepsTodaysLine() {
        val expected = mapOf("ignore" to R.string.session_expired, "typing" to R.string.session_not_available,
            "guidelines" to R.string.session_expired, "account" to R.string.session_not_available,
            "account dialog" to R.string.session_not_available, "export" to R.string.session_not_available,
            "notifications" to R.string.session_expired, "profile" to R.string.session_expired)
        for ((site, mapper, _) in sites)
            for (failure in listOf(ApiFailure(FailureKind.EXPIRED), ApiFailure(FailureKind.HTTP, 401, "unauthorized")))
                assertEquals("$site, ${failure.kind} ${failure.status}", expected.getValue(site), mapper(failure))
    }
}
