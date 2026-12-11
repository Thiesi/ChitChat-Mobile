package io.github.thiesi.chitchat.core.realtime

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Clock
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive

/** Process-owned, memory-only coordinator. All state transitions run through a bounded mailbox. */
class RealtimeCoordinator(
    private val operations: RealtimeOperations,
    private val sessions: SessionController,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemUTC(),
    private val uuid: () -> String = { UUID.randomUUID().toString() },
    private val backoff: (Int) -> Long = { attempt ->
        val ceiling = (1_000L shl attempt.coerceIn(0, 5)).coerceAtMost(30_000)
        Random.nextLong(ceiling / 2, ceiling + 1)
    },
) : RealtimeController {
    private val mutable = MutableStateFlow(RealtimeState())
    override val state = mutable.asStateFlow()
    private val delivered = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 64)
    override val events = delivered.asSharedFlow()
    private val mailbox = Channel<() -> Unit>(64)
    private val writes = Channel<Write>(Channel.CONFLATED)
    private var identity: Identity? = null
    private var foreground = false
    private var network = true
    private var closed = false
    private var terminal = false
    /**
     * #432: the one automatic attempt after a certificate failure (foreground entry or a network change) is running. The
     * state stays ERROR with the TLS failure meanwhile, so the status slot keeps row 3 as it was (PL): only an accepted
     * Opened (LIVE) or a different failure changes it, and a failed attempt leaves it untouched.
     */
    private var certificateRetry = false
    private var eligible = false
    private var expiredRoom: Long? = null
    private var inactive = false
    private var epoch = 0L
    private var ticket = 0L
    private var connection = uuid()
    private var acquiredConnection: String? = null
    private var streamJob: Job? = null
    private var usersJob: Job? = null
    /** #438: the next automatic heartbeat after one failed in passing, and how many have failed in a row. */
    private var presenceRetry: Job? = null
    private var presenceFailures = 0
    /** A heartbeat on [connection] failed without an answer, so it may still reach the server later. */
    private var connectionUncertain = false
    private var usersDirty = false
    private var usersSequence = 0L
    private var pendingWrite: Write? = null
    private var activeWrite: Write? = null
    /** Settled resume: event ids processed above the stored position (oldest first, at most [SEEN_LIMIT]). */
    private val seen = LinkedHashSet<Long>()
    /** The last frame position on the current connection; it must never decrease within one. */
    private var connectionPosition = -1L
    /**
     * #447: the session's bootstrapSequence when the stream last broke (a failed iteration, a terminal error, the network
     * lost), or null. The next accepted Opened refreshes the session once if no bootstrap has completed since (S4's
     * revalidate, ON_START, Check again). It keeps the earliest value, so two failures before an Opened give one refresh.
     */
    private var revalidateAfter: Long? = null

    private val actor = scope.launch { for (action in mailbox) if (!closed) action() }
    private val observer = scope.launch { sessions.state.collect { execute { sessionChanged(sessions.state.value) } } }
    private val writer = scope.launch {
        for (write in writes) {
            // Never cancel a room-switch POST to start a competing POST on the same UUID.
            var valid = false
            execute {
                if (pendingWrite === write) pendingWrite = null
                valid = sessions.state.value.identity() == write.identity &&
                    (write.cleanup || (connection == write.connection && ticket == write.ticket))
                if (valid) activeWrite = write
            }
            if (!valid) continue
            try {
                val result = withTimeout(if (write.cleanup) 2_000L else 25_000L) {
                    awaitReady(write.identity)
                    execute { valid = sessions.state.value.identity() == write.identity &&
                        (write.cleanup || (connection == write.connection && ticket == write.ticket))
                        if (valid && write.room != null) acquiredConnection = write.connection
                    }
                    if (!valid) throw CancellationException("Presence target changed")
                    operations.heartbeat(write.connection, write.room, write.interacted)
                }
                execute {
                    if (write.cleanup && actualIdentity(write.identity) && acquiredConnection == write.connection)
                        acquiredConnection = null
                    if (!write.cleanup && current(write)) {
                        presenceFailures = 0; connectionUncertain = false
                        if (result.expired) expiredRoom = write.room
                        else if (write.interacted && result.roomId == write.room) expiredRoom = null
                        mutable.value = mutable.value.copy(presence = result, presenceReceivedAtMillis = clock.millis(), presenceError = null,
                            presencePhase = when { result.expired -> PresencePhase.EXPIRED
                                result.warningSeconds != null -> PresencePhase.WARNING
                                result.roomId != null -> PresencePhase.ACTIVE else -> PresencePhase.NONE })
                        if (result.expired) mutable.value = mutable.value.copy(users = emptyList(), presenceStale = true)
                        else fetchUsers()
                    }
                }
            } catch (failure: TimeoutCancellationException) { execute { presenceFailed(write, ApiFailure(FailureKind.TIMEOUT)) } }
            catch (cancelled: CancellationException) { if (!isActive) throw cancelled }
            catch (failure: ApiFailure) { execute { presenceFailed(write, failure) } }
            finally { execute { if (activeWrite === write) activeWrite = null } }
        }
    }
    private val timer = scope.launch {
        var ticks = 0
        while (isActive) {
            delay(20_000)
            execute {
                if (active()) {
                    if (++ticks % 3 == 0) reconcile()
                    if (eligible && mutable.value.presencePhase !in setOf(PresencePhase.EXPIRED, PresencePhase.ERROR)) queueWrite(false)
                }
            }
        }
    }

    fun setForeground(value: Boolean) = submit {
        if (foreground != value) {
            foreground = value
            if (!value) retirePresence()
            else { reconcile(); if (eligible && !inactive && mutable.value.presencePhase != PresencePhase.EXPIRED) queueWrite(false) }
            if (value) retryCertificate()
            transport()
        }
    }

    fun setNetworkAvailable(value: Boolean) = submit {
        if (network != value) {
            network = value
            if (!value) brokeAt() // #447: a lost network is a broken stream; its next Opened revalidates once.
            if (!value) retirePresence() // A pruned lease must not be recreated by passive connectivity restoration.
            transport()
        }
    }

    /**
     * #432: the default network changed (a handover: a different network became available while one was in use). Only
     * effect: in the foreground, a certificate failure gets its one automatic attempt. Backgrounded, nothing changes.
     */
    fun networkChanged() = submit {
        if (foreground && retryCertificate()) transport()
    }

    /** #432: a terminal TLS failure becomes the one automatic attempt; anything else (or nothing terminal) stays. */
    private fun retryCertificate(): Boolean {
        if (!terminal || mutable.value.error?.kind != FailureKind.TLS) return false
        terminal = false; certificateRetry = true
        mutable.value = mutable.value.copy(phase = RealtimePhase.ERROR) // Row 3 stays while the attempt runs.
        return true
    }

    override fun selectRoom(roomId: Long?, eligible: Boolean, interacted: Boolean) = submit {
        if (roomId != null && roomId <= 0) return@submit
        val changed = roomId != mutable.value.selectedRoomId
        val wasEligible = this.eligible
        this.eligible = roomId != null && eligible
        if (changed) {
            expiredRoom = null
            presenceRetry?.cancel(); presenceFailures = 0
            // A late heartbeat for the old room must not move this connection back to it.
            if (connectionUncertain) { connectionUncertain = false; connection = uuid(); acquiredConnection = null }
            inactive = false
            ticket++; usersSequence++; usersJob?.cancel(); usersJob = null; usersDirty = false
            mutable.value = mutable.value.copy(selectedRoomId = roomId, presence = null, users = emptyList(),
                presenceStale = true, presenceError = null, presencePhase = PresencePhase.NONE)
        }
        if (interacted) inactive = false
        if (this.eligible && (changed || !wasEligible || interacted) &&
            (mutable.value.presencePhase != PresencePhase.EXPIRED || interacted)) queueWrite(interacted)
        else if (!this.eligible && wasEligible) {
            queueCleanup(connection); usersSequence++; usersJob?.cancel(); usersJob = null; usersDirty = false
            mutable.value = mutable.value.copy(presence = null, users = emptyList(), presenceStale = true,
                presencePhase = if (expiredRoom != null) PresencePhase.EXPIRED else PresencePhase.NONE)
        }
    }

    /** Call only after a server-acknowledged send/ping, never for scrolling or draft changes. */
    override fun activity(roomId: Long) = submit {
        if (roomId == mutable.value.selectedRoomId && expiredRoom == null && !inactive) queueWrite(true)
    }
    override fun reenter(roomId: Long) = submit { if (roomId == mutable.value.selectedRoomId && eligible) { inactive = false; queueWrite(true) } }
    override fun retry() = submit {
        terminal = false; certificateRetry = false // The explicit Retry is unchanged: it shows its own connecting.
        if (active()) { reconcile(); transport(); if (eligible && mutable.value.presencePhase != PresencePhase.EXPIRED) queueWrite(false) }
    }
    override fun dismissBroadcast(id: Long) = submit { mutable.value = mutable.value.copy(broadcasts = mutable.value.broadcasts.filterNot { it.id == id }) }

    fun close() = submit {
        retirePresence(); closed = true; epoch++; streamJob?.cancel(); usersJob?.cancel(); presenceRetry?.cancel()
        observer.cancel(); timer.cancel(); writer.cancel(); writes.close()
        mutable.value = RealtimeState(); seen.clear(); mailbox.close()
    }

    private fun sessionChanged(value: SessionState) {
        val next = value.identity()
        if (next != identity) {
            epoch++; ticket++; usersSequence++; streamJob?.cancel(); usersJob?.cancel(); usersJob = null; usersDirty = false
            presenceRetry?.cancel(); presenceFailures = 0; connectionUncertain = false
            identity = next; connection = uuid(); acquiredConnection = null; eligible = false; terminal = false
            certificateRetry = false
            expiredRoom = null
            revalidateAfter = null // #447: a new identity comes from its own bootstrap.
            inactive = false
            mutable.value = RealtimeState(generation = value.generation); seen.clear()
        }
        transport()
    }

    private fun transport() {
        val session = sessions.state.value
        val blocked = session.refreshRequired || session.storageWarning || session.updateRequired // P-182
        if (!active() || blocked || terminal) {
            // #432: an automatic certificate attempt stopped before it settled leaves the failure terminal, as it was.
            if (certificateRetry) { certificateRetry = false; terminal = true }
            epoch++; streamJob?.cancel()
            mutable.value = mutable.value.copy(phase = when {
                identity == null || !foreground || closed -> RealtimePhase.STOPPED
                !network -> RealtimePhase.OFFLINE
                else -> RealtimePhase.ERROR
            }, error = if (blocked) session.error ?: ApiFailure(if (session.storageWarning) FailureKind.STORAGE else FailureKind.EXPIRED) else mutable.value.error)
            return
        }
        if (streamJob?.isActive == true) return // A busy bootstrap alone does not retire a live stream.
        val expected = identity ?: return
        val token = ++epoch
        val previous = streamJob
        streamJob = scope.launch {
            previous?.join()
            var failures = 0
            // #429: the server ends every stream after 25 s, and the settled resume (Last-Event-ID = our cursor) replays
            // every visible event above it, so a clean end loses nothing and reconciles neither at its end nor at the
            // next Opened. Clean means this job's own Opened was accepted (same epoch and identity) and the stream then
            // returned normally; anything else is a failure and reconciles as before. A new job (identity, foreground,
            // network, retry, a lifted block) starts with reconcileOnOpen, so its first Opened reconciles.
            var reconcileOnOpen = true
            while (isActive) {
                var wait = 1_000L
                var opened = false
                var clean = false
                try {
                    execute { if (token == epoch && actualIdentity(expected)) { connectionPosition = -1L
                        if (!certificateRetry) mutable.value = mutable.value.copy( // #432: row 3 stays during the attempt.
                        phase = if (mutable.value.cursor == 0L && failures == 0) RealtimePhase.CONNECTING else RealtimePhase.RECONNECTING) } }
                    awaitReady(expected)
                    withTimeout(40_000) {
                        operations.stream(mutable.value.cursor) { signal -> execute {
                            if (token == epoch && actualIdentity(expected) && active()) when (signal) {
                                RealtimeSignal.Opened -> {
                                    failures = 0; opened = true; certificateRetry = false
                                    mutable.value = mutable.value.copy(phase = RealtimePhase.LIVE, error = null)
                                    // #447: after a break the session is read once first, and this reconcile follows it,
                                    // so the syncs read the new policy instead of racing the bootstrap.
                                    if (!revalidateOnce(expected, token) && reconcileOnOpen) reconcile()
                                }
                                is RealtimeSignal.Event -> accept(signal.value, expected.user)
                                is RealtimeSignal.Skipped -> skip(signal.position)
                                RealtimeSignal.SessionInvalidated -> Unit // The shared session repository invalidates authentication.
                            }
                        } }
                    }
                    clean = opened
                } catch (failure: TimeoutCancellationException) {
                    failures++; wait = backoff(failures - 1); execute { if (token == epoch && actualIdentity(expected)) {
                        // #432: a timeout during the certificate attempt is a different failure: it leaves ERROR at once.
                        val phase = if (certificateRetry) RealtimePhase.RECONNECTING else mutable.value.phase
                        certificateRetry = false; mutable.value = mutable.value.copy(error = ApiFailure(FailureKind.TIMEOUT), phase = phase) } }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: ApiFailure) {
                    execute { if (token == epoch && actualIdentity(expected)) {
                        brokeAt() // #447: here too, because a terminal failure leaves the loop before the end-of-iteration mark.
                        terminal = failure.kind in setOf(FailureKind.INCOMPATIBLE, FailureKind.TOO_LARGE, FailureKind.REDIRECT, FailureKind.TLS)
                        // #432: a failed certificate attempt that fails the same way leaves the state exactly as it was.
                        val unchanged = certificateRetry && failure.kind == FailureKind.TLS
                        certificateRetry = false
                        if (!unchanged) mutable.value = mutable.value.copy(error = failure, phase = if (terminal) RealtimePhase.ERROR else RealtimePhase.RECONNECTING)
                    } }
                    if (terminal) break
                    wait = maxOf(backoff(failures++), (failure.retryAfterSeconds ?: 0).coerceIn(0, 86_400) * 1_000)
                }
                reconcileOnOpen = !clean
                // #447: an iteration that ended without its own accepted Opened (or an Opened then an exception) broke.
                if (!clean) execute { if (token == epoch && actualIdentity(expected)) brokeAt() }
                execute { if (token == epoch && actualIdentity(expected) && !terminal) {
                    certificateRetry = false
                    mutable.value = mutable.value.copy(phase = RealtimePhase.RECONNECTING); if (!clean) reconcile()
                } }
                delay(wait.coerceIn(1, 86_400_000))
            }
        }
    }

    private fun accept(event: RealtimeEvent, viewer: Long) {
        // Settled resume: the position never decreases within a connection; a decrease is a protocol break and
        // takes the existing terminal incompatible path (no automatic reconnect).
        if (event.position < connectionPosition) throw ApiFailure(FailureKind.INCOMPATIBLE)
        connectionPosition = event.position
        // A reconnect may resend events above the stored position: drop by data.id. A lower id arriving after a
        // higher one is a late commit, not a duplicate, and is delivered (the old "id <= cursor" drop lost it).
        if (event.id in seen) return
        // #431: a malformed known payload is skipped, validated before any delivery, broadcast, presence read, seen-set
        // entry or cursor write for it, so it has no partial effect.
        try { requireValidRealtimePayload(event, viewer) } catch (failure: ApiFailure) {
            if (failure.kind != FailureKind.INCOMPATIBLE) throw failure
            skip(event.position); return
        }
        if (!event.known || delivered.subscriptionCount.value == 0 || !delivered.tryEmit(event)) reconcile()
        if (event.type == "presence_changed" && event.roomId == mutable.value.selectedRoomId) fetchUsers()
        if (event.type in setOf("room_broadcast", "global_broadcast")) {
            val text = (event.payload["message"] as JsonPrimitive).content
            if (mutable.value.broadcasts.none { it.id == event.id })
                mutable.value = mutable.value.copy(broadcasts = (mutable.value.broadcasts +
                    BroadcastNotice(event.id, event.roomId, text, event.createdAt)).takeLast(20))
        }
        // Delivery/fallback is recorded first. Only the frame position is stored, and it never moves back.
        val cursor = maxOf(mutable.value.cursor, event.position)
        seen.removeAll { it <= cursor }
        if (event.id > cursor) {
            seen += event.id
            // Overflow forgets the oldest; message events stay idempotent by message id downstream.
            while (seen.size > SEEN_LIMIT) seen.remove(seen.first())
        }
        mutable.value = mutable.value.copy(cursor = cursor)
    }

    /** [quiet] (#438) is an automatic retry: the failure's line stays until the server answers. */
    private fun queueWrite(interacted: Boolean, quiet: Boolean = false) {
        val expected = identity ?: return
        if (!active() || !eligible || inactive || (expiredRoom == mutable.value.selectedRoomId && !interacted)) return
        if (!interacted && activeWrite?.let { !it.cleanup && it.identity == expected &&
                it.connection == connection && it.room == mutable.value.selectedRoomId } == true) return
        if (!quiet && expiredRoom == null && (interacted || mutable.value.presencePhase !in setOf(PresencePhase.ACTIVE, PresencePhase.WARNING)))
            mutable.value = mutable.value.copy(presencePhase = PresencePhase.CONNECTING)
        val pending = pendingWrite
        val interaction = interacted || (pending != null && pending.room == mutable.value.selectedRoomId &&
            pending.connection == connection && pending.interacted)
        val write = Write(expected, connection, ++ticket, mutable.value.selectedRoomId, interaction)
        pendingWrite = write
        writes.trySend(write)
    }
    private fun queueCleanup(id: String) {
        val expected = identity ?: return
        if (network && actualIdentity(expected) && acquiredConnection == id) {
            val write = Write(expected, id, ++ticket, null, false, cleanup = true)
            pendingWrite = write; writes.trySend(write)
        }
    }
    private fun retirePresence() {
        queueCleanup(connection); connection = uuid(); acquiredConnection = null; ticket++
        presenceRetry?.cancel(); presenceFailures = 0; connectionUncertain = false
        inactive = true
        usersSequence++; usersJob?.cancel(); usersJob = null; usersDirty = false
        mutable.value = mutable.value.copy(users = emptyList(), presenceStale = true,
            presencePhase = if (expiredRoom != null) PresencePhase.EXPIRED else PresencePhase.NONE)
    }
    private fun presenceFailed(write: Write, failure: ApiFailure) {
        if (write.cleanup || !actualIdentity(write.identity) || connection != write.connection) return
        val applies = current(write)
        // #438: a heartbeat lost in passing is sent again on the same connection, so the server keeps its idle time and
        // the person isn't listed twice. Any other failure still waits for the person.
        val retry = applies && expiredRoom == null && write.room != null && failure.mayPass()
        if (retry) connectionUncertain = true
        else { connection = uuid(); acquiredConnection = null; connectionUncertain = false }
        ticket++ // Unknown old writes cannot clobber this connection's next selection.
        if (applies) mutable.value = mutable.value.copy(
            presencePhase = if (expiredRoom != null) PresencePhase.EXPIRED else PresencePhase.ERROR,
            presenceStale = true, presenceError = failure)
        else queueWrite(false)
        if (retry) retryPresence(write, failure)
    }
    /**
     * #438: the heartbeat again after the stream's backoff (at most 30 s apart, or the server's longer wait), for as long
     * as the same room stays on screen in the foreground and nothing else was sent. Leaving the room, the background, a
     * lost network, a new write or a session change ends it: each moves the ticket on.
     */
    private fun retryPresence(write: Write, failure: ApiFailure) {
        val expected = ticket
        val wait = maxOf(backoff(presenceFailures++), (failure.retryAfterSeconds ?: 0).coerceIn(0, 86_400) * 1_000)
        presenceRetry?.cancel()
        presenceRetry = scope.launch {
            delay(wait.coerceAtLeast(1))
            execute {
                if (ticket == expected && active() && connection == write.connection && mutable.value.presencePhase == PresencePhase.ERROR)
                    queueWrite(write.interacted, quiet = true)
            }
        }
    }
    private fun ApiFailure.mayPass() = kind == FailureKind.NETWORK || kind == FailureKind.TIMEOUT ||
        code == LocalRefusal.SESSION_NOT_READY || (kind == FailureKind.HTTP && (status == 429 || (status ?: 0) >= 500))
    private fun fetchUsers() {
        val room = mutable.value.selectedRoomId ?: return
        val expected = identity ?: return
        if (!active() || !eligible || inactive || mutable.value.presencePhase == PresencePhase.EXPIRED) return
        if (usersJob?.isActive == true) { usersDirty = true; return }
        val target = ticket
        val request = ++usersSequence
        usersJob = scope.launch {
            try {
                awaitReady(expected)
                val users = operations.presence(room)
                execute { if (actualIdentity(expected) && ticket == target && active()) mutable.value = mutable.value.copy(users = users, presenceStale = false, presenceError = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: ApiFailure) { execute { if (actualIdentity(expected) && ticket == target) mutable.value = mutable.value.copy(presenceStale = true, presenceError = failure) } }
            finally { submit { if (actualIdentity(expected) && request == usersSequence) { usersJob = null; if (usersDirty) { usersDirty = false; fetchUsers() } } } }
        }
    }
    private suspend fun awaitReady(expected: Identity) {
        while (true) {
            val value = sessions.state.first { it.identity() != expected || (!it.busy && !it.refreshRequired && !it.storageWarning) }
            if (value.identity() != expected) throw CancellationException("Session retired")
            val remaining = value.retryAtMillis - clock.millis()
            if (remaining <= 0) return
            delay(remaining)
        }
    }
    private fun actualIdentity(expected: Identity) = identity == expected && sessions.state.value.identity() == expected
    private fun active() = !closed && foreground && network && identity?.let(::actualIdentity) == true
    private fun current(write: Write) = active() && actualIdentity(write.identity) && ticket == write.ticket && connection == write.connection
    /**
     * #431: a stored event that failed validation, in the decoder or in [accept]. It takes the unknown-type path in
     * [accept] (`!event.known` → no delivery, [reconcile]; line 283 at 19c165f), so every consumer re-reads on the one reconcileVersion signal
     * and gets the same coverage as for an event type it doesn't know. The order check still applies (a lower position
     * within a connection is the terminal protocol break); then the cursor moves past it, so a reconnect resumes after
     * it. Nothing else: no delivery, no broadcast, no presence read, no seen-set entry (its data.id may be unreadable, and
     * the position covers a resend). The phase stays LIVE with no notice.
     */
    private fun skip(position: Long) {
        if (position < connectionPosition) throw ApiFailure(FailureKind.INCOMPATIBLE)
        connectionPosition = position
        reconcile()
        val cursor = maxOf(mutable.value.cursor, position)
        seen.removeAll { it <= cursor }
        mutable.value = mutable.value.copy(cursor = cursor)
    }

    private fun reconcile() { mutable.value = mutable.value.copy(reconcileVersion = mutable.value.reconcileVersion + 1) }
    private fun brokeAt() { if (revalidateAfter == null) revalidateAfter = sessions.state.value.bootstrapSequence }

    /**
     * #447: one fresh session read per reconnect after a break, at the accepted Opened (the caller has checked token, epoch
     * and identity). Invalidation syncs no longer bootstrap, so this is how a reconnect picks up policy changed meanwhile.
     * Skipped when a bootstrap completed since the break; refresh() joins one that's running. No retry of its own: a failed
     * refresh waits for the next break. Fenced again to the same identity (server, generation, account, version) before
     * it starts. Returns true when it took over the Opened's reconcile, which then follows the refresh (same job only).
     */
    private fun revalidateOnce(expected: Identity, token: Long): Boolean {
        val since = revalidateAfter ?: return false
        revalidateAfter = null
        if (sessions.state.value.bootstrapSequence != since) return false
        scope.launch {
            var still = false
            execute { still = token == epoch && actualIdentity(expected) }
            if (!still) return@launch
            try { sessions.refresh() } catch (cancelled: CancellationException) { throw cancelled } catch (_: ApiFailure) { }
            execute { if (token == epoch && actualIdentity(expected) && active()) reconcile() }
        }
        return true
    }
    private fun submit(action: () -> Unit) { if (!closed && mailbox.trySend(action).isFailure) scope.launch { if (!closed) mailbox.send(action) } }
    private suspend fun execute(action: () -> Unit) {
        if (closed) return
        val result = CompletableDeferred<Result<Unit>>()
        mailbox.send { result.complete(runCatching(action)) }
        result.await().getOrThrow()
    }
    private data class Identity(val server: String?, val generation: Long, val user: Long, val version: Int)
    private fun SessionState.identity() = user?.takeIf { phase == SessionPhase.AUTHENTICATED }
        ?.let { Identity(server?.value, generation, it.id, it.sessionVersion) }
    private class Write(val identity: Identity, val connection: String, val ticket: Long, val room: Long?, val interacted: Boolean, val cleanup: Boolean = false)
}

/** Settled resume: event ids remembered above the stored position, as the web client does (realtime-seen.js). */
private const val SEEN_LIMIT = 1_000
