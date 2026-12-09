package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind

/**
 * #426: the app's own refusals before any request, never sent and never the server's `csrf_failed`. Each names why the
 * session wasn't ready when the refusal was made, so the screen's line is true (PL copy 2–4).
 */
internal object LocalRefusal {
    /** The wait for a ready session ended with it still busy (connecting or refreshing). Nothing was sent. */
    const val SESSION_NOT_READY = "session_not_ready"
    /** The session needs a refresh (a real server `csrf_failed`, or an ambiguous registration or reset). */
    const val SESSION_REFRESH_REQUIRED = "session_refresh_required"
}

/**
 * The refusal for a session that isn't ready, chosen by the reason at throw time: storage first (its own line), then a
 * needed refresh, then the session-wide wait (a plain 429, as before), otherwise still connecting.
 */
internal fun SessionState.notReadyFailure(nowMillis: Long = System.currentTimeMillis()): ApiFailure = when {
    storageWarning -> ApiFailure(FailureKind.STORAGE)
    refreshRequired -> ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED)
    retryAtMillis > nowMillis -> ApiFailure(FailureKind.HTTP, 429)
    else -> ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)
}

/** A server `csrf_failed` or the local refusal while a refresh is needed: both are ended by Refresh session. */
internal /**
 * #426/#439: the server's CSRF refusal. The backend checks the token before any work, so nothing was written; like the app's
 * own refusals before a request, it leaves a conversation's history as current as it was (Send stays offered).
 */
fun ApiFailure.isCsrfRefusal() = status == 403 && code == "csrf_failed"

fun ApiFailure.needsSessionRefresh() = code == "csrf_failed" || code == LocalRefusal.SESSION_REFRESH_REQUIRED
