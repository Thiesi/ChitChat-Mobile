package io.github.thiesi.chitchat.feature.rooms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.rooms.RoomCandidate
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomInvitation
import io.github.thiesi.chitchat.core.rooms.RoomMember
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.ui.ListSection
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.RoomLantern
import io.github.thiesi.chitchat.core.ui.SheetNote
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.noBreakDate
import io.github.thiesi.chitchat.core.ui.rememberRateLineReveal
import io.github.thiesi.chitchat.feature.account.AccountRow
import io.github.thiesi.chitchat.feature.auth.installationOf
import java.time.Instant
import java.time.ZoneId

/**
 * Manage room (administration.md): the room's settings, the people in it and the invitations nobody has answered. For its
 * owner and for the roles that manage every room; the server decides again on every request.
 */
@Composable
fun ManageRoomScreen(model: ManageRoomViewModel, session: SessionState, roomId: Long, onSettings: () -> Unit, onInvite: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.open(roomId) }
    val snapshot = state.snapshot
    var person by rememberSaveable { mutableLongStateOf(0) }
    var invitation by rememberSaveable { mutableLongStateOf(0) }
    var removing by rememberSaveable { mutableLongStateOf(0) }
    var filter by remember { mutableStateOf("") } // A typed name never reaches saved state.
    LazyColumn(Modifier.fillMaxSize().testTag("manage_room")) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                snapshot?.let { RoomHeader(it.room) }
                ManageNotices(state, session, model::load) { it !is RoomChange.Settings }
            }
        }
        if (snapshot == null) {
            if (state.loading) item(key = "loading") { LoadingRows(Lantern.person, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            return@LazyColumn
        }
        item(key = "actions") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                AccountRow(stringResource(R.string.room_settings), roomSummary(snapshot.room), "manage_settings", onSettings)
                AccountRow(stringResource(R.string.room_invite), stringResource(if (snapshot.room.visibility == "private")
                    R.string.room_invite_private_hint else R.string.room_invite_hint), "manage_invite", onInvite)
            }
        }
        if (snapshot.invitations.isNotEmpty()) {
            item(key = "invitations") { ListSection(stringResource(R.string.room_invitations, snapshot.invitations.size)) }
            items(snapshot.invitations, key = { "invitation:${it.id}" }) { row ->
                val line = invitationLine(row)
                ListRow(row.username, AnnotatedString(line), "${row.username}, $line", "manage_invitation:${row.id}",
                    onClick = { invitation = row.id }) { Pebble(row.username, row.id, size = 48.dp) }
            }
        }
        item(key = "members") { ListSection(stringResource(R.string.room_members, snapshot.members.size)) }
        if (snapshot.members.size > FILTER_FROM) item(key = "filter") {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("manage_filter"),
                label = { Text(stringResource(R.string.rooms_transfer_filter)) }, singleLine = true, shape = MaterialTheme.shapes.medium)
        }
        val shown = snapshot.members.filter { filter.isBlank() || it.username.contains(filter.trim(), ignoreCase = true) }
        items(shown, key = { "member:${it.id}" }) { row ->
            val line = memberLine(row, session.user?.id == row.id)
            ListRow(row.username, AnnotatedString(line), "${row.username}, $line", "manage_member:${row.id}", wholeLine = true, onClick = { person = row.id }) {
                Pebble(row.username, row.id, size = 48.dp)
            }
        }
        item(key = "footer") {
            Text(stringResource(R.string.room_delete_on_website, installationOf(session)), Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = ChitChatTheme.colors.textMuted)
        }
    }
    if (snapshot == null) return
    // Someone who's gone from the list takes their sheet with them.
    snapshot.members.firstOrNull { it.id == person }?.let { member ->
        MemberSheet(member, self = member.id == session.user?.id, enabled = state.canChange, onDismiss = { person = 0 },
            onModerator = { person = 0; model.setModerator(member, it) }, onRemove = { person = 0; removing = member.id })
    }
    snapshot.invitations.firstOrNull { it.id == invitation }?.let { row ->
        ChoiceSheet(row.username, "invitation_sheet", { invitation = 0 }, subtitle = invitationLine(row), subtitleLines = Int.MAX_VALUE, leading = { Pebble(row.username, row.id, size = 48.dp) }) {
            SheetRow(R.drawable.ic_close, stringResource(R.string.room_withdraw), { invitation = 0; model.withdraw(row) }, "invitation_withdraw",
                enabled = state.canChange, destructive = true)
        }
    }
    snapshot.members.firstOrNull { it.id == removing }?.let { member ->
        RemoveMemberDialog(member, snapshot.room, state.canChange, onCancel = { removing = 0 }) { removing = 0; model.remove(member, it) }
    }
}

