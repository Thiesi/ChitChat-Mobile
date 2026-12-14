package io.github.thiesi.chitchat.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.core.realtime.RealtimeController
import io.github.thiesi.chitchat.core.realtime.RealtimePhase
import io.github.thiesi.chitchat.core.realtime.RealtimeState
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Every new account/lifecycle scope reconciles even if its predecessor dropped buffered hints. */
@Composable
internal fun RealtimeConsumers(realtime: RealtimeController?, session: SessionState,
    rooms: RoomsViewModel, conversations: ConversationViewModel, inbox: DirectInboxViewModel? = null,
    direct: DirectThreadViewModel? = null, onSessionChanged: () -> Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(realtime, lifecycle, inbox, direct, session.server, session.generation, session.phase,
        session.user?.id, session.user?.sessionVersion) {
        if (realtime == null || !session.signedIn) return@LaunchedEffect
        fun currentSession(): Boolean {
            val actual = conversations.session.value
            return actual.signedIn && actual.server == session.server &&
                actual.generation == session.generation && actual.user?.id == session.user?.id &&
                actual.user?.sessionVersion == session.user?.sessionVersion
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                realtime.events.collect { event ->
                    if (!currentSession()) return@collect
                    // Payloads are validated upstream. They invalidate HTTP; never display a raw event
                    // as personalized message/reaction metadata or advance a message/read cursor.
                    when (event.type) {
                        "rooms_changed" -> { rooms.invalidate(); conversations.invalidate() }
                        "room_message", "message_deleted", "ping", "message_reaction_changed" -> if (event.roomId != null) {
                            rooms.invalidate()
                            if (conversations.state.value.roomId == event.roomId) conversations.invalidate()
                        } else if (event.type in setOf("message_deleted", "message_reaction_changed")) {
                            inbox?.invalidate(); direct?.invalidate()
                        }
                        // A name shows in every list, and only a fresh read shows the right one. The account's own
                        // session is read again only when it still has another name (this app's own choice doesn't).
                        "user_renamed" -> {
                            rooms.invalidate(); conversations.invalidate(); inbox?.invalidate(); direct?.invalidate()
                            val user = event.payload["user"] as? kotlinx.serialization.json.JsonObject
                            val own = conversations.session.value.user
                            if ((user?.get("id") as? kotlinx.serialization.json.JsonPrimitive)?.content == own?.id?.toString() &&
                                (user?.get("username") as? kotlinx.serialization.json.JsonPrimitive)?.content != own?.username) onSessionChanged()
                        }
                        // #496: whether this account may upload changed, or the server's setting did (a broadcast);
                        // the session's own uploads_allowed is the answer, never the event's value.
                        "uploads_allowed_changed" -> onSessionChanged()
                        "direct_message" -> { inbox?.invalidate(); direct?.invalidate() }
                    }
                }
            }
            launch {
                followReconcileHints(realtime.state, session.generation, ::currentSession,
                    lost = { rooms.connectionLost(); conversations.connectionLost(); inbox?.connectionLost(); direct?.connectionLost() },
                    invalidate = { rooms.invalidate(); conversations.invalidate(); inbox?.invalidate(); direct?.invalidate() })
            }
        }
    }
}

/**
 * What [RealtimeConsumers] does with the coordinator's state: a failed or offline connection marks the screens stale, and
 * each new reconcileVersion (outside OFFLINE) invalidates them once. Separate from the composable so a JVM test can drive
 * it with the real coordinator (#429).
 */
internal suspend fun followReconcileHints(states: Flow<RealtimeState>, generation: Long, current: () -> Boolean,
    lost: () -> Unit, invalidate: () -> Unit) {
    var reconciledHint = -1L
    states.map { Hint(it.generation, it.reconcileVersion, it.phase, it.error != null) }
        .distinctUntilChanged().collect { hint ->
            if (current() && hint.generation == generation) {
                if (hint.phase == RealtimePhase.OFFLINE || hint.phase == RealtimePhase.ERROR || hint.failed) lost()
                if (hint.phase != RealtimePhase.OFFLINE && hint.revision != reconciledHint) {
                    reconciledHint = hint.revision
                    invalidate()
                }
            }
        }
}

private data class Hint(val generation: Long, val revision: Long, val phase: RealtimePhase, val failed: Boolean)
