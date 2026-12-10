package io.github.thiesi.chitchat.app

import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.realtime.*
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * #429, the issue's own check: the real coordinator, the reconcile-hint path RealtimeConsumers runs
 * ([followReconcileHints]) and the real ConversationViewModel. Every conversation sync starts with context(). The server
 * ends a stream after 25 s; a clean end must cause no sync. #447: only a fresh context (fresh = true) bootstraps the
 * session in SessionConversationRepository (refreshedAccess, session.php), so [Conversations.freshContexts] plus the
 * coordinator's [Sessions.refreshes] count session reads; an invalidation sync's context joins and never starts one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeReconcileWiringTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = Conversations()
    private lateinit var model: ConversationViewModel

    @Before fun start() { Dispatchers.setMain(dispatcher) }
    @After fun stop() { model.cancel(); Dispatchers.resetMain() }

    @Test fun threeCleanStreamEndsSyncNothingAndAFailedOneSyncs() = runTest(dispatcher) {
        val streams = Streams(api.session)
        val sessions = Sessions(api.session)
        val coordinator = RealtimeCoordinator(streams, sessions, backgroundScope, object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(testScheduler.currentTime)
        }, uuid = { "connection" }, backoff = { 1_000 })
        model = ConversationViewModel(api, coordinator)
        model.foreground(); model.open(42, interacted = true); runCurrent()
        var lost = 0
        backgroundScope.launch {
            followReconcileHints(coordinator.state, api.session.value.generation, { true },
                lost = { lost++ }, invalidate = { model.invalidate() })
        }
        coordinator.setForeground(true); runCurrent()
        assertEquals(1, streams.opened.size)
        val settled = api.contexts

        repeat(3) {
            streams.opened.last().close(); runCurrent(); advanceTimeBy(1_000); runCurrent()
        }
        assertEquals(4, streams.opened.size)
        assertEquals(RealtimePhase.LIVE, coordinator.state.value.phase)
        assertEquals("Three clean ends: no conversation sync, so no session read", settled, api.contexts)
        assertEquals(0, lost)

        streams.opened.last().close(ApiFailure(FailureKind.NETWORK)); runCurrent()
        assertEquals("A failed end still syncs", settled + 1, api.contexts)
        advanceTimeBy(1_000); runCurrent()
        assertEquals("And its next Opened, as before #429", settled + 2, api.contexts)
        assertTrue("A failure marks the screen stale", lost > 0)
        assertEquals("#447: one session read for the reconnect, the coordinator's", 1, sessions.refreshes)
        assertEquals("#447: its syncs join it and start none; only entry was fresh", 1, api.freshContexts)
    }

    /** #447: with a conversation open and LIVE, events and the 60 s tick sync without any session read. */
    @Test fun eventsAndTheTickSyncWithoutReadingTheSession() = runTest(dispatcher) {
        val streams = Streams(api.session)
        val sessions = Sessions(api.session)
        val coordinator = RealtimeCoordinator(streams, sessions, backgroundScope, object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(testScheduler.currentTime)
        }, uuid = { "connection" }, backoff = { 1_000 })
        model = ConversationViewModel(api, coordinator)
        model.foreground(); model.open(42, interacted = true); runCurrent()
        backgroundScope.launch {
            followReconcileHints(coordinator.state, api.session.value.generation, { true }, lost = {}, invalidate = { model.invalidate() })
        }
        coordinator.setForeground(true); runCurrent()
        val settled = api.contexts
        assertEquals("Entry", 1, api.freshContexts)
        for (id in 1L..3L) {
            streams.opened.last().trySend(RealtimeSignal.Event(RealtimeEvent(id, "future_event", null, null,
                JsonObject(emptyMap()), Instant.EPOCH, position = id))); runCurrent()
        }
        assertTrue("Events with no subscriber reconcile, so the screen syncs", api.contexts > settled)
        val afterEvents = api.contexts
        repeat(65) { streams.opened.last().close(); runCurrent(); advanceTimeBy(1_000); runCurrent() }
        assertTrue("The 60 s tick syncs", api.contexts > afterEvents)
        assertEquals("No sync read the session", 1, api.freshContexts)
        assertEquals("Neither did the coordinator", 0, sessions.refreshes)
    }

    /**
     * #449, the issue's own check: an event's sync refused because a bootstrap is running shows no stale line or error,
     * and runs exactly once when the bootstrap ends, here in a state equal to the one before it (no distinct emission).
     */
    @Test fun anEventSyncRefusedDuringABootstrapWaitsSilentlyAndRunsOnceAfterIt() = runTest(dispatcher) {
        val streams = Streams(api.session)
        val sessions = Sessions(api.session)
        val coordinator = RealtimeCoordinator(streams, sessions, backgroundScope, object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(testScheduler.currentTime)
        }, uuid = { "connection" }, backoff = { 1_000 })
        model = ConversationViewModel(api, coordinator)
        model.foreground(); model.open(42, interacted = true); runCurrent()
        backgroundScope.launch {
            followReconcileHints(coordinator.state, api.session.value.generation, { true }, lost = {}, invalidate = { model.invalidate() })
        }
        coordinator.setForeground(true); runCurrent()
        val settled = api.contexts
        val before = api.session.value
        api.refuseNext = true
        streams.opened.last().trySend(RealtimeSignal.Event(RealtimeEvent(1, "future_event", null, null,
            JsonObject(emptyMap()), Instant.EPOCH, position = 1))); runCurrent()
        assertEquals("The refused sync", settled + 1, api.contexts)
        assertFalse("No stale line", model.state.value.stale); assertNull(model.state.value.syncError)
        api.session.value = before; runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("Exactly one re-run", settled + 2, api.contexts)
        assertFalse(model.state.value.stale); assertNull(model.state.value.syncError)
        assertEquals("Only entry read the session", 1, api.freshContexts); assertEquals(0, sessions.refreshes)
    }

    private class Sessions(override val state: MutableStateFlow<SessionState>) : SessionController {
        override suspend fun connect(server: ServerAddress?) = Unit
        override suspend fun signIn(username: String, password: String, restore: Boolean) = Unit
        override suspend fun completeRecovery(code: String) = Unit
        var refreshes = 0
        override suspend fun refresh() { refreshes++ }
        override suspend fun signOut() = Unit
        override suspend fun selectAuthFlow(flow: AuthFlow) = Unit
        override suspend fun prepareRegistration() = Unit
        override suspend fun register(username: String, password: String, birthDate: String?) = Unit
    }

    /** Each stream opens, then runs until the test closes it: normally (the server's 25 s end) or with a failure. */
    private class Streams(override val session: MutableStateFlow<SessionState>) : RealtimeOperations {
        val opened = mutableListOf<Channel<RealtimeSignal>>()
        override suspend fun stream(afterId: Long, receive: suspend (RealtimeSignal) -> Unit) {
            val signals = Channel<RealtimeSignal>(Channel.UNLIMITED); opened += signals
            receive(RealtimeSignal.Opened); for (signal in signals) receive(signal)
        }
        override suspend fun heartbeat(connectionId: String, roomId: Long?, interacted: Boolean) =
            PresenceStatus(roomId, 0, null, false, 45)
        override suspend fun presence(roomId: Long) = emptyList<PresenceUser>()
    }

    private class Conversations : ConversationOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        var contexts = 0; var freshContexts = 0
        override suspend fun context(roomId: Long, fresh: Boolean): ConversationContext {
            if (fresh) freshContexts++
            val context = context(roomId)
            if (refuseNext && !fresh) {
                // #449: a bootstrap (e.g. ON_START's) began as this sync asked for access: SessionRepository's busy refusal.
                refuseNext = false; session.value = session.value.copy(busy = true)
                throw io.github.thiesi.chitchat.core.session.busyRefusal() // #442: openAccess's busy refusal
            }
            return context
        }
        var refuseNext = false
        private val rows = listOf(message(2), message(3))
        override suspend fun context(roomId: Long): ConversationContext {
            contexts++
            return ConversationContext(RoomInfo(roomId, "lounge", "Lounge", "", "public", 0, 0, 7, "member", false, "none", 2, 1),
                ChatPolicy(emptySet(), null, DisplayPreferences()))
        }
        override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
            val page = rows.filter { beforeId == null || it.id < beforeId }.takeLast(limit)
            return MessagePage(page, page.firstOrNull()?.id, page.size == limit)
        }
        override suspend fun window(roomId: Long, lowerInclusive: Long, upperInclusive: Long?) =
            WindowSnapshot(rows.filter { it.id >= lowerInclusive && (upperInclusive == null || it.id <= upperInclusive) },
                true, lowerInclusive, true)
        override suspend fun pings(roomId: Long) = emptyList<RoomPing>()
        override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult = error("No send in this test")
        override suspend fun read(roomId: Long, messageId: Long) = messageId
    }

    companion object {
        private fun message(id: Long) = RoomMessage(id, 42, 8, "Fixture user", "text", "Fixture $id", false, "2026-10-20T12:00:00Z")
    }
}