@Composable
private fun RoomHeader(room: RoomInfo) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RoomLantern(room.name, room.id, locked = room.visibility == "private")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(room.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (room.infoLine.isNotBlank()) Text(room.infoLine, color = ChitChatTheme.colors.textMuted)
        }
    }
}

/** What's going on with this room: loading again, a failed read, and what the last change came to. */
@Composable
internal fun ManageNotices(state: ManageRoomUi, session: SessionState, onCheck: () -> Unit, shows: (RoomChange) -> Boolean) {
    if (state.working != null || state.loading && state.snapshot != null) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("manage_busy"))
    state.lost?.let { Text(stringResource(if (it.status == 403) R.string.room_manage_lost else R.string.rooms_unavailable),
        Modifier.testTag("manage_lost").semantics { liveRegion = LiveRegionMode.Polite }) }
    state.loadError?.takeIf { state.outcome?.result != ChangeResult.UNSURE }?.let {
        InlineError(if (it.kind == FailureKind.NETWORK || it.kind == FailureKind.TIMEOUT) stringResource(R.string.room_manage_load_failed)
            else roomError(it, refreshShown = false))
        LanternTextButton(onClick = onCheck, enabled = !state.loading && !session.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("manage_retry")) {
            Text(stringResource(R.string.retry))
        }
    }
    val outcome = state.outcome ?: return
    if (outcome.result == ChangeResult.UNSURE) WarningNotice(stringResource(R.string.room_change_unsure_lead), stringResource(R.string.room_change_unsure_body),
        Modifier.testTag("manage_unsure")) {
        LanternTextButton(onClick = onCheck, enabled = !state.loading && !session.busy, modifier = Modifier.testTag("manage_check")) {
            Text(stringResource(R.string.rooms_transfer_check))
        }
    } else if (shows(outcome.change)) when (outcome.result) {
        ChangeResult.DONE -> Text(doneText(outcome.change), Modifier.testTag("manage_outcome").semantics { liveRegion = LiveRegionMode.Polite })
        ChangeResult.NOT_THERE -> Text(stringResource(R.string.room_change_not_there), Modifier.testTag("manage_outcome")
            .semantics { liveRegion = LiveRegionMode.Polite })
        else -> InlineError(refusalText(outcome))
    }
}

@Composable
private fun doneText(change: RoomChange) = when (change) {
    is RoomChange.Settings -> stringResource(R.string.room_settings_saved)
    is RoomChange.Moderator -> stringResource(if (change.moderator) R.string.room_moderator_made else R.string.room_moderator_unmade, change.name)
    is RoomChange.Remove -> stringResource(R.string.room_member_removed, change.name)
    is RoomChange.Invite -> stringResource(R.string.room_invited, change.name)
    is RoomChange.Withdraw -> stringResource(R.string.room_withdrawn, change.name)
}

