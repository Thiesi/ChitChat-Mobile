package io.github.thiesi.chitchat.feature.rooms

import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton

import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.CountBadge
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.unreadText
import io.github.thiesi.chitchat.core.ui.listTime
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.RoomLantern
import io.github.thiesi.chitchat.core.ui.MentionMark
import io.github.thiesi.chitchat.core.ui.PullRefreshList
import io.github.thiesi.chitchat.core.ui.ListSection
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.canCreateRooms
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.ui.InlineError
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoomsScreen(model: RoomsViewModel, onRefreshSession: () -> Unit, onOpenRoom: (Long) -> Unit,
    onManageRoom: ((Long) -> Unit)? = null, isCurrentEntry: () -> Boolean = { true }) {
    val state by model.state.collectAsStateWithLifecycle()
    val session by model.session.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    // The root's actual-entry identity tells an app stop (this entry is still current) from a navigation departure,
    // whose ON_STOP can arrive after its exit transition, when a newer screen sharing this model has already started.
    val owner = remember { Any() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.foreground(owner) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) { if (isCurrentEntry()) model.background() else model.departed(owner) }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session.retryAtMillis, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { now = System.currentTimeMillis(); if (now < session.retryAtMillis) delay(1000) }
            while (now < session.retryAtMillis)
        }
    }
    val ready = session.signedIn && !session.busy &&
        !session.refreshRequired && !session.storageWarning && now >= session.retryAtMillis
    val canMutate = ready && !state.busy && !state.stale && !state.mutationUncertain
    val directory = androidx.compose.foundation.lazy.rememberLazyListState()
    io.github.thiesi.chitchat.core.ui.OnTabReselect { directory.animateScrollToItem(0) }
    val joined = state.rooms.filter { it.isMember }
    val invitations = state.rooms.filter { !it.isMember && it.invited }
    val open = state.rooms.filter { !it.isMember && !it.invited }
    val canCreate = canCreateRooms(session.user)
    // Pulling is a plain refresh. While a change is unconfirmed only its own button checks the list.
    val rowsEnabled = ready && !state.busy
    PullRefreshList(state.busy, { model.state.value.busy }, enabled = rowsEnabled && !state.mutationUncertain, onRefresh = model::refresh) {
        LazyColumn(Modifier.fillMaxSize().testTag("rooms_directory"), directory) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Session, syncing and stale notices live in the status slot under the top bar (S1b).
                    io.github.thiesi.chitchat.feature.status.ReportScreenStatus(syncing = state.syncing, stale = state.stale && state.loaded)
                    if (state.busy) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(Modifier.weight(1f))
                        TextButton(onClick = model::cancelRequest) { Text(stringResource(R.string.cancel)) }
                    }
                    if (state.mutationUncertain) WarningNotice(stringResource(R.string.rooms_unconfirmed_lead),
                        stringResource(R.string.rooms_unconfirmed_body), Modifier.testTag("rooms_unconfirmed")) {
                        TextButton(onClick = model::refresh, enabled = rowsEnabled) { Text(stringResource(R.string.rooms_reconcile)) }
                    }
                    if (!state.detailOpen && state.draft == null) Column(Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) { RoomFeedback(state, uncertainShown = true) }
                }
            }
            if (joined.isNotEmpty() || canCreate) item(key = "joined") {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ListSection(stringResource(R.string.rooms_joined), Modifier.align(Alignment.CenterVertically))
                    if (canCreate) TextButton(onClick = model::showCreate, enabled = canMutate, modifier = Modifier.padding(end = 4.dp)
                        .testTag("rooms_new")) { Text(stringResource(R.string.rooms_new)) }
                }
            }
            if (state.busy && !state.loaded && state.rooms.isEmpty()) item(key = "loading") {
                io.github.thiesi.chitchat.core.ui.LoadingRows(io.github.thiesi.chitchat.core.theme.Lantern.room, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            items(joined, key = { it.id }) { room ->
                // Opening is a departure with its own guards, so a list refresh never blocks it.
                RoomRow(room, session.chatPolicy?.display, current = !state.stale, enabled = session.signedIn,
                    onDetails = { if (rowsEnabled) model.select(room.id) }) { onOpenRoom(room.id) }
            }
            if (joined.isNotEmpty()) item(key = "hint") {
                Text(stringResource(R.string.rooms_details_hint), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = ChitChatTheme.colors.textMuted)
            }
            if (invitations.isNotEmpty()) item(key = "invitations") { ListSection(stringResource(R.string.rooms_invited)) }
            items(invitations, key = { it.id }) { room -> RoomRow(room, null, current = false, enabled = rowsEnabled) { model.select(room.id) } }
            if (open.isNotEmpty()) item(key = "open") { ListSection(stringResource(R.string.rooms_discoverable)) }
            items(open, key = { it.id }) { room -> RoomRow(room, null, current = false, enabled = rowsEnabled) { model.select(room.id) } }
            item(key = "footer") {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.loaded && state.rooms.isEmpty()) Text(stringResource(R.string.rooms_empty))
                    Text(stringResource(R.string.rooms_lookup_hint), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = ChitChatTheme.colors.textMuted)
                    OutlinedTextField(value = state.lookup, onValueChange = model::updateLookup,
                        label = { Text(stringResource(R.string.rooms_lookup_id)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag("rooms_lookup"), shape = MaterialTheme.shapes.medium)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = model::lookup, enabled = rowsEnabled && state.lookup.isNotBlank()) {
                            Text(stringResource(R.string.rooms_lookup))
                        }
                        // The same refresh as pulling, for a keyboard, a switch or TalkBack.
                        if (!state.mutationUncertain) TextButton(onClick = model::refresh, enabled = rowsEnabled,
                            modifier = Modifier.testTag("rooms_refresh")) { Text(stringResource(R.string.rooms_refresh)) }
                    }
                }
            }
        }
    }
    if (state.draft != null) CreateRoomDialog(state, model, canMutate && canCreateRooms(session.user), canCreateRooms(session.user)) {
        RoomSessionFeedback(session, now, onRefreshSession)
    }
    else if (state.leaveConfirmation) RoomLeaveDialog(canLeave = canMutate, onLeave = model::leave, onCancel = { model.confirmLeave(false) })
    else if (state.detailOpen) {
        val transfer by model.transfer.collectAsStateWithLifecycle()
        val active = transfer?.takeIf { it.roomId == state.selected?.id }
        // The picker replaces the dialog rather than stacking over it; confirm and step-up sit over the picker only.
        if (active?.pickerOpen == true) {
            RoomTransferPicker(active, enabled = canMutate, onFilter = model::filterTransfer, onChoose = model::chooseTransferTarget,
                onClose = model::closeTransferPicker, onCheckRoom = model::checkTransferRoom) { roomError(it, refreshShown = false) }
            if (active.confirming) RoomTransferConfirm(active, model::confirmTransfer, model::cancelTransferConfirm)
            RoomTransferStepUp(active, model::verifyTransfer, model::cancelTransferVerification,
                io.github.thiesi.chitchat.feature.auth.installationOf(session)) { roomError(it, refreshShown = false) }
        } else RoomDetailDialog(state, model, canMutate,
            session.user?.roles?.any { it in setOf("super_admin", "admin", "chat_admin", "global_moderator") } == true,
            onOpenRoom, onManageRoom?.takeIf { state.selected?.let { room ->
                io.github.thiesi.chitchat.core.rooms.canManageRoom(session.user, room) } == true }) {
            RoomSessionFeedback(session, now, onRefreshSession)
        }
    }
}

