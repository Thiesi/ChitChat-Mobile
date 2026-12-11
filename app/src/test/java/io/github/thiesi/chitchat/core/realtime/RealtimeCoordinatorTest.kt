package io.github.thiesi.chitchat.core.realtime

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeCoordinatorTest {
    @Test fun oneStreamSurvivesBusyBootstrapAndStopsOfflineOrBackground() = runTest {
        val h = Harness(this); h.start()
        assertEquals(1, h.api.streams.size); assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        h.sessions.state.value = h.sessions.state.value.copy(busy = true); runCurrent()
        assertEquals(1, h.api.streams.size)
        h.model.setNetworkAvailable(false); runCurrent()
        assertEquals(0, h.api.active); assertEquals(RealtimePhase.OFFLINE, h.model.state.value.phase)
        advanceTimeBy(60_000); runCurrent(); assertEquals(1, h.api.streams.size)
        h.sessions.state.value = h.sessions.state.value.copy(busy = false)
        h.model.setNetworkAvailable(true); runCurrent(); assertEquals(2, h.api.streams.size)
        h.model.setForeground(false); runCurrent(); assertEquals(0, h.api.active)
        assertEquals(1, h.api.maximumActive)
    }

    /** #426, the owner's path: the stream held back by a needed refresh shows row 6; its tap recovers and the stream is LIVE. */
    @Test fun aNeededRefreshShowsRefreshSessionWhoseTapBringsTheStreamBackLive() = runTest {
        val h = Harness(this); h.start()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        fun notice() = io.github.thiesi.chitchat.core.status.resolveStatus(io.github.thiesi.chitchat.core.status.StatusInputs(
            h.model.state.value.phase, errorKind = h.model.state.value.error?.kind,
            storageWarning = h.sessions.state.value.storageWarning, refreshRequired = h.sessions.state.value.refreshRequired))
        h.sessions.state.value = h.sessions.state.value.copy(refreshRequired = true, error = ApiFailure(FailureKind.HTTP, 403, "csrf_failed"))
        runCurrent()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals("Not \"Live updates stopped\", whose Retry can't end it", io.github.thiesi.chitchat.core.status.StatusNotice.RefreshRequired, notice())
        h.sessions.onRefresh = { h.sessions.state.value = h.sessions.state.value.copy(refreshRequired = false, error = null) }
        h.sessions.refresh() // Refresh session (StatusSlot.kt: onRefresh, the session's ordinary refresh).
        runCurrent()
        assertEquals("The stream restarts by itself", RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals(2, h.api.streams.size)
        assertNull(notice())
    }

    @Test fun startingAwaitsSessionReadinessAndCooldownWithoutLoggingOut() = runTest {
        val h = Harness(this)
        h.sessions.state.value = h.sessions.state.value.copy(busy = true, retryAtMillis = 2_000)
        h.start(); assertTrue(h.api.streams.isEmpty())
        h.sessions.state.value = h.sessions.state.value.copy(busy = false); runCurrent()
        advanceTimeBy(1_999); runCurrent(); assertTrue(h.api.streams.isEmpty())
        advanceTimeBy(1); runCurrent(); assertEquals(1, h.api.streams.size)
        assertEquals(SessionPhase.AUTHENTICATED, h.sessions.state.value.phase)
    }

    @Test fun homeAndNeverStartedRoomSelectionDoNotGenerateCleanupPosts() = runTest {
        val h = Harness(this); h.start()
        h.model.setForeground(false); runCurrent(); h.model.setForeground(true); runCurrent()
        assertTrue(h.api.writes.isEmpty())
        h.sessions.state.value = h.sessions.state.value.copy(busy = true); runCurrent()
        h.select(42); h.model.setForeground(false); runCurrent()
        h.sessions.state.value = h.sessions.state.value.copy(busy = false); runCurrent()
        assertTrue(h.api.writes.isEmpty()) // Queued work never reached HTTP; no lease exists to clean up.
        h.model.close(); runCurrent(); assertTrue(h.api.writes.isEmpty())
    }

    @Test fun uncertainConnectivityCannotSilentlyRecreateAPrunedPresenceLease() = runTest {
        val h = Harness(this); h.start(); h.select(42); val old = h.api.writes.single().connection
        h.model.setNetworkAvailable(false); runCurrent(); advanceTimeBy(90_000); runCurrent()
        h.model.setNetworkAvailable(true); h.model.retry(); runCurrent()
        h.model.selectRoom(42, true); advanceTimeBy(20_000); runCurrent()
        assertEquals(1, h.api.writes.size); assertEquals(PresencePhase.NONE, h.model.state.value.presencePhase)
        assertTrue(h.model.state.value.users.isEmpty()); assertEquals(42L, h.model.state.value.selectedRoomId)
        h.model.reenter(42); runCurrent()
        assertEquals(2, h.api.writes.size); assertTrue(h.api.writes.last().interacted)
        assertNotEquals(old, h.api.writes.last().connection)
    }

    @Test fun normalEofUsesOneSecondAndFailureHonorsRetryAfter() = runTest {
        val h = Harness(this); h.start(); h.api.streams.last().signals.close(); runCurrent()
        advanceTimeBy(999); runCurrent(); assertEquals(1, h.api.streams.size)
        advanceTimeBy(1); runCurrent(); assertEquals(2, h.api.streams.size)
        h.api.nextStreamFailure = ApiFailure(FailureKind.HTTP, 429, retryAfterSeconds = 4)
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertEquals(3, h.api.attempts)
        advanceTimeBy(3_999); runCurrent(); assertEquals(3, h.api.attempts)
        advanceTimeBy(1); runCurrent(); assertEquals(4, h.api.attempts)
    }

    @Test fun duplicateEventsDoNotReplayAndGapsAreLegal() = runTest {
        val h = Harness(this); h.start()
        h.emit(event(10, position = 5)); val revision = h.model.state.value.reconcileVersion
        h.emit(event(10, position = 5)); assertEquals(revision, h.model.state.value.reconcileVersion)
        h.emit(event(91)); assertEquals(91L, h.model.state.value.cursor)
        assertTrue(h.model.state.value.reconcileVersion > revision) // No subscriber: durable fallback.
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertEquals(91L, h.api.streams.last().after)
    }

    // Settled resume (v3.10.0) ------------------------------------------------------------------

    private fun TestScope.delivered(h: Harness): MutableList<Long> {
        val ids = mutableListOf<Long>()
        backgroundScope.launch { h.model.events.collect { ids += it.id } }; runCurrent()
        return ids
    }

    @Test fun aLateLowerEventIsDeliveredAndAResendAfterReconnectIsDroppedByEventId() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        h.emit(event(10, "rooms_changed", position = 8)); assertEquals(8L, h.model.state.value.cursor)
        h.emit(event(9, "rooms_changed", position = 10)) // Committed late: a lower id after a higher one is new, not a duplicate.
        h.emit(event(11, "rooms_changed", position = 10))
        assertEquals(listOf(10L, 9L, 11L), ids)
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertEquals("The stored frame position goes back, never data.id", 10L, h.api.streams.last().after)
        h.emit(event(11, "rooms_changed", position = 11)) // Resent above the position.
        h.emit(event(12, "rooms_changed", position = 12))
        assertEquals(listOf(10L, 9L, 11L, 12L), ids)
        assertEquals(12L, h.model.state.value.cursor)
    }

    @Test fun aFreshRuntimeResumesFromZeroAndAReceivedZeroPositionStaysZero() = runTest {
        val h = Harness(this); h.start()
        assertEquals("Unchanged first connection", 0L, h.api.streams.single().after)
        h.emit(event(41, "rooms_changed", position = 0))
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertEquals(0L, h.api.streams.last().after)
    }

    @Test fun aPositionDecreaseWithinOneConnectionIsIncompatibleAndDoesNotReconnect() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        h.emit(event(5, "rooms_changed", position = 5)); h.emit(event(6, "rooms_changed", position = 4))
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals(FailureKind.INCOMPATIBLE, h.model.state.value.error?.kind)
        assertEquals(listOf(5L), ids); assertEquals(5L, h.model.state.value.cursor)
        advanceTimeBy(60_000); runCurrent(); assertEquals("No automatic reconnect loop", 1, h.api.streams.size)
    }

    @Test fun aNewConnectionMayStartLowerButTheStoredPositionNeverMovesBack() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        h.emit(event(10, "rooms_changed", position = 10))
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        h.emit(event(12, "rooms_changed", position = 3))
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals(listOf(10L, 12L), ids); assertEquals(10L, h.model.state.value.cursor)
    }

    @Test fun theSeenSetIsBoundedAndForgetsTheOldestFirst() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        for (id in 2L..1_002L) h.emit(event(id, "rooms_changed", position = 1))
        h.emit(event(1_002, "rooms_changed", position = 1)); assertEquals("Still remembered", 1_001, ids.size)
        h.emit(event(2, "rooms_changed", position = 1)); assertEquals("Forgotten after 1,000; message ids stay idempotent downstream", 1_002, ids.size)
    }

    @Test fun aBroadcastResentAfterSeenSetOverflowIsListedOnce() = runTest {
        val h = Harness(this); h.start()
        h.emit(event(2, "global_broadcast", message = "Fixture notice", position = 1))
        for (id in 3L..1_003L) h.emit(event(id, position = 1)) // Pushes id 2 out of the seen-set.
        h.emit(event(2, "global_broadcast", message = "Fixture notice", position = 1))
        assertEquals(1, h.model.state.value.broadcasts.count { it.id == 2L })
    }

    /** #431: a malformed known payload is skipped: the cursor moves past it, it reconciles, and the stream stays LIVE. */
    @Test fun aMalformedKnownPayloadIsSkippedAndTheNextEventIsDelivered() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h); h.emit(event(3, "rooms_changed"))
        val revision = h.model.state.value.reconcileVersion
        h.emit(event(4, "global_broadcast")) // No message: malformed.
        assertEquals(4L, h.model.state.value.cursor); assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertNull(h.model.state.value.error); assertEquals(revision + 1, h.model.state.value.reconcileVersion)
        assertTrue(h.model.state.value.broadcasts.isEmpty())
        h.emit(event(5, "rooms_changed")); assertEquals(listOf(3L, 5L), ids); assertEquals(5L, h.model.state.value.cursor)
        assertEquals(1, h.api.streams.size)
    }

    /** #431, TL condition 1: the payload check comes before any effect, so the skipped event's id isn't in the seen-set. */
    @Test fun aSkippedPayloadLeavesTheSeenSetAndDeliveryUntouched() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        h.emit(event(60, "global_broadcast", position = 10)) // Malformed, its data.id above its position.
        assertTrue(ids.isEmpty()); assertEquals(10L, h.model.state.value.cursor)
        h.emit(event(60, "rooms_changed", position = 11)) // In the seen-set, this would be dropped as a resend.
        assertEquals(listOf(60L), ids)
    }

    /** #431: a decoder-level skip moves the cursor, reconciles once and a reconnect resumes after it. */
    @Test fun aSkippedFrameMovesTheCursorAndAReconnectResumesAfterIt() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h); h.emit(event(5, "rooms_changed"))
        val revision = h.model.state.value.reconcileVersion
        h.api.streams.last().signals.trySend(RealtimeSignal.Skipped(7)); runCurrent()
        assertEquals(7L, h.model.state.value.cursor); assertEquals(revision + 1, h.model.state.value.reconcileVersion)
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase); assertEquals(listOf(5L), ids)
        h.emit(event(8, "rooms_changed")); assertEquals(listOf(5L, 8L), ids)
        h.api.streams.last().signals.trySend(RealtimeSignal.Skipped(9)); runCurrent()
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertEquals("Last-Event-ID is the skipped frame's position", 9L, h.api.streams.last().after)
    }

    /** #431: the order check still applies to a skipped frame; a lower position within a connection stays terminal. */
    @Test fun aSkippedFrameBelowThePreviousPositionIsStillTheTerminalProtocolBreak() = runTest {
        val h = Harness(this); h.start(); h.emit(event(5, "rooms_changed"))
        h.api.streams.last().signals.trySend(RealtimeSignal.Skipped(4)); runCurrent()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals(FailureKind.INCOMPATIBLE, h.model.state.value.error?.kind); assertEquals(5L, h.model.state.value.cursor)
        advanceTimeBy(60_000); runCurrent(); assertEquals("No automatic reconnect loop", 1, h.api.streams.size)
    }

    // #432: a certificate failure gets one automatic attempt per foreground entry or network change ---------------------

    private fun notice(h: Harness) = io.github.thiesi.chitchat.core.status.resolveStatus(
        io.github.thiesi.chitchat.core.status.StatusInputs(h.model.state.value.phase, errorKind = h.model.state.value.error?.kind))

    private fun TestScope.certificateFailure(): Harness {
        val h = Harness(this); h.api.nextStreamFailure = ApiFailure(FailureKind.TLS); h.start()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals(io.github.thiesi.chitchat.core.status.StatusNotice.SecureConnectionFailed, notice(h))
        advanceTimeBy(60_000); runCurrent(); assertEquals("Terminal: no loop", 1, h.api.attempts)
        return h
    }

    /** PL (A): row 3 stays while the attempt runs; a failed attempt leaves the state exactly as it was. */
    @Test fun aForegroundEntryRetriesACertificateFailureOnceWithRowThreeKept() = runTest {
        val h = certificateFailure(); val failure = h.model.state.value.error
        h.model.setForeground(false); runCurrent()
        val gate = CompletableDeferred<Unit>(); h.api.streamGate = gate; h.api.nextStreamFailure = ApiFailure(FailureKind.TLS)
        h.model.setForeground(true); runCurrent()
        assertEquals("One attempt", 2, h.api.attempts)
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase); assertSame(failure, h.model.state.value.error)
        assertEquals(io.github.thiesi.chitchat.core.status.StatusNotice.SecureConnectionFailed, notice(h))
        gate.complete(Unit); runCurrent()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertSame("Unchanged, so nothing is re-announced", failure, h.model.state.value.error)
        advanceTimeBy(60_000); runCurrent(); assertEquals("No loop after the attempt", 2, h.api.attempts)
    }

    @Test fun aNetworkChangeRetriesACertificateFailureAndAnOpenedGoesLive() = runTest {
        val h = certificateFailure()
        val gate = CompletableDeferred<Unit>(); h.api.streamGate = gate
        h.model.networkChanged(); runCurrent()
        assertEquals(2, h.api.attempts); assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals(io.github.thiesi.chitchat.core.status.StatusNotice.SecureConnectionFailed, notice(h))
        gate.complete(Unit); runCurrent()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase); assertNull(h.model.state.value.error)
        h.model.networkChanged(); runCurrent(); assertEquals("Nothing to retry while LIVE", 1, h.api.streams.size)
    }

    @Test fun aDifferentFailureDuringTheAttemptTakesItsOwnPath() = runTest {
        val h = certificateFailure()
        h.api.nextStreamFailure = ApiFailure(FailureKind.NETWORK); h.model.networkChanged(); runCurrent()
        assertEquals(RealtimePhase.RECONNECTING, h.model.state.value.phase)
        assertEquals(FailureKind.NETWORK, h.model.state.value.error?.kind)
        advanceTimeBy(1_000); runCurrent(); assertEquals("It reconnects as a network failure", 3, h.api.attempts)
    }

    /** TL condition 2: backgrounded, or before any foreground, a network change starts nothing and changes nothing. */
    @Test fun aNetworkChangeOutsideTheForegroundDoesNothing() = runTest {
        val h = certificateFailure()
        h.model.setForeground(false); runCurrent(); val before = h.model.state.value
        h.model.networkChanged(); runCurrent()
        assertEquals(1, h.api.attempts); assertSame(before, h.model.state.value)
        val fresh = Harness(this); runCurrent(); val initial = fresh.model.state.value
        fresh.model.networkChanged(); runCurrent()
        assertEquals(0, fresh.api.attempts); assertSame(initial, fresh.model.state.value)
    }

    @Test fun onlyACertificateFailureIsRetriedAutomatically() = runTest {
        val h = Harness(this); h.api.nextStreamFailure = ApiFailure(FailureKind.INCOMPATIBLE); h.start()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        h.model.networkChanged(); h.model.setForeground(false); runCurrent(); h.model.setForeground(true); runCurrent()
        assertEquals(1, h.api.attempts); assertEquals(FailureKind.INCOMPATIBLE, h.model.state.value.error?.kind)
    }

    /** The explicit Retry is unchanged: it leaves ERROR for its own connecting phase. */
    @Test fun theExplicitRetryAfterACertificateFailureIsUnchanged() = runTest {
        val h = certificateFailure()
        val gate = CompletableDeferred<Unit>(); h.api.streamGate = gate
        h.model.retry(); runCurrent()
        assertEquals(2, h.api.attempts); assertNotEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        gate.complete(Unit); runCurrent(); assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
    }

    /** An attempt stopped by a background before it settles leaves the failure terminal, as it was. */
    @Test fun anAttemptStoppedBeforeItSettlesLeavesTheFailureTerminal() = runTest {
        val h = certificateFailure()
        h.api.streamGate = CompletableDeferred(); h.model.networkChanged(); runCurrent(); assertEquals(2, h.api.attempts)
        h.model.setForeground(false); runCurrent()
        val gate = CompletableDeferred<Unit>(); h.api.streamGate = gate
        h.model.setForeground(true); runCurrent()
        assertEquals("The next foreground entry is the next attempt", 3, h.api.attempts)
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals(io.github.thiesi.chitchat.core.status.StatusNotice.SecureConnectionFailed, notice(h))
        gate.complete(Unit); runCurrent(); assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
    }

    @Test fun slowConsumerOverflowRecordsReconciliationBeforeCursor() = runTest {
        val h = Harness(this); h.start()
        val blocked = CompletableDeferred<Unit>()
        backgroundScope.launch { h.model.events.collect { blocked.await() } }; runCurrent()
        h.emit(event(1, "rooms_changed")); val revision = h.model.state.value.reconcileVersion
        repeat(70) { h.emit(event(it + 2L, "rooms_changed")) }
        assertEquals(71L, h.model.state.value.cursor)
        assertTrue(h.model.state.value.reconcileVersion > revision)
        blocked.complete(Unit)
    }

    @Test fun identityTransitionClearsContentAndLateStreamCannotRepopulate() = runTest {
        val h = Harness(this); h.start(); val old = h.api.streams.single()
        h.emit(event(2, "global_broadcast", message = "Private banner"))
        h.select(42); assertEquals(1, h.model.state.value.broadcasts.size)
        h.sessions.state.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        backgroundScope.launch { old.receive(RealtimeSignal.Event(event(20, "global_broadcast", message = "Late"))) }; runCurrent()
        assertEquals(0L, h.model.state.value.cursor); assertTrue(h.model.state.value.broadcasts.isEmpty())
        assertTrue(h.model.state.value.users.isEmpty()); assertNull(h.model.state.value.selectedRoomId)
        assertEquals(RealtimePhase.STOPPED, h.model.state.value.phase)
    }

    @Test fun actualSessionChangeFencesAnEventAlreadyQueuedAheadOfObserver() = runTest {
        val h = Harness(this); h.start(); val old = h.api.streams.single()
        val snapshots = mutableListOf<RealtimeState>(); val events = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { h.model.state.collect { snapshots += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { h.model.events.collect { events += it.id } }
        // Enqueue the event command first, but change actual authentication before the actor runs it.
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            old.receive(RealtimeSignal.Event(event(20, "global_broadcast", message = "Retired account")))
        }
        h.sessions.state.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT)
        runCurrent()
        assertFalse(snapshots.any { it.cursor == 20L || it.broadcasts.any { notice -> notice.id == 20L } })
        assertTrue(events.isEmpty()); assertEquals(RealtimePhase.STOPPED, h.model.state.value.phase)
    }

    @Test fun streamWatchdogReconnectsAndPeriodicForegroundFallbackRuns() = runTest {
        val h = Harness(this); h.start(); val revision = h.model.state.value.reconcileVersion
        advanceTimeBy(40_000); runCurrent()
        assertEquals(FailureKind.TIMEOUT, h.model.state.value.error?.kind)
        advanceTimeBy(1_000); runCurrent(); assertEquals(2, h.api.streams.size)
        advanceTimeBy(19_000); runCurrent(); assertTrue(h.model.state.value.reconcileVersion > revision)
        h.model.setForeground(false); runCurrent(); val stopped = h.model.state.value.reconcileVersion
        advanceTimeBy(80_000); runCurrent(); assertEquals(stopped, h.model.state.value.reconcileVersion)
    }

    @Test fun onlyExplicitInteractionRenewsActivityAndAggregateIsRefetched() = runTest {
        val h = Harness(this); h.start(); h.select(42, interacted = true)
        assertTrue(h.api.writes.last().interacted); assertEquals(1, h.api.presenceReads)
        advanceTimeBy(20_000); runCurrent(); assertFalse(h.api.writes.last().interacted)
        h.model.activity(99); runCurrent(); val count = h.api.writes.size
        h.model.activity(42); runCurrent(); assertEquals(count + 1, h.api.writes.size); assertTrue(h.api.writes.last().interacted)
        h.emit(event(7, "presence_changed", 42)); assertTrue(h.api.presenceReads >= 3)
        assertEquals(2, h.model.state.value.users.single().connections)
    }

    @Test fun expiredRoomNeverReentersOnRenewResumeRetryOrFailedExplicitReentry() = runTest {
        val h = Harness(this); h.start(); h.select(42)
        h.api.nextStatus = PresenceStatus(null, 0, null, true, 45)
        advanceTimeBy(20_000); runCurrent(); assertEquals(PresencePhase.EXPIRED, h.model.state.value.presencePhase)
        val count = h.api.writes.count { it.room != null }
        h.model.setNetworkAvailable(false); runCurrent(); h.model.setNetworkAvailable(true); runCurrent()
        assertEquals(PresencePhase.EXPIRED, h.model.state.value.presencePhase)
        h.model.setForeground(false); runCurrent(); h.model.setForeground(true); h.model.retry(); runCurrent()
        advanceTimeBy(60_000); runCurrent(); assertEquals(count, h.api.writes.count { it.room != null })
        h.api.nextPresenceFailure = ApiFailure(FailureKind.NETWORK)
        h.model.reenter(42); runCurrent(); assertEquals(PresencePhase.EXPIRED, h.model.state.value.presencePhase)
        h.model.retry(); runCurrent(); assertEquals(count + 1, h.api.writes.count { it.room != null })
        h.model.reenter(42); runCurrent(); assertTrue(h.api.writes.last().interacted)
        assertEquals(PresencePhase.ACTIVE, h.model.state.value.presencePhase)
    }

    @Test fun roomSwitchAndBackgroundCleanupNeverCompeteOnSameConnection() = runTest {
        val h = Harness(this); h.start()
        val gate = CompletableDeferred<Unit>(); h.api.writeGate = gate
        h.select(42); val oldId = h.api.writes.single().connection
        h.model.selectRoom(43, true, true); h.model.setForeground(false); runCurrent()
        h.model.setForeground(true); h.model.reenter(43); runCurrent(); gate.complete(Unit); runCurrent()
        assertEquals(1, h.api.maximumWrites)
        assertEquals(43L, h.api.writes.last().room); assertNotEquals(oldId, h.api.writes.last().connection)
        assertEquals(43L, h.model.state.value.presence?.roomId)
        h.model.setForeground(false); runCurrent(); assertNull(h.api.writes.last().room)
        assertFalse(h.api.writes.last().interacted)
    }

    @Test fun foregroundAloneCannotReenterAfterGenuineBackground() = runTest {
        val h = Harness(this); h.start(); h.select(42)
        h.model.setForeground(false); runCurrent(); val count = h.api.writes.size
        h.model.setForeground(true); h.model.retry(); runCurrent()
        advanceTimeBy(60_000); runCurrent(); assertEquals(count, h.api.writes.size)
        assertEquals(42L, h.model.state.value.selectedRoomId); assertEquals(PresencePhase.NONE, h.model.state.value.presencePhase)
        h.model.reenter(42); runCurrent(); assertEquals(count + 1, h.api.writes.size)
        assertTrue(h.api.writes.last().interacted)
    }

    @Test fun permissionFailureStaysPresenceLocalAndRequiresRetry() = runTest {
        val h = Harness(this); h.start(); h.api.nextPresenceFailure = ApiFailure(FailureKind.HTTP, 403, "room_membership_required")
        h.select(42); assertEquals(PresencePhase.ERROR, h.model.state.value.presencePhase)
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        val count = h.api.writes.size; advanceTimeBy(20_000); runCurrent(); assertEquals(count, h.api.writes.size)
        h.model.retry(); runCurrent(); assertEquals(PresencePhase.ACTIVE, h.model.state.value.presencePhase)
    }

    /** #438: one lost heartbeat no longer ends the presence until the person acts. The line stays until it's back. */
    @Test fun aHeartbeatLostInPassingIsSentAgainOnTheSameConnectionUntilItSucceeds() = runTest {
        for (failure in listOf(ApiFailure(FailureKind.NETWORK), ApiFailure(FailureKind.TIMEOUT), ApiFailure(FailureKind.HTTP, 502))) {
            val h = Harness(this); h.start(); h.select(42); val connection = h.api.writes.single().connection
            h.api.nextPresenceFailure = failure
            advanceTimeBy(20_000); runCurrent()
            assertEquals(PresencePhase.ERROR, h.model.state.value.presencePhase); assertEquals(2, h.api.writes.size)
            h.api.nextPresenceFailure = failure
            advanceTimeBy(999); runCurrent(); assertEquals("Not before the backoff", 2, h.api.writes.size)
            advanceTimeBy(1); runCurrent()
            assertEquals(3, h.api.writes.size); assertEquals("Still failing: the line never flickers", PresencePhase.ERROR, h.model.state.value.presencePhase)
            advanceTimeBy(1_000); runCurrent()
            assertEquals(PresencePhase.ACTIVE, h.model.state.value.presencePhase); assertNull(h.model.state.value.presenceError)
            assertFalse(h.model.state.value.presenceStale)
            assertTrue("The same lease keeps its idle time: never a second connection, never activity",
                h.api.writes.all { it.connection == connection && it.room == 42L && !it.interacted })
            assertEquals(1, h.api.maximumWrites)
            h.model.close(); runCurrent()
        }
    }

    @Test fun aRetriedHeartbeatHonorsTheServersLongerWait() = runTest {
        val h = Harness(this); h.start(); h.api.nextPresenceFailure = ApiFailure(FailureKind.HTTP, 503, retryAfterSeconds = 7)
        h.select(42); assertEquals(1, h.api.writes.size)
        advanceTimeBy(6_999); runCurrent(); assertEquals(1, h.api.writes.size)
        advanceTimeBy(1); runCurrent(); assertEquals(2, h.api.writes.size)
    }

    @Test fun leavingBackgroundAndALostNetworkEndAHeartbeatRetry() = runTest {
        for (leave in listOf<(Harness) -> Unit>({ it.model.selectRoom(null, false) }, { it.model.setForeground(false) },
            { it.model.setNetworkAvailable(false) }, { it.sessions.state.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT) })) {
            val h = Harness(this); h.start(); h.api.nextPresenceFailure = ApiFailure(FailureKind.NETWORK)
            h.select(42); leave(h); runCurrent()
            val entered = h.api.writes.count { it.room != null }
            advanceTimeBy(60_000); runCurrent()
            assertEquals("Nothing enters the room again by itself", entered, h.api.writes.count { it.room != null })
            h.model.close(); runCurrent()
        }
    }

    @Test fun aRoomChangeAfterALostHeartbeatUsesANewConnectionAndDropsTheRetry() = runTest {
        val h = Harness(this); h.start(); h.api.nextPresenceFailure = ApiFailure(FailureKind.TIMEOUT)
        h.select(42); val old = h.api.writes.single().connection
        h.select(43)
        assertNotEquals("A late answer for 42 can't move it back", old, h.api.writes.last().connection)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(listOf(42L, 43L), h.api.writes.map { it.room })
    }

    @Test fun routineTimerCannotReplaceQueuedDeliberateInteractionOrRacePost() = runTest {
        val h = Harness(this); h.start(); h.select(42)
        val gate = CompletableDeferred<Unit>(); h.api.writeGate = gate
        h.model.activity(42); runCurrent(); h.model.activity(42); runCurrent()
        advanceTimeBy(20_000); runCurrent(); assertEquals(2, h.api.writes.size)
        gate.complete(Unit); runCurrent(); assertEquals(3, h.api.writes.size)
        assertTrue(h.api.writes.last().interacted); assertEquals(1, h.api.maximumWrites)
    }

    @Test fun latePresenceResponseCannotRestoreSignedOutUsersOrSelectedRoom() = runTest {
        val h = Harness(this); h.start()
        val gate = CompletableDeferred<Unit>(); h.api.writeGate = gate; h.select(42)
        h.sessions.state.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        gate.complete(Unit); runCurrent()
        assertNull(h.model.state.value.presence); assertNull(h.model.state.value.selectedRoomId)
        assertTrue(h.model.state.value.users.isEmpty()); assertEquals(0, h.api.presenceReads)
    }

    @Test fun broadcastsAreBoundedTimestampedDismissibleAndNotGeneratedStrings() = runTest {
        val h = Harness(this); h.start()
        repeat(23) { h.emit(event(it + 1L, "global_broadcast", message = "Sensitive")) }
        val banners = h.model.state.value.broadcasts
        assertEquals(20, banners.size); assertEquals(4L, banners.first().id)
        assertEquals(Instant.EPOCH, banners.first().createdAt)
        assertFalse(h.model.state.value.toString().contains("Sensitive"))
        assertFalse(banners.first().toString().contains("Sensitive"))
        h.model.dismissBroadcast(4); runCurrent(); assertEquals(19, h.model.state.value.broadcasts.size)
    }

    // #429: the server ends every stream after 25 s; the settled resume replays from our cursor, so a clean end isn't a
    // reconcile. Anything else still is.
    private fun Harness.version() = model.state.value.reconcileVersion
    private fun TestScope.cleanEnd(h: Harness) {
        h.api.streams.last().signals.close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
    }

    @Test fun aCleanEndIsNotAReconcileAndTheResumeCarriesTheCursor() = runTest {
        val h = Harness(this); h.start(); val ids = delivered(h)
        h.emit(event(10, "rooms_changed", position = 10))
        val revision = h.version()
        repeat(3) {
            cleanEnd(h)
            assertEquals("The resume sends the stored position", 10L, h.api.streams.last().after)
            assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        }
        assertEquals(4, h.api.streams.size)
        assertEquals("Three clean ends, no reconcile at an end or at the next Opened", revision, h.version())
        h.emit(event(11, "rooms_changed", position = 11))
        assertEquals("An event on the resumed stream is delivered", listOf(10L, 11L), ids)
        assertEquals(11L, h.model.state.value.cursor)
        assertEquals(revision, h.version())
    }

    @Test fun aFailedEndReconcilesAtItsEndAndAtTheNextOpenedAsBefore() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        cleanEnd(h); val revision = h.version()
        h.api.streams.last().signals.close(ApiFailure(FailureKind.NETWORK)); runCurrent()
        assertEquals("At the failed end", revision + 1, h.version())
        advanceTimeBy(1_000); runCurrent(); assertEquals(3, h.api.streams.size)
        assertEquals("At the next Opened", revision + 2, h.version())
        advanceTimeBy(40_000); runCurrent()
        assertEquals(FailureKind.TIMEOUT, h.model.state.value.error?.kind)
        assertEquals("The watchdog is a failure", revision + 3, h.version())
        advanceTimeBy(1_000); runCurrent(); assertEquals(revision + 4, h.version())
    }

    @Test fun aStreamThatEndsWithoutItsOwnOpenedIsAFailure() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        cleanEnd(h); val revision = h.version()
        h.api.nextOpenless = true
        h.api.streams.last().signals.close(); runCurrent()
        assertEquals(revision, h.version())
        advanceTimeBy(1_000); runCurrent()
        assertEquals("Ended normally but never opened", revision + 1, h.version())
        advanceTimeBy(1_000); runCurrent()
        assertEquals("So the next Opened reconciles too", revision + 2, h.version())
    }

    @Test fun afterACleanEndAnUnknownOrUndeliveredEventStillReconciles() = runTest {
        val h = Harness(this); h.start()
        cleanEnd(h); val revision = h.version()
        h.emit(event(20)) // future_event, no subscriber.
        assertTrue(h.version() > revision)
    }

    @Test fun aNewStreamJobReconcilesAtItsFirstOpenedAfterACleanEnd() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        cleanEnd(h); var revision = h.version()
        h.model.setNetworkAvailable(false); runCurrent(); h.model.setNetworkAvailable(true); runCurrent()
        assertEquals("Network back", revision + 1, h.version())
        cleanEnd(h); revision = h.version()
        h.sessions.state.value = h.sessions.state.value.copy(refreshRequired = true); runCurrent()
        h.sessions.state.value = h.sessions.state.value.copy(refreshRequired = false); runCurrent()
        assertEquals("A lifted block", revision + 1, h.version())
        cleanEnd(h)
        h.sessions.state.value = h.sessions.state.value.copy(generation = 2); runCurrent()
        assertEquals(2L, h.model.state.value.generation)
        assertEquals("A new generation starts its own state, and its first Opened reconciles", 1L, h.version())
        assertEquals(0L, h.api.streams.last().after)
        cleanEnd(h)
        h.sessions.state.value = h.sessions.state.value.copy(user = h.sessions.state.value.user!!.copy(sessionVersion = 2))
        runCurrent()
        assertEquals("A new identity, the same", 1L, h.version())
    }

    // #447: invalidation syncs no longer bootstrap, so the coordinator reads the session once per reconnect after a break.
    private fun TestScope.failEnd(h: Harness) {
        h.api.streams.last().signals.close(ApiFailure(FailureKind.NETWORK)); runCurrent()
    }
    private fun Harness.completeBootstrap() {
        sessions.state.value = sessions.state.value.copy(bootstrapSequence = sessions.state.value.bootstrapSequence + 1)
    }

    @Test fun aFailureThenTheNextOpenedRefreshesTheSessionOnceAndReconcilesAfterIt() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        cleanEnd(h); val revision = h.version()
        assertEquals("Start and a clean end", 0, h.sessions.refreshes)
        var atRefresh = -1L
        h.sessions.onRefresh = { atRefresh = h.version(); h.completeBootstrap() }
        failEnd(h)
        assertEquals("Not at the failed end", 0, h.sessions.refreshes)
        assertEquals(revision + 1, h.version())
        advanceTimeBy(1_000); runCurrent()
        assertEquals(3, h.api.streams.size); assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals("One refresh at the next Opened", 1, h.sessions.refreshes)
        assertEquals("The Opened's reconcile waits for it", revision + 1, atRefresh)
        assertEquals("and follows it", revision + 2, h.version())
        cleanEnd(h); cleanEnd(h)
        assertEquals("Clean ends after it read nothing", 1, h.sessions.refreshes)
    }

    @Test fun theTickForegroundAndCleanEndsNeverRefreshTheSession() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        val revision = h.version()
        repeat(65) { cleanEnd(h) } // 65 s of one-second clean ends, so the 60 s tick runs without the 40 s watchdog.
        assertEquals("The tick reconciled", revision + 1, h.version())
        h.model.setForeground(false); runCurrent(); h.model.setForeground(true); runCurrent()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals("ON_START owns the foreground return's bootstrap", 0, h.sessions.refreshes)
    }

    @Test fun networkBackAfterOfflineRefreshesOnce() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        h.model.setNetworkAvailable(false); runCurrent(); h.model.setNetworkAvailable(true); runCurrent()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals(1, h.sessions.refreshes)
    }

    @Test fun aBootstrapCompletedSinceTheBreakMeansNoRefreshAndTheOpenedReconcilesAtOnce() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        cleanEnd(h); val revision = h.version()
        failEnd(h)
        h.completeBootstrap() // S4's revalidate, ON_START or Check again got there first.
        advanceTimeBy(1_000); runCurrent()
        assertEquals(0, h.sessions.refreshes)
        assertEquals("At the failed end and at the Opened, as before", revision + 2, h.version())
    }

    @Test fun twoFailuresBeforeAnOpenedGiveOneRefresh() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        h.api.nextStreamFailure = ApiFailure(FailureKind.NETWORK)
        failEnd(h)
        advanceTimeBy(1_000); runCurrent() // The reconnect attempt fails before any Opened.
        advanceTimeBy(1_000); runCurrent()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals(1, h.sessions.refreshes)
    }

    @Test fun anIdentityChangeBetweenTheBreakAndTheOpenedMeansNoRefresh() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        failEnd(h)
        h.sessions.state.value = h.sessions.state.value.copy(generation = 2); runCurrent()
        advanceTimeBy(1_000); runCurrent()
        assertEquals(RealtimePhase.LIVE, h.model.state.value.phase)
        assertEquals("The new identity came from its own bootstrap", 0, h.sessions.refreshes)
    }

    @Test fun aNeededRefreshStopsTheStreamSoTheCoordinatorNeverRefreshesInIt() = runTest {
        val h = Harness(this); h.start(); delivered(h)
        failEnd(h)
        h.sessions.state.value = h.sessions.state.value.copy(refreshRequired = true); runCurrent()
        advanceTimeBy(5_000); runCurrent()
        assertEquals(RealtimePhase.ERROR, h.model.state.value.phase)
        assertEquals("No stream, no Opened, no coordinator refresh; Refresh session heals it", 0, h.sessions.refreshes)
    }

    private class Harness(private val scope: TestScope) {
        val sessions = Sessions()
        val api = Operations(sessions)
        private var ids = 0
        val model = RealtimeCoordinator(api, sessions, scope.backgroundScope, object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(scope.testScheduler.currentTime)
        }, uuid = { "connection-${++ids}" }, backoff = { 1_000 })
        fun start() { scope.runCurrent(); model.setForeground(true); scope.runCurrent() }
        fun select(id: Long, interacted: Boolean = false) { model.selectRoom(id, true, interacted); scope.runCurrent() }
        fun emit(event: RealtimeEvent) { api.streams.last().signals.trySend(RealtimeSignal.Event(event)); scope.runCurrent() }
    }
    private class Sessions : SessionController {
        override val state = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        override suspend fun connect(server: ServerAddress?) = Unit
        override suspend fun signIn(username: String, password: String, restore: Boolean) = Unit
        override suspend fun completeRecovery(code: String) = Unit
        /** What a tap on Refresh session does here; the real refresh is SessionRepositoryTest's. */
        var onRefresh: () -> Unit = {}
        /** Every refresh(), the coordinator's own (#447) and a test's tap alike. */
        var refreshes = 0
        override suspend fun refresh() { refreshes++; onRefresh() }
        override suspend fun signOut() = Unit
        override suspend fun selectAuthFlow(flow: AuthFlow) = Unit
        override suspend fun prepareRegistration() = Unit
        override suspend fun register(username: String, password: String, birthDate: String?) = Unit
    }
    private class Stream(val after: Long, val receive: suspend (RealtimeSignal) -> Unit) {
        val signals = Channel<RealtimeSignal>(Channel.UNLIMITED) // Test driver only; production uses bounded delivery.
    }
    private class Call(val connection: String, val room: Long?, val interacted: Boolean)
    private class Operations(sessions: Sessions) : RealtimeOperations {
        override val session = sessions.state
        val streams = mutableListOf<Stream>(); val writes = mutableListOf<Call>()
        var active = 0; var maximumActive = 0; var attempts = 0
        var activeWrites = 0; var maximumWrites = 0; var presenceReads = 0
        var nextStreamFailure: ApiFailure? = null; var nextPresenceFailure: ApiFailure? = null
        /** The next stream returns normally without its Opened (#429: that's a failure, not a clean end). */
        var nextOpenless = false
        var nextStatus: PresenceStatus? = null; var writeGate: CompletableDeferred<Unit>? = null
        /** Holds the next stream attempt open before it settles (#432: the attempt is running). */
        var streamGate: CompletableDeferred<Unit>? = null
        override suspend fun stream(afterId: Long, receive: suspend (RealtimeSignal) -> Unit) {
            attempts++; streamGate?.let { streamGate = null; it.await() }
            nextStreamFailure?.let { nextStreamFailure = null; throw it }
            if (nextOpenless) { nextOpenless = false; return }
            val stream = Stream(afterId, receive); streams += stream; active++; maximumActive = maxOf(maximumActive, active)
            try { receive(RealtimeSignal.Opened); for (signal in stream.signals) receive(signal) }
            finally { active-- }
        }
        override suspend fun heartbeat(connectionId: String, roomId: Long?, interacted: Boolean): PresenceStatus {
            writes += Call(connectionId, roomId, interacted); activeWrites++; maximumWrites = maxOf(maximumWrites, activeWrites)
            try {
                writeGate?.let { writeGate = null; it.await() }
                nextPresenceFailure?.let { nextPresenceFailure = null; throw it }
                return nextStatus?.also { nextStatus = null } ?: PresenceStatus(roomId, 0, null, false, 45)
            } finally { activeWrites-- }
        }
        override suspend fun presence(roomId: Long): List<PresenceUser> {
            presenceReads++; return listOf(PresenceUser(7, "Viewer", false, 0, 2))
        }
    }
    companion object {
        private fun event(id: Long, type: String = "future_event", room: Long? = null, message: String? = null,
            position: Long = id) =
            RealtimeEvent(id, type, room, null, JsonObject(buildMap {
                if (message != null) put("message", JsonPrimitive(message))
                if (type == "presence_changed") { put("room_id", JsonPrimitive(room)); put("user_id", JsonPrimitive(7)) }
            }), Instant.EPOCH, position = position)
    }
}
