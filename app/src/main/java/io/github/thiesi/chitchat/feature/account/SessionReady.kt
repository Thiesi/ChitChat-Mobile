package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.notReadyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A session update on returning to the app isn't a failure: wait for it, then say what's wrong if anything is. */
internal suspend fun StateFlow<SessionState>.awaitReady(identity: AccountIdentity?): SessionState {
    if (identity == null) throw CancellationException("No account")
    val ready = withTimeoutOrNull(30_000) { first { !it.busy || it.identity() != identity } } ?: throw value.notReadyFailure()
    if (ready.identity() != identity) throw CancellationException("Session changed")
    return ready
}

/** A request may have done its work even though nothing usable came back. */
internal fun ApiFailure.answerLost() = kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.TLS, FailureKind.REDIRECT,
    FailureKind.INCOMPATIBLE, FailureKind.TOO_LARGE) || (status ?: 0) >= 500