/**
 * One room. [current] is false while the list may be out of date: "here now" is a snapshot and is never shown as current
 * then, while the unread count and the mention mark are a backlog and stay.
 */
@Composable
private fun RoomRow(room: RoomInfo, preferences: DisplayPreferences?, current: Boolean, enabled: Boolean,
    onDetails: (() -> Unit)? = null, onClick: () -> Unit) {
    val here = room.activeCount?.takeIf { current && it > 0 }
    val unread = room.unreadCount.takeIf { room.isMember && it > 0 }
    val mentioned = room.isMember && (room.unreadMentionCount ?: 0) > 0
    val hereText = here?.let { pluralStringResource(R.plurals.rooms_here_now, it, it) }
    val info = room.infoLine.trim().replace('\n', ' ')
    val line = buildAnnotatedString {
        if (hereText != null) {
            withStyle(SpanStyle(color = ChitChatTheme.colors.text, fontWeight = FontWeight.SemiBold)) { append(hereText) }
            if (info.isNotEmpty()) append(" · ")
        }
        append(info)
    }
    val spoken = listOfNotNull(room.name,
        stringResource(R.string.rooms_private).takeIf { room.visibility == "private" },
        here?.let { pluralStringResource(R.plurals.rooms_here_now_spoken, it, it) },
        info.ifEmpty { null },
        listTime(room.lastActivityAt, preferences, spoken = true)?.let { stringResource(R.string.rooms_last_message_spoken, it) },
        unread?.let { stringResource(R.string.rooms_unread, unreadText(it)) },
        stringResource(R.string.rooms_mentioned).takeIf { mentioned }).joinToString(", ")
    ListRow(room.name, line, spoken, "room_row:${room.id}", time = listTime(room.lastActivityAt, preferences), enabled = enabled,
        onLongClickLabel = onDetails?.let { stringResource(R.string.rooms_details) }, onLongClick = onDetails, onClick = onClick,
        badges = if (unread == null && !mentioned) null else ({
            if (mentioned) MentionMark("room_mention:${room.id}")
            if (unread != null) CountBadge { Text(unreadText(unread)) }
        })) {
        RoomLantern(room.name, room.id, lively = here != null, locked = room.visibility == "private")
    }
}

