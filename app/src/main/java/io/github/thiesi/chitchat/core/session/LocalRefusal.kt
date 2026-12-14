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
    /**
     * #428: the session couldn't be saved on this phone. Its kind stays [FailureKind.STORAGE] (every screen's storage
     * line); the code tells this refusal before a request apart from a file write that failed after one.
     */
    const val SESSION_STORAGE_UNAVAILABLE = "session_storage_unavailable"
    /**
     * #496: this account may not upload (the session's `uploads_allowed` isn't true), so the upload wasn't sent. Worded
     * like the server's `403 upload_trust_required`; never one of [isLocalRefusal]'s session refusals.
     */
    const val UPLOADS_NOT_ALLOWED = "uploads_not_allowed"
}

/**
 * The refusal for a session that isn't ready, chosen by the reason at throw time: storage first (its own line), then a
 * needed refresh, then the session-wide wait (a plain 429, as before), otherwise still connecting.
 */
internal fun SessionState.notReadyFailure(nowMillis: Long = System.currentTimeMillis()): ApiFailure =
    if (!storageWarning && !refreshRequired && retryAtMillis > nowMillis) ApiFailure(FailureKind.HTTP, 429) else flagRefusal()

/**
 * #442: the refusal while the session is busy (a bootstrap or a policy write is running). Still connecting, never sent;
 * [ApiFailure.sessionBusy] lets a background sync wait for the update instead of showing it.
 */
internal fun busyRefusal(): ApiFailure = ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY, sessionBusy = true)

/** #428: the refusal for a flagged session (storage, then a needed refresh), otherwise still connecting. Never sent. */
internal fun SessionState.flagRefusal(): ApiFailure = when {
    storageWarning -> ApiFailure(FailureKind.STORAGE, code = LocalRefusal.SESSION_STORAGE_UNAVAILABLE)
    refreshRequired -> ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED)
    else -> ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)
}

/**
 * #428: one of the app's own refusals above, made before any request went out, so nothing was written. A write's
 * actor treats it as definite only while that write's own request was the call refused.
 */
internal fun ApiFailure.isLocalRefusal() = code == LocalRefusal.SESSION_NOT_READY ||
    code == LocalRefusal.SESSION_REFRESH_REQUIRED || code == LocalRefusal.SESSION_STORAGE_UNAVAILABLE

/**
 * #426/#439: the server's CSRF refusal. The backend checks the token before any work, so nothing was written; like the app's
 * own refusals before a request, it leaves a conversation's history as current as it was (Send stays offered).
 */
internal fun ApiFailure.isCsrfRefusal() = status == 403 && code == "csrf_failed"

/** A server `csrf_failed` or the local refusal while a refresh is needed: both are ended by Refresh session. */
internal fun ApiFailure.needsSessionRefresh() = code == "csrf_failed" || code == LocalRefusal.SESSION_REFRESH_REQUIRED

/** #496: the server's `403 upload_trust_required`, or the app's own refusal for the same reason before any request. */
internal fun ApiFailure.isUploadTrustRefusal() = (status == 403 && code == "upload_trust_required") ||
    (status == null && code == LocalRefusal.UPLOADS_NOT_ALLOWED)
