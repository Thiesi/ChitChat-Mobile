package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * #430: a start that failed in transit (no network, a timeout) is retried by itself, once per trigger: a genuine
 * foreground return or the phone reconnecting (see [NetworkReturns]). The one predicate for both that trigger and the
 * "ChitChat will try again" line, so the line never claims a retry that won't happen. Never for a server refusal (5xx,
 * 429 with its wait, 401), TLS (a captive portal changes validation, not availability), storage or an ended session.
 */
fun SessionState.retriesAutomatically(): Boolean = phase == SessionPhase.INVALIDATED && !storageWarning &&
    error?.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT)

/** The server couldn't be asked, so nothing says this sign-in ended: no connection, an unsafe one, or a busy or failing server. */
fun SessionState.serverUnreachable(): Boolean = phase == SessionPhase.INVALIDATED && !storageWarning && error?.let {
    it.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.TLS) || it.status == 429 || (it.status ?: 0) >= 500
} == true

/**
 * #430: the phone reconnecting, as edges only. It holds nothing until the first availability value after each start of
 * the process's foreground period, and that value is the baseline, never an edge. Only a later change from unavailable to
 * available emits. A stop resets it to unknown, so a return never counts as a reconnect. The values come from the
 * realtime runtime's existing callback, which exists only while the app is in the foreground: no new registration, timer
 * or background work.
 */
class NetworkReturns {
    private var last: Boolean? = null
    private val edges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val returns: SharedFlow<Unit> = edges.asSharedFlow()

    /** Each availability value the runtime delivers (main thread). */
    fun available(value: Boolean) {
        val previous = last
        last = value
        if (previous == false && value) edges.tryEmit(Unit)
    }

    /** The app left the foreground: the next value is a new baseline. */
    fun stopped() { last = null }
}