@Composable
private fun RoomSessionFeedback(session: SessionState, now: Long, onRefresh: () -> Unit) {
    // Inside a dialog the slot behind it can't be reached: one session-only notice keeps Refresh session here.
    io.github.thiesi.chitchat.feature.status.StatusSlot(session, null, {}, onRefresh, onRefresh,
        syncing = session.busy, connection = false, nowMillis = { maxOf(now, System.currentTimeMillis()) })
}

@Composable
private fun RoomDetailDialog(state: RoomsUiState, model: RoomsViewModel, canMutate: Boolean,
    canReadPrivate: Boolean, onOpenRoom: (Long) -> Unit, onManageRoom: ((Long) -> Unit)?, sessionFeedback: @Composable () -> Unit) {
    val room = state.selected
    ChoiceSheet(room?.name ?: stringResource(R.string.rooms_details), "room_details_sheet", model::closeDetail, busy = state.busy,
        leading = if (room != null) ({ RoomLantern(room.name, room.id, locked = room.visibility == "private") }) else null) {
        Column(Modifier.fillMaxWidth().padding(start = SheetEdge, end = SheetEdge, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            sessionFeedback()
            RoomFeedback(state)
            if (state.busy) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                TextButton(onClick = model::cancelRequest) { Text(stringResource(R.string.cancel)) }
            }
            if (room != null) {
                if (room.infoLine.isNotBlank()) Text(room.infoLine)
                if (room.visibility == "private" && !room.isMember) Text(stringResource(R.string.rooms_private_invitation))
                PrimaryButton(onClick = { model.closeDetail(); onOpenRoom(room.id) }, Modifier.fillMaxWidth(), enabled = !state.busy &&
                    (room.visibility != "private" || room.isMember || canReadPrivate)) {
                    Text(stringResource(R.string.rooms_open_conversation))
                }
                val owner = room.memberRole == "owner"
                if (!owner && !room.isMember) LanternOutlinedButton(onClick = model::join, Modifier.fillMaxWidth(), enabled = canMutate) {
                    Text(stringResource(R.string.rooms_join))
                }
                RoomMetadata(room)
                Text(stringResource(R.string.rooms_presence_disclosure), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
                val transfer by model.transfer.collectAsStateWithLifecycle()
                if (owner || transfer != null) RoomTransferSection(transfer?.takeIf { it.roomId == room.id }, owner,
                    enabled = canMutate, onOpen = model::openTransferPicker, onRetry = model::retryTransferCheck,
                    onCheckRoom = model::checkTransferRoom)
            }
            if (state.stale) Text(stringResource(R.string.rooms_stale))
            if (state.stale || state.mutationUncertain) TextButton(onClick = model::refresh, enabled = !state.busy) {
                Text(stringResource(R.string.rooms_reconcile))
            }
        }
        if (room != null && onManageRoom != null) SheetRow(R.drawable.ic_people, stringResource(R.string.room_manage),
            { model.closeDetail(); onManageRoom(room.id) }, "room_manage", enabled = !state.busy)
        if (room != null && room.isMember && room.memberRole != "owner") SheetRow(R.drawable.ic_sign_out, stringResource(R.string.rooms_leave),
            { model.confirmLeave(true) }, "room_leave", enabled = canMutate, destructive = true)
    }
}

/** What the room is like: who can find it and write in it, and your own role. The number and key are for whoever needs them. */
@Composable
private fun RoomMetadata(room: RoomInfo) {
    val quiet = ChitChatTheme.colors.textMuted
    room.memberRole?.let { role ->
        val label = when (role) { "owner" -> R.string.rooms_role_owner; "moderator" -> R.string.rooms_role_moderator
            "member" -> R.string.rooms_role_member; else -> null }
        Text(stringResource(R.string.rooms_role_value, label?.let { stringResource(it) } ?: role))
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(visibilityLabel(room.visibility)))
        Text(stringResource(visibilityHelp(room.visibility)),
            style = MaterialTheme.typography.bodyMedium, color = quiet)
    }
    Text(stringResource(R.string.rooms_guest_value, stringResource(guestLabel(room.guestAccess))))
    Text(stringResource(R.string.rooms_age_value, room.minimumAge))
    Text(if (room.inactivityTimeoutSeconds == 0) stringResource(R.string.rooms_no_inactivity)
        else stringResource(R.string.rooms_inactivity_value, quietTime(room.inactivityTimeoutSeconds)))
    Text(stringResource(R.string.rooms_identifier, room.id, room.key), style = MaterialTheme.typography.bodyMedium, color = quiet)
}

