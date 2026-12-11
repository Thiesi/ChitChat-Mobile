package io.github.thiesi.chitchat.feature.moderation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.moderation.MODERATION_REASON_MAX
import io.github.thiesi.chitchat.core.moderation.ModerationKind
import io.github.thiesi.chitchat.core.moderation.ModerationSpan
import io.github.thiesi.chitchat.core.moderation.Restriction
import io.github.thiesi.chitchat.core.moderation.guestKinds
import io.github.thiesi.chitchat.core.moderation.roomKinds
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.DialogTextArea
import io.github.thiesi.chitchat.core.ui.DialogTextCounter
import io.github.thiesi.chitchat.core.ui.FormDialog
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.LocalFormDialogCaret
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.SheetNote
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.feature.account.accountError

/** What may be done to one person, and the question each of it asks first (docs/design/moderation.md). */
@Composable
internal fun ModerationSheet(state: ModerationUi, session: SessionState, model: ModerationViewModel) {
    val snapshot = state.snapshot ?: return
    val person = snapshot.profile
    val form = state.form
    if (form != null) { ModerationDialog(state, form, session, model); return }
    val display = session.chatPolicy?.display
    val busy = state.working != null
    ChoiceSheet(person.username, "moderation_sheet", model::close, busy = busy, subtitle = stringResource(R.string.moderation_title),
        closeTag = "moderation_close", leading = { Pebble(person.username, person.id, size = 48.dp, guest = person.guest) }) {
        if (busy || state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = SheetEdge).testTag("moderation_busy"))
        Outcome(state, model)
        if (!state.gone) {
            val powers = snapshot.moderation
            val act: @Composable (ModerationKind) -> Unit = { kind -> KindRow(kind, state.canAct) { model.choose(kind) } }
            powers?.room?.let { room ->
                val kinds = powers.roomKinds()
                if (kinds.isNotEmpty() || room.mute != null) {
                    SectionTitle(stringResource(R.string.moderation_in_room, room.roomName))
                    room.mute?.let { SheetNote(restrictionLine(it, R.string.moderation_muted_until, R.string.moderation_muted_open, display)) }
                    kinds.forEach { act(it) }
                }
            }
            val everywhere = snapshot.everywhereKinds()
            val all = powers?.everywhere
            if (everywhere.isNotEmpty() || all?.mute != null || all?.ban != null) {
                SectionTitle(stringResource(R.string.moderation_everywhere))
                all?.ban?.let { SheetNote(restrictionLine(it, R.string.moderation_banned_until, R.string.moderation_banned_open, display)) }
                all?.mute?.let { SheetNote(restrictionLine(it, R.string.moderation_muted_until, R.string.moderation_muted_open, display)) }
                if (all?.nameRequired == true) SheetNote(stringResource(R.string.moderation_name_pending))
                everywhere.forEach { act(it) }
            }
            val visit = powers?.guestKinds().orEmpty()
            if (visit.isNotEmpty()) {
                SectionTitle(stringResource(R.string.moderation_visit))
                visit.forEach { act(it) }
            }
            if (snapshot.kinds().isEmpty()) SheetNote(stringResource(R.string.moderation_nothing_left))
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, Modifier.padding(start = SheetEdge, end = SheetEdge, top = 12.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.labelLarge, color = ChitChatTheme.colors.steward)

@Composable
private fun restrictionLine(value: Restriction, @StringRes until: Int, @StringRes open: Int, display: DisplayPreferences?): String {
    val line = value.until?.let { stringResource(until, messageTime(it.toString(), display)) } ?: stringResource(open)
    return if (value.reason.isBlank()) line else stringResource(R.string.moderation_with_reason, line, value.reason)
}

@Composable
private fun KindRow(kind: ModerationKind, enabled: Boolean, onClick: () -> Unit) {
    val (icon, label) = when (kind) {
        ModerationKind.MAKE_MODERATOR -> R.drawable.ic_steward to R.string.room_moderator_make
        ModerationKind.REMOVE_MODERATOR -> R.drawable.ic_steward to R.string.room_moderator_remove
        ModerationKind.REMOVE_FROM_ROOM -> R.drawable.ic_sign_out to R.string.room_member_remove
        ModerationKind.MUTE_IN_ROOM -> R.drawable.ic_mute to R.string.moderation_mute_room
        ModerationKind.UNMUTE_IN_ROOM -> R.drawable.ic_mute to R.string.moderation_unmute_room
        ModerationKind.MUTE_EVERYWHERE -> R.drawable.ic_mute to R.string.moderation_mute_everywhere
        ModerationKind.UNMUTE_EVERYWHERE -> R.drawable.ic_mute to R.string.moderation_unmute_everywhere
        ModerationKind.REQUIRE_NAME -> R.drawable.ic_edit to R.string.moderation_new_name
        ModerationKind.REMOVE_PICTURE -> R.drawable.ic_image to R.string.moderation_picture
        ModerationKind.SIGN_OUT -> R.drawable.ic_sign_out to R.string.moderation_sign_out
        ModerationKind.BAN -> R.drawable.ic_block to R.string.moderation_ban
        ModerationKind.UNBAN -> R.drawable.ic_block to R.string.moderation_unban
        ModerationKind.END_VISIT -> R.drawable.ic_sign_out to R.string.moderation_end_visit
        ModerationKind.BLOCK_CONNECTION -> R.drawable.ic_block to R.string.moderation_block
    }
    SheetRow(icon, stringResource(label), onClick, "moderation:${kind.name}", enabled = enabled, destructive = kind in HEAVY)
}
private val HEAVY = setOf(ModerationKind.REMOVE_FROM_ROOM, ModerationKind.BAN, ModerationKind.END_VISIT, ModerationKind.BLOCK_CONNECTION)

/** What the last decision came to, and what's wrong with reading the person again. */
@Composable
private fun Outcome(state: ModerationUi, model: ModerationViewModel) {
    val outcome = state.outcome
    val edge = Modifier.padding(horizontal = SheetEdge, vertical = 4.dp)
    val spoken = edge.testTag("moderation_outcome").semantics { liveRegion = LiveRegionMode.Polite }
    when (outcome?.result) {
        null -> Unit
        ModerationResult.UNSURE -> WarningNotice(stringResource(R.string.room_change_unsure_lead), stringResource(R.string.moderation_unsure_body),
            edge.testTag("moderation_unsure")) {
            TextButton(onClick = model::check, enabled = !state.loading, modifier = Modifier.testTag("moderation_check")) {
                Text(stringResource(R.string.moderation_check))
            }
        }
        ModerationResult.DONE -> Text(doneText(outcome), spoken)
        ModerationResult.NOT_THERE -> Text(stringResource(R.string.moderation_not_there), spoken)
        ModerationResult.UNKNOWABLE -> Text(stringResource(R.string.moderation_unknowable), spoken)
        ModerationResult.REFUSED -> Column(edge) { InlineError(refusalText(outcome)) }
    }
    val unread = state.loadError
    if (unread != null && outcome?.result != ModerationResult.UNSURE) Column(edge) {
        InlineError(if (unread.kind == FailureKind.NETWORK || unread.kind == FailureKind.TIMEOUT) stringResource(R.string.moderation_read_failed)
            else accountError(unread, refreshShown = false))
        LanternTextButton(onClick = model::check, enabled = !state.loading, modifier = Modifier.heightIn(min = 48.dp).testTag("moderation_retry")) {
            Text(stringResource(R.string.retry))
        }
    }
}

@Composable
private fun doneText(outcome: ModerationOutcome): String {
    if (outcome.action.kind == ModerationKind.BLOCK_CONNECTION) return stringResource(R.string.moderation_done_blocked)
    return stringResource(when (outcome.action.kind) {
        ModerationKind.MAKE_MODERATOR -> R.string.room_moderator_made
        ModerationKind.REMOVE_MODERATOR -> R.string.room_moderator_unmade
        ModerationKind.REMOVE_FROM_ROOM -> R.string.moderation_done_removed
        ModerationKind.MUTE_IN_ROOM -> R.string.moderation_done_muted_room
        ModerationKind.UNMUTE_IN_ROOM -> R.string.moderation_done_unmuted_room
        ModerationKind.MUTE_EVERYWHERE -> R.string.moderation_done_muted
        ModerationKind.UNMUTE_EVERYWHERE -> R.string.moderation_done_unmuted
        ModerationKind.REQUIRE_NAME -> R.string.moderation_done_new_name
        ModerationKind.REMOVE_PICTURE -> R.string.moderation_done_picture
        ModerationKind.SIGN_OUT -> R.string.moderation_done_signed_out
        ModerationKind.BAN -> R.string.moderation_done_banned
        ModerationKind.UNBAN -> R.string.moderation_done_unbanned
        ModerationKind.END_VISIT, ModerationKind.BLOCK_CONNECTION -> R.string.moderation_done_visit
    }, outcome.name)
}

@Composable
private fun refusalText(outcome: ModerationOutcome): String {
    val failure = outcome.failure ?: return stringResource(R.string.request_rejected)
    return when (failure.code) {
        "mute_not_found" -> stringResource(R.string.moderation_mute_over)
        "user_not_found" -> stringResource(R.string.room_person_gone)
        "guest_not_found" -> stringResource(R.string.moderation_visit_over)
        "guest_connection_unknown" -> stringResource(R.string.moderation_connection_unknown)
        "username_change_already_required" -> stringResource(R.string.moderation_name_already, outcome.name)
        "owner_membership_immutable", "owner_role_immutable" -> stringResource(R.string.room_owner_fixed, outcome.name)
        "membership_not_found" -> stringResource(R.string.rooms_transfer_not_member, outcome.name)
        "guest_cannot_moderate" -> stringResource(R.string.room_guest_moderator, outcome.name)
        "avatar_not_found" -> stringResource(R.string.moderation_picture_gone, outcome.name)
        "room_not_found" -> stringResource(R.string.rooms_unavailable)
        else -> if (failure.status == 403) stringResource(R.string.moderation_rights_changed) else accountError(failure, refreshShown = false)
    }
}

private class Question(val title: String, val body: String, @param:StringRes val confirm: Int)

@Composable
private fun question(kind: ModerationKind, name: String, room: String): Question = when (kind) {
    ModerationKind.REMOVE_FROM_ROOM -> Question(stringResource(R.string.room_member_remove_title, name, room),
        stringResource(R.string.moderation_remove_body), R.string.room_member_remove_confirm)
    ModerationKind.MUTE_IN_ROOM -> Question(stringResource(R.string.moderation_mute_room_title, name, room),
        stringResource(R.string.moderation_mute_room_body), R.string.moderation_mute_confirm)
    ModerationKind.MUTE_EVERYWHERE -> Question(stringResource(R.string.moderation_mute_everywhere_title, name),
        stringResource(R.string.moderation_mute_everywhere_body), R.string.moderation_mute_confirm)
    ModerationKind.REQUIRE_NAME -> Question(stringResource(R.string.moderation_new_name_title),
        stringResource(R.string.moderation_new_name_body, name), R.string.moderation_new_name_confirm)
    ModerationKind.REMOVE_PICTURE -> Question(stringResource(R.string.moderation_picture_title, name),
        stringResource(R.string.moderation_picture_body), R.string.room_member_remove_confirm)
    ModerationKind.SIGN_OUT -> Question(stringResource(R.string.moderation_sign_out_title, name),
        stringResource(R.string.moderation_sign_out_body), R.string.moderation_sign_out_confirm)
    ModerationKind.BAN -> Question(stringResource(R.string.moderation_ban_title, name),
        stringResource(R.string.moderation_ban_body), R.string.moderation_ban_confirm)
    ModerationKind.END_VISIT -> Question(stringResource(R.string.moderation_end_visit_title, name),
        stringResource(R.string.moderation_end_visit_body), R.string.moderation_end_visit_confirm)
    ModerationKind.BLOCK_CONNECTION -> Question(stringResource(R.string.moderation_block_title),
        stringResource(R.string.moderation_block_body, name), R.string.moderation_block_confirm)
    // These happen right away (ModerationKind.direct).
    ModerationKind.MAKE_MODERATOR, ModerationKind.REMOVE_MODERATOR, ModerationKind.UNMUTE_IN_ROOM, ModerationKind.UNMUTE_EVERYWHERE,
    ModerationKind.UNBAN -> error("$kind asks nothing")
}

/** One decision: what it does, how long, why, and whether the room is told. Says who will learn what before anything is sent. */
@Composable
private fun ModerationDialog(state: ModerationUi, form: ModerationForm, session: SessionState, model: ModerationViewModel) {
    val snapshot = state.snapshot ?: return
    val name = snapshot.profile.username
    val room = snapshot.moderation?.room
    val asks = question(form.kind, name, room?.roomName.orEmpty())
    val sending = state.working != null
    FormDialog(onDismissRequest = model::cancelForm, dismissOnOutsideTap = false,
        modifier = Modifier.lanternDialogEdge().semantics { paneTitle = asks.title }.testTag("moderation_dialog"),
        title = { Text(asks.title, modifier = Modifier.semantics { heading() }) },
        body = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(asks.body)
                if (form.kind.spans.isNotEmpty()) SpanChoice(form, !sending, model)
                if (form.kind.reason) ReasonField(form, name, !sending, model)
                // Only a room this account looks after can be told.
                if (form.kind.announces && room != null) TellRoom(form, name, !sending, model)
                RateWaitDialogLine(session, state.limit, R.string.moderation_rate, R.string.moderation_rate_unknown, "moderation_rate",
                    parity = state.refusals % 2 == 1)
            }
        },
        dismissButton = { TextButton(onClick = model::cancelForm, enabled = !sending, modifier = Modifier.testTag("moderation_cancel")) {
            Text(stringResource(R.string.cancel))
        } },
        confirmButton = {
            val enabled = !sending && form.complete
            TextButton(onClick = model::confirm, enabled = enabled, modifier = Modifier.testTag("moderation_confirm")) {
                Text(stringResource(asks.confirm), color = if (enabled) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted)
            }
        })
}

