package io.github.thiesi.chitchat.feature.conversation

import io.github.thiesi.chitchat.core.realtime.RealtimePhase

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.realtime.PresencePhase
import io.github.thiesi.chitchat.core.realtime.RealtimeState
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.SheetNote
import io.github.thiesi.chitchat.core.ui.SheetRow
import kotlinx.coroutines.delay

@Composable
internal fun RoomPresencePanel(state: RealtimeState?, eligible: Boolean, canEnter: Boolean, people: Boolean = true,
    /** Opens someone's card from the list; null where there are no cards (guests). */
    onPerson: ((Long) -> Unit)? = null, enter: () -> Unit) {
    val phase = state?.presencePhase ?: PresencePhase.NONE
    val status = state?.presence
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val received = remember(status) { state?.presenceReceivedAtMillis?.takeIf { it > 0 } ?: System.currentTimeMillis() }
    var remaining by remember(status) { mutableIntStateOf(status?.warningSeconds ?: 0) }
    var usersOpen by remember { mutableStateOf(false) }
    LaunchedEffect(status, lifecycle) {
        if (status?.warningSeconds != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                remaining = (status.warningSeconds - ((System.currentTimeMillis() - received).coerceAtLeast(0) / 1000).toInt()).coerceAtLeast(0)
                if (remaining > 0) delay(1000)
            } while (remaining > 0)
        }
    }
    LaunchedEffect(phase, state?.presenceStale) {
        if (phase !in setOf(PresencePhase.ACTIVE, PresencePhase.WARNING) || state?.presenceStale != false) usersOpen = false
    }
    // In the room's sheet the people are a row of their own; above the messages only the line and Stay show.
    Column(if (people) Modifier.padding(horizontal = SheetEdge, vertical = 4.dp) else Modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(presenceStatus(eligible, phase)), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (eligible && phase == PresencePhase.WARNING) {
            Text(pluralStringResource(R.plurals.presence_remaining, remaining, remaining))
            TextButton(onClick = enter, enabled = canEnter) { Text(stringResource(R.string.presence_stay)) }
        }
        if (people && phase in setOf(PresencePhase.ACTIVE, PresencePhase.WARNING) && state?.presenceStale == true)
            Text(stringResource(R.string.presence_list_stale))
    }
    if (people && phase in setOf(PresencePhase.ACTIVE, PresencePhase.WARNING) && state != null && !state.presenceStale) SheetRow(R.drawable.ic_people,
        pluralStringResource(R.plurals.presence_people, state.users.size, state.users.size), { usersOpen = true }, "presence_open")
    if (usersOpen && state != null && !state.presenceStale) ChoiceSheet(stringResource(R.string.presence_people_title), "presence_people",
        { usersOpen = false }, scrolls = false) {
        LazyColumn(Modifier.fillMaxWidth()) {
            if (state.users.isEmpty()) item { SheetNote(stringResource(R.string.presence_nobody)) }
            items(state.users, key = { it.id }) { user ->
                val open = stringResource(R.string.profile_open)
                Row(Modifier.fillMaxWidth().testTag("presence_person:${user.id}")
                    .then(if (onPerson == null) Modifier else Modifier.clickable(onClickLabel = open, role = Role.Button) { usersOpen = false; onPerson(user.id) })
                    .heightIn(min = 52.dp).padding(horizontal = SheetEdge, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // A guest has no picture or colour of its own (visual-vocabulary.md), so nothing is asked for its id.
                    Pebble(user.username, user.id, size = 40.dp, guest = user.guest)
                    Text(if (user.guest) stringResource(R.string.presence_guest, user.username) else user.username,
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** This person's own presence in words, never anyone else's. */
@androidx.annotation.StringRes
internal fun presenceStatus(eligible: Boolean, phase: PresencePhase): Int = when {
    !eligible -> R.string.presence_reading_only
    phase == PresencePhase.EXPIRED -> R.string.presence_expired
    phase == PresencePhase.ERROR -> R.string.presence_failed
    phase == PresencePhase.CONNECTING -> R.string.presence_entering
    phase == PresencePhase.ACTIVE -> R.string.presence_active
    phase == PresencePhase.WARNING -> R.string.presence_warning
    else -> R.string.presence_inactive
}

/**
 * The line under a room's name. "Here" counts this person too and comes only from current presence after entering. While
 * offline, updating or not entered it says so and never shows an old number (P-86).
 */
@Composable
internal fun roomBarSubtitle(connection: RealtimeState?, here: RealtimeState?): String? {
    if (connection == null) return null
    val phase = here?.presencePhase ?: PresencePhase.NONE
    return when {
        connection.phase == RealtimePhase.OFFLINE -> stringResource(R.string.presence_unknown_offline)
        phase == PresencePhase.CONNECTING -> stringResource(R.string.presence_entering)
        here == null || phase != PresencePhase.ACTIVE && phase != PresencePhase.WARNING -> stringResource(R.string.presence_reading_only)
        here.presenceStale -> stringResource(R.string.presence_list_stale)
        here.users.size <= 1 -> stringResource(R.string.presence_only_you)
        else -> pluralStringResource(R.plurals.presence_people, here.users.size, here.users.size)
    }
}