@Composable
private fun CreateRoomDialog(state: RoomsUiState, model: RoomsViewModel, canMutate: Boolean, hasCreateRole: Boolean,
    sessionFeedback: @Composable () -> Unit) {
    val draft = state.draft ?: return
    AlertDialog(onDismissRequest = model::closeCreate,
        title = { Text(stringResource(R.string.rooms_create)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            sessionFeedback()
            if (!hasCreateRole) InlineError(stringResource(R.string.rooms_forbidden))
            RoomFeedback(state)
            Text(stringResource(R.string.rooms_create_ownership))
            RoomField(draft.key, { model.updateDraft(draft.copy(key = it)) }, R.string.rooms_key, !state.busy)
            Text(stringResource(R.string.rooms_key_help), style = MaterialTheme.typography.bodySmall)
            RoomField(draft.name, { model.updateDraft(draft.copy(name = it)) }, R.string.rooms_name, !state.busy)
            RoomField(draft.info, { model.updateDraft(draft.copy(info = it)) }, R.string.rooms_info, !state.busy, multiline = true)
            RoomChoices(R.string.rooms_visibility, listOf("public", "unlisted", "private"), draft.visibility,
                !state.busy, ::visibilityLabel) { model.updateDraft(draft.copy(visibility = it)) }
            Text(stringResource(R.string.rooms_visibility_help))
            RoomField(draft.minimumAge, { model.updateDraft(draft.copy(minimumAge = it)) }, R.string.rooms_minimum_age,
                !state.busy, numeric = true)
            RoomField(draft.inactivitySeconds, { model.updateDraft(draft.copy(inactivitySeconds = it)) }, R.string.rooms_inactivity,
                !state.busy, numeric = true)
            Text(stringResource(R.string.rooms_inactivity_help))
            RoomChoices(R.string.rooms_guest_access, listOf("none", "read", "write"), draft.guestAccess,
                !state.busy, ::guestLabel) { model.updateDraft(draft.copy(guestAccess = it)) }
            Text(stringResource(R.string.rooms_guest_help))
            if (state.busy) {
                CircularProgressIndicator()
                TextButton(onClick = model::cancelRequest) { Text(stringResource(R.string.cancel)) }
            }
            if (state.stale || state.mutationUncertain) TextButton(onClick = model::refresh, enabled = !state.busy) {
                Text(stringResource(R.string.rooms_reconcile))
            }
        } },
        confirmButton = { TextButton(onClick = model::create, enabled = canMutate) { Text(stringResource(R.string.rooms_create_submit)) } },
        dismissButton = { TextButton(onClick = model::closeCreate, enabled = !state.busy) { Text(stringResource(R.string.cancel)) } }, modifier = Modifier.lanternDialogEdge())
}

@Composable
private fun RoomField(value: String, onChange: (String) -> Unit, label: Int, enabled: Boolean,
    numeric: Boolean = false, multiline: Boolean = false) {
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth(), singleLine = !multiline, minLines = if (multiline) 2 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text), shape = MaterialTheme.shapes.medium)
}