@Composable
private fun refusalText(outcome: RoomChangeOutcome): String {
    val failure = outcome.failure ?: return stringResource(R.string.request_rejected)
    val name = outcome.change.name
    return when (failure.code) {
        "owner_membership_immutable", "owner_role_immutable" -> stringResource(R.string.room_owner_fixed, name)
        "membership_not_found" -> stringResource(R.string.rooms_transfer_not_member, name)
        "guest_cannot_moderate" -> stringResource(R.string.room_guest_moderator, name)
        "already_a_member" -> stringResource(R.string.room_already_member, name)
        "user_not_found" -> stringResource(R.string.room_person_gone)
        "invitation_not_found" -> stringResource(R.string.room_invitation_gone, name)
        "forbidden" -> if (outcome.change is RoomChange.Remove) stringResource(R.string.room_remove_rank, name) else stringResource(R.string.room_manage_lost)
        else -> roomError(failure, refreshShown = false)
    }
}

@Composable
private fun memberLine(member: RoomMember, self: Boolean) = listOfNotNull(
    stringResource(R.string.room_member_you).takeIf { self },
    stringResource(when (member.role) { "owner" -> R.string.rooms_role_owner; "moderator" -> R.string.rooms_role_moderator; else -> R.string.rooms_role_member }),
    stringResource(R.string.room_member_here).takeIf { member.here },
    member.joinedAt?.let { stringResource(R.string.room_member_joined, day(it)) }).joinToString(" · ")

@Composable
private fun invitationLine(invitation: RoomInvitation) = invitation.at?.let { stringResource(R.string.room_invited_by_on, invitation.invitedBy, day(it)) }
    ?: stringResource(R.string.room_invited_by, invitation.invitedBy)

@Composable
private fun day(at: Instant) = noBreakDate(at.atZone(ZoneId.systemDefault()), io.github.thiesi.chitchat.core.ui.shownLocale())

@Composable
private fun roomSummary(room: RoomInfo) = listOfNotNull(stringResource(visibilityLabel(room.visibility)),
    if (room.guestAccess == "none") null else stringResource(R.string.rooms_guest_value, stringResource(guestLabel(room.guestAccess))),
    if (room.minimumAge == 0) null else stringResource(R.string.rooms_age_value, room.minimumAge)).joinToString(" · ")

@Composable
private fun MemberSheet(member: RoomMember, self: Boolean, enabled: Boolean, onDismiss: () -> Unit, onModerator: (Boolean) -> Unit, onRemove: () -> Unit) {
    ChoiceSheet(member.username, "member_sheet", onDismiss, subtitle = memberLine(member, self), subtitleLines = Int.MAX_VALUE, leading = { Pebble(member.username, member.id, size = 48.dp) }) {
        when {
            member.role == "owner" -> SheetNote(stringResource(if (self) R.string.room_owner_note_self else R.string.room_owner_note))
            self -> SheetNote(stringResource(R.string.room_self_note))
            else -> {
                val moderator = member.role == "moderator"
                SheetNote(stringResource(R.string.room_moderator_note))
                SheetRow(R.drawable.ic_people, stringResource(if (moderator) R.string.room_moderator_remove else R.string.room_moderator_make),
                    { onModerator(!moderator) }, "member_moderator", enabled = enabled)
                SheetRow(R.drawable.ic_sign_out, stringResource(R.string.room_member_remove), onRemove, "member_remove", enabled = enabled, destructive = true)
            }
        }
    }
}

@Composable
private fun RemoveMemberDialog(member: RoomMember, room: RoomInfo, enabled: Boolean, onCancel: () -> Unit, onRemove: (Boolean) -> Unit) {
    var announce by rememberSaveable(member.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onCancel, modifier = Modifier.lanternDialogEdge().testTag("remove_member"),
        title = { Text(stringResource(R.string.room_member_remove_title, member.username, room.name)) },
        text = { DialogScrollBody {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (room.visibility == "private") R.string.room_member_remove_private else R.string.room_member_remove_open))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(announce, role = Role.Switch) { announce = it }.testTag("remove_announce"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.room_member_announce))
                        Text(stringResource(R.string.room_member_announcement, member.username), style = MaterialTheme.typography.bodyMedium,
                            color = ChitChatTheme.colors.textMuted)
                    }
                    Switch(announce, onCheckedChange = null)
                }
            }
        } },
        dismissButton = { LanternTextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { LanternTextButton(onClick = { onRemove(announce) }, enabled = enabled, modifier = Modifier.testTag("remove_confirm")) {
            Text(stringResource(R.string.room_member_remove_confirm), color = if (enabled) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted)
        } })
}

