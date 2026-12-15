package io.github.thiesi.chitchat.feature.share

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.direct.DirectConversation
import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.share.SharedContent
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.ui.ListSection
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.RoomLantern
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.directError
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.rooms.roomError

/** The rooms someone can write in. A guest only where the room lets guests write. */
internal fun shareRooms(rooms: List<RoomInfo>, guest: Boolean) = rooms.filter { it.isMember && (!guest || it.guestAccess == "write") }

/** The people someone has a conversation with, without the ones who can't be written to as far as the server has said. */
internal fun sharePeople(conversations: List<DirectConversation>) =
    conversations.filter { it.available != false && it.relationship?.messagingAvailable != false && !it.peer.username.isNullOrBlank() }

/** A guest can't send files, so only the text of a share is left. */
internal fun shareUsable(content: SharedContent, guest: Boolean) = content.problem == null && (content.text != null || (content.file != null && !guest))

/**
 * Where should this go? (docs/milestones/share-in.md) It shows what another app shared and the conversations it can go to.
 * Choosing one only fills its message field; the person still sends. Going back drops the share.
 */
@Composable
internal fun ShareScreen(content: SharedContent, session: SessionState, rooms: RoomsViewModel, inbox: DirectInboxViewModel?,
    isCurrentEntry: () -> Boolean, onRoom: (Long) -> Unit, onPerson: (Long) -> Unit) {
    val guest = session.user?.guest == true
    val usable = shareUsable(content, guest)
    val roomState by rooms.state.collectAsStateWithLifecycle()
    val inboxState = inbox?.takeIf { !guest }?.state?.collectAsStateWithLifecycle()?.value
    val activity = LocalActivity.current
    val owner = remember { Any() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { rooms.foreground(owner); if (!guest) inbox?.foreground(owner) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) {
            if (isCurrentEntry()) rooms.background() else rooms.departed(owner)
            if (!guest) inbox?.background(owner)
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val allRooms = shareRooms(roomState.rooms, guest)
    val allPeople = sharePeople(inboxState?.inbox?.conversations.orEmpty())
    fun matches(name: String?) = name?.contains(query.trim(), ignoreCase = true) == true
    val shownRooms = allRooms.filter { matches(it.name) }
    val shownPeople = allPeople.filter { matches(it.peer.username) }
    val searchable = allRooms.size + allPeople.size > SEARCH_FROM || query.isNotEmpty()
    LazyColumn(Modifier.fillMaxSize().testTag("share_places")) {
        item(key = "what") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SharedPreview(content, withFile = !guest)
                when {
                    content.problem == SharedContent.Problem.TOO_LONG -> Text(stringResource(R.string.share_too_long), Modifier.testTag("share_problem"))
                    content.problem != null -> Text(stringResource(R.string.share_unreadable), Modifier.testTag("share_problem"))
                    !usable -> Text(stringResource(R.string.share_guest_file), Modifier.testTag("share_problem"))
                    else -> {
                        if (guest && content.file != null) Text(stringResource(R.string.share_guest_text_only), Modifier.testTag("share_guest_text_only"))
                        Text(stringResource(R.string.share_hint), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
                    }
                }
                if (usable && searchable) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("share_filter"),
                    label = { Text(stringResource(R.string.share_filter)) }, singleLine = true, shape = MaterialTheme.shapes.medium)
            }
        }
        if (!usable) return@LazyColumn
        if (shownRooms.isNotEmpty()) item(key = "rooms") { ListSection(stringResource(R.string.share_rooms)) }
        items(shownRooms, key = { "room:${it.id}" }) { room ->
            ListRow(room.name, null, room.name, "share_room:${room.id}", onClick = { onRoom(room.id) }) {
                RoomLantern(room.name, room.id, locked = room.visibility == "private")
            }
        }
        if (shownPeople.isNotEmpty()) item(key = "people") { ListSection(stringResource(R.string.share_people)) }
        items(shownPeople, key = { "person:${it.peer.id}" }) { conversation ->
            val name = conversation.peer.username.orEmpty()
            ListRow(name, null, name, "share_person:${conversation.peer.id}", onClick = { onPerson(conversation.peer.id) }) {
                Pebble(name, conversation.peer.id, size = 48.dp)
            }
        }
        item(key = "state") {
            val roomsPending = !roomState.loaded && (roomState.busy || roomState.syncing)
            val peoplePending = inboxState != null && inboxState.inbox == null && inboxState.busy
            val failed = (!roomState.loaded && roomState.error != null) || (inboxState != null && inboxState.inbox == null && inboxState.error != null)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (roomsPending || peoplePending) {
                    if (allRooms.isEmpty() && allPeople.isEmpty()) LoadingRows(Lantern.room) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (!roomState.loaded) roomState.error?.let { InlineError(roomError(it, refreshShown = false)) }
                if (inboxState?.inbox == null) inboxState?.error?.let { InlineError(directError(it)) }
                if (failed && !roomsPending && !peoplePending) LanternTextButton(onClick = {
                    if (!roomState.loaded) rooms.refresh()
                    if (inboxState?.inbox == null) inbox?.refresh()
                }, modifier = Modifier.testTag("share_retry")) { Text(stringResource(R.string.share_retry)) }
                if (!roomsPending && !peoplePending && !failed) when {
                    allRooms.isEmpty() && allPeople.isEmpty() -> Text(stringResource(if (guest) R.string.share_empty_guest else R.string.share_empty))
                    shownRooms.isEmpty() && shownPeople.isEmpty() -> Text(stringResource(R.string.share_no_match))
                }
            }
        }
    }
}

/** What's being shared, so nobody picks a place for the wrong thing: the file's name, and the start of the text. */
@Composable
private fun SharedPreview(content: SharedContent, withFile: Boolean) {
    if (content.text == null && (content.file == null || !withFile)) return
    var read by remember(content) { mutableStateOf<PickedAttachmentRead?>(null) }
    LaunchedEffect(content) { read = content.file?.open() }
    Column(Modifier.fillMaxWidth().background(ChitChatTheme.colors.raised, MaterialTheme.shapes.medium).padding(16.dp)
        .testTag("share_preview").semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (content.file != null && withFile) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(if (read?.mimeType?.startsWith("image/") == true) R.drawable.ic_image else R.drawable.ic_document), null,
                Modifier.size(24.dp), tint = ChitChatTheme.colors.textMuted)
            Text(read?.filename?.let(io.github.thiesi.chitchat.core.media.FileNames::withoutBidiControls) ?: stringResource(R.string.share_one_file),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        content.text?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis) }
    }
}

private const val SEARCH_FROM = 8