@Composable
private fun RoomChoices(title: Int, choices: List<String>, selected: String, enabled: Boolean,
    label: (String) -> Int, onSelect: (String) -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    choices.forEach { value ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected == value, enabled = enabled,
            role = Role.RadioButton, onClick = { onSelect(value) }), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected == value, onClick = null, enabled = enabled)
            Text(stringResource(label(value)), Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun RoomFeedback(state: RoomsUiState, uncertainShown: Boolean = false) {
    state.validation?.let { InlineError(roomErrorCode(it)) }
    state.error?.let { InlineError(roomError(it)) }
    state.syncError?.let { InlineError(roomError(it)) }
    // Said once: by the list's own notice where there is one, otherwise here.
    if (!uncertainShown && (state.mutationUncertain || state.notice == "unconfirmed")) Text(stringResource(R.string.rooms_unconfirmed))
    when (state.notice) {
        "created" -> R.string.rooms_created
        "joined" -> R.string.rooms_join_success
        "left" -> R.string.rooms_leave_success
        "cancelled" -> R.string.rooms_cancelled
        else -> null
    }?.let { Text(stringResource(it)) }
}

internal fun visibilityHelp(value: String) = when (value) { "private" -> R.string.rooms_private_help
    "unlisted" -> R.string.rooms_unlisted_help; else -> R.string.rooms_public_help }
internal fun visibilityLabel(value: String) = when (value) { "private" -> R.string.rooms_private
    "unlisted" -> R.string.rooms_unlisted; else -> R.string.rooms_public }
internal fun guestLabel(value: String) = when (value) { "read" -> R.string.rooms_guest_read
    "write" -> R.string.rooms_guest_write; else -> R.string.rooms_guest_none }

@Composable
internal fun roomError(failure: ApiFailure, refreshShown: Boolean = true): String = when {
    failure.kind == FailureKind.TLS -> stringResource(R.string.tls_error)
    failure.kind == FailureKind.REDIRECT -> stringResource(R.string.redirect_error)
    failure.kind == FailureKind.INCOMPATIBLE || failure.kind == FailureKind.TOO_LARGE -> stringResource(R.string.incompatible_server)
    failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT) -> stringResource(R.string.rooms_network)
    failure.kind == FailureKind.EXPIRED || failure.status == 401 -> stringResource(R.string.session_not_available)
    failure.status == 429 -> stringResource(R.string.rate_limited)
    failure.status == 503 -> stringResource(R.string.server_unavailable)
    // #426: the short line in dialogs, where Refresh session isn't on screen; storage fails at openAccess, before a request.
    failure.needsSessionRefresh() -> stringResource(if (refreshShown) R.string.session_refresh_needed else R.string.session_refresh_needed_short)
    failure.kind == FailureKind.STORAGE -> stringResource(R.string.session_storage_failed)
    failure.code == LocalRefusal.SESSION_NOT_READY -> stringResource(R.string.session_not_ready)
    failure.code == "step_up_invalid_credentials" -> stringResource(R.string.step_up_wrong_password)
    failure.code == "invalid_recovery_code" -> stringResource(R.string.invalid_recovery_code)
    failure.code == "invalid_totp" -> stringResource(R.string.invalid_totp) // #436
    else -> roomErrorCode(failure.code)
}

@Composable
internal fun roomErrorCode(code: String?) = stringResource(when (code) {
    "invalid_room_id", "validation_error" -> R.string.rooms_invalid_id
    "room_not_found", "room_forbidden" -> R.string.rooms_unavailable
    "invitation_required" -> R.string.rooms_invitation_required
    "birth_date_required" -> R.string.rooms_birth_date_required
    "minimum_age_not_met" -> R.string.rooms_minimum_age_not_met
    "owner_cannot_leave", "owner_role_immutable" -> R.string.rooms_owner_explanation
    "not_a_member" -> R.string.rooms_not_a_member
    "forbidden", "guest_not_allowed" -> R.string.rooms_forbidden
    "room_key_taken" -> R.string.rooms_key_taken
    "invalid_room_key" -> R.string.rooms_invalid_key
    "invalid_room_name" -> R.string.rooms_invalid_name
    "invalid_room_info" -> R.string.rooms_invalid_info
    "invalid_visibility" -> R.string.rooms_invalid_visibility
    "invalid_minimum_age" -> R.string.rooms_invalid_age
    "invalid_inactivity_timeout" -> R.string.rooms_invalid_inactivity
    "invalid_guest_access", "guest_access_scope" -> R.string.rooms_guest_help
    "invalid_room_numbers" -> R.string.rooms_invalid_numbers
    else -> R.string.request_rejected
})