/** Invite someone: one explicit lookup by the start of a name, then one invitation after a question. */
@Composable
fun InviteToRoomScreen(model: ManageRoomViewModel, session: SessionState, roomId: Long) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.open(roomId) }
    val focus = LocalFocusManager.current
    val room = state.snapshot?.room
    var inviting by remember { mutableStateOf<RoomCandidate?>(null) }
    val submit = { model.search(); if (!model.state.value.invalidQuery) focus.clearFocus() }
    LazyColumn(Modifier.fillMaxSize().testTag("invite_to_room")) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                room?.let { RoomHeader(it) }
                ManageNotices(state, session, model::load) { it is RoomChange.Invite }
                if (state.lost != null) return@Column
                OutlinedTextField(state.query, model::updateQuery, Modifier.fillMaxWidth().testTag("invite_query"),
                    label = { Text(stringResource(R.string.room_invite_name)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
                    shape = MaterialTheme.shapes.medium)
                if (state.invalidQuery) InlineError(stringResource(R.string.room_invite_search_help))
                if (state.query.isNotBlank()) PrimaryButton(onClick = submit, Modifier.testTag("invite_search"), enabled = !state.searching && !session.busy) {
                    Text(stringResource(R.string.room_invite_search))
                }
                if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                val searchReveal = rememberRateLineReveal()
                RateWaitDialogLine(session, state.searchLimit, R.string.rate_wait_search, R.string.rate_wait_search_unknown, "invite_search_rate",
                    Modifier.fillMaxWidth().then(searchReveal.modifier), parity = state.searchRefusals % 2 == 1, onShown = searchReveal.onShown)
                val inviteReveal = rememberRateLineReveal()
                RateWaitDialogLine(session, state.inviteLimit, R.string.rate_wait_invites, R.string.rate_wait_invites_unknown, "invite_rate",
                    Modifier.fillMaxWidth().then(inviteReveal.modifier), parity = state.inviteRefusals % 2 == 1, onShown = inviteReveal.onShown)
                state.searchError?.let { InlineError(if (it.kind == FailureKind.NETWORK || it.kind == FailureKind.TIMEOUT)
                    stringResource(R.string.room_invite_search_failed) else roomError(it, refreshShown = false)) }
                if (state.results?.isEmpty() == true && state.outcome == null) Text(stringResource(R.string.room_invite_nobody), Modifier.testTag("invite_nobody"))
            }
        }
        items(state.results.orEmpty(), key = { it.id }) { row ->
            ListRow(row.username, null, row.username, "invite_person:${row.id}", enabled = state.canChange && !session.busy, onClick = { inviting = row }) {
                Pebble(row.username, row.id, size = 48.dp)
            }
        }
    }
    inviting?.let { row ->
        AlertDialog(onDismissRequest = { inviting = null }, modifier = Modifier.lanternDialogEdge().testTag("invite_confirm"),
            title = { Text(stringResource(R.string.room_invite_title, row.username, room?.name.orEmpty())) },
            text = { DialogScrollBody { Text(stringResource(R.string.room_invite_body)) } },
            dismissButton = { LanternTextButton(onClick = { inviting = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { LanternTextButton(onClick = { inviting = null; model.invite(row) }, enabled = state.canChange, modifier = Modifier.testTag("invite_send")) {
                Text(stringResource(R.string.room_invite_send))
            } })
    }
}

private const val FILTER_FROM = 10