@StringRes
private fun spanLabel(span: ModerationSpan) = when (span) {
    ModerationSpan.HOUR -> R.string.moderation_hour
    ModerationSpan.DAY -> R.string.moderation_day
    ModerationSpan.WEEK -> R.string.moderation_week
    ModerationSpan.MONTH -> R.string.moderation_month
    ModerationSpan.OPEN -> R.string.moderation_until_lifted
}

/** The server's own words for the line it posts (MuteService::spanText). */
@StringRes
private fun spanTold(span: ModerationSpan) = when (span) {
    ModerationSpan.HOUR -> R.string.moderation_tell_hour
    ModerationSpan.DAY -> R.string.moderation_tell_day
    ModerationSpan.WEEK -> R.string.moderation_tell_week
    ModerationSpan.MONTH -> R.string.moderation_tell_month
    ModerationSpan.OPEN -> R.string.moderation_tell_open
}

@Composable
private fun SpanChoice(form: ModerationForm, enabled: Boolean, model: ModerationViewModel) = Column(Modifier.selectableGroup()) {
    Text(stringResource(R.string.moderation_how_long), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
    for (span in form.kind.spans) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(form.span == span, enabled = enabled, role = Role.RadioButton) { model.edit { it.copy(span = span) } }
        .testTag("moderation_span:${span.name}"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(form.span == span, onClick = null, enabled = enabled)
        Text(stringResource(spanLabel(span)))
    }
}

@Composable
private fun ReasonField(form: ModerationForm, name: String, enabled: Boolean, model: ModerationViewModel) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val caret = LocalFormDialogCaret.current
        DisposableEffect(caret) { onDispose { caret?.publishLabel(null) } }
        Text(stringResource(if (form.kind.reasonRequired) R.string.moderation_reason else R.string.moderation_reason_optional),
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.onGloballyPositioned { caret?.publishLabel(it) })
        // The field's own value: one read back through the model lags a frame and would move the caret. Memory only.
        var field by remember(form.kind) { mutableStateOf(TextFieldValue(form.reason, TextRange(form.reason.length))) }
        DialogTextArea(field, { changed -> field = changed; model.edit { it.copy(reason = changed.text) } }, enabled = enabled, tag = "moderation_reason")
        val count = ReportDetails.length(form.reason)
        DialogTextCounter(stringResource(R.string.moderation_reason_counter, count, MODERATION_REASON_MAX),
            stringResource(R.string.moderation_reason_too_long, count, MODERATION_REASON_MAX), form.tooLong, "moderation_counter")
        val seen = form.kind != ModerationKind.BAN && form.kind != ModerationKind.BLOCK_CONNECTION
        Text(stringResource(if (seen) R.string.moderation_reason_seen else R.string.moderation_reason_private, name),
            Modifier.testTag("moderation_reason_seen"), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
    }

@Composable
private fun TellRoom(form: ModerationForm, name: String, enabled: Boolean, model: ModerationViewModel) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(form.announce, enabled = enabled, role = Role.Switch) { told -> model.edit { it.copy(announce = told) } }
        .testTag("moderation_tell"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.room_member_announce))
            Text(tellLine(form, name), Modifier.testTag("moderation_tell_line"), style = MaterialTheme.typography.bodyMedium,
                color = ChitChatTheme.colors.textMuted)
        }
        Switch(form.announce, onCheckedChange = null, enabled = enabled)
    }

@Composable
private fun tellLine(form: ModerationForm, name: String): String {
    if (form.kind == ModerationKind.REMOVE_FROM_ROOM) return stringResource(R.string.room_member_announcement, name)
    val span = form.span ?: return stringResource(R.string.moderation_tell_choose)
    val told = if (form.kind == ModerationKind.BAN) R.string.moderation_tell_banned else R.string.moderation_tell_muted
    return stringResource(R.string.moderation_tell_line, stringResource(told, name, stringResource(spanTold(span))))
}
