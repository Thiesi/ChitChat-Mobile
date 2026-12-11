package io.github.thiesi.chitchat.feature.rooms

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.PinnedAction
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.feature.account.AccountRow

/** Room settings: the whole editable state in one form. What's typed stays until the room's screens are left. */
@Composable
fun RoomSettingsScreen(model: ManageRoomViewModel, session: SessionState, roomId: Long) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.open(roomId) }
    val room = state.snapshot?.room
    val saving = state.working is RoomChange.Settings
    Column(Modifier.fillMaxWidth().testTag("room_settings"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ManageNotices(state, session, model::load) { it is RoomChange.Settings }
        if (room == null) { if (state.loading) LoadingRows(Lantern.room); return@Column }
        val form = state.form ?: RoomForm.of(room)
        RoomFormFields(form, state.problem, enabled = !saving, onChange = model::edit)
        if (room.guestAccess != "none" && form.settings()?.guestAccess == "none") WarningNotice(stringResource(R.string.room_guests_leave_lead),
            stringResource(R.string.room_guests_leave_body), Modifier.testTag("room_guests_leave"))
        if (state.form != null) LanternTextButton(onClick = model::discardEdits, enabled = !saving,
            modifier = Modifier.heightIn(min = 48.dp).testTag("room_settings_discard")) { Text(stringResource(R.string.room_settings_discard)) }
        PinnedAction {
            PrimaryButton(onClick = model::save, Modifier.fillMaxWidth().testTag("room_settings_save"),
                enabled = state.form != null && state.canChange && !session.busy) {
                Text(stringResource(if (saving) R.string.room_settings_saving else R.string.room_settings_save))
            }
        }
    }
}

/** The fields a room has, in plain words. A problem shows under its own field. */
@Composable
internal fun RoomFormFields(form: RoomForm, problem: String?, enabled: Boolean, onChange: (RoomForm) -> Unit) {
    val quiet = ChitChatTheme.colors.textMuted
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(form.name, { onChange(form.copy(name = it)) }, Modifier.fillMaxWidth().testTag("room_name"), enabled = enabled,
            label = { Text(stringResource(R.string.rooms_name)) }, singleLine = true, isError = problem == "invalid_room_name",
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), shape = MaterialTheme.shapes.medium)
        if (problem == "invalid_room_name") InlineError(stringResource(R.string.rooms_invalid_name))
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(form.info, { onChange(form.copy(info = it)) }, Modifier.fillMaxWidth().testTag("room_info"), enabled = enabled,
            label = { Text(stringResource(R.string.room_about)) }, minLines = 2, isError = problem == "invalid_room_info",
            shape = MaterialTheme.shapes.medium)
        if (problem == "invalid_room_info") InlineError(stringResource(R.string.rooms_invalid_info))
    }
    FormHeading(R.string.room_who_finds)
    Choices(listOf("public", "unlisted", "private"), form.visibility, enabled, "room_visibility", { stringResource(visibilityLabel(it)) },
        { stringResource(visibilityHelp(it)) }) { onChange(form.copy(visibility = it)) }
    FormHeading(R.string.room_guests)
    if (form.guestsAllowed) Choices(listOf("none", "read", "write"), form.guests, enabled, "room_guests", { stringResource(guestLabel(it)) },
        { null }) { onChange(form.copy(guests = it)) }
    else Text(stringResource(R.string.room_guests_unavailable), Modifier.testTag("room_guests_unavailable"), color = quiet)
    FormHeading(R.string.room_age)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(form.minimumAge, { onChange(form.copy(minimumAge = it)) }, Modifier.fillMaxWidth().testTag("room_age"), enabled = enabled,
            label = { Text(stringResource(R.string.room_age_field)) }, singleLine = true, isError = problem == "invalid_minimum_age",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), shape = MaterialTheme.shapes.medium)
        if (problem == "invalid_minimum_age") InlineError(stringResource(R.string.rooms_invalid_age))
        Text(stringResource(R.string.room_age_help), style = MaterialTheme.typography.bodyMedium, color = quiet)
    }
    var choosingQuiet by rememberSaveable { mutableStateOf(false) }
    AccountRow(stringResource(R.string.room_quiet), quietChoice(form.quietSeconds), "room_quiet") { if (enabled) choosingQuiet = true }
    Text(stringResource(R.string.room_quiet_help), style = MaterialTheme.typography.bodyMedium, color = quiet)
    if (problem != null && problem !in ROOM_FIELD_PROBLEMS) InlineError(roomErrorCode(problem))
    if (choosingQuiet) ChoiceSheet(stringResource(R.string.room_quiet), "room_quiet_sheet", { choosingQuiet = false }) {
        Column(Modifier.padding(horizontal = SheetEdge)) {
            // A time that was set elsewhere keeps its place among the usual ones.
            Choices((QUIET_TIMES + form.quietSeconds).distinct().sorted(), form.quietSeconds, enabled, "room_quiet", { quietChoice(it) }, { null }) {
                choosingQuiet = false; onChange(form.copy(quietSeconds = it))
            }
        }
    }
}

@Composable
private fun FormHeading(@StringRes text: Int) = Text(stringResource(text), Modifier.padding(top = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium)

@Composable
private fun <T> Choices(values: List<T>, selected: T, enabled: Boolean, tag: String, label: @Composable (T) -> String, help: @Composable (T) -> String?,
    onSelect: (T) -> Unit) = Column(Modifier.selectableGroup()) {
    values.forEach { value ->
        Row(Modifier.fillMaxWidth().selectable(selected == value, enabled = enabled, role = Role.RadioButton) { onSelect(value) }
            .heightIn(min = 52.dp).padding(vertical = 6.dp).testTag("$tag:$value"), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected == value, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(label(value))
                help(value)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted) }
            }
        }
    }
}

/** How long someone stays "here now" without doing anything, in the unit people would use. */
@Composable
internal fun quietTime(seconds: Int): String = when {
    seconds % 3_600 == 0 -> pluralStringResource(R.plurals.room_quiet_hours, seconds / 3_600, seconds / 3_600)
    seconds % 60 == 0 -> pluralStringResource(R.plurals.room_quiet_minutes, seconds / 60, seconds / 60)
    else -> pluralStringResource(R.plurals.room_quiet_seconds, seconds, seconds)
}

@Composable
private fun quietChoice(seconds: Int) = if (seconds == 0) stringResource(R.string.room_quiet_never) else stringResource(R.string.room_quiet_after, quietTime(seconds))

/** Off, then the usual times between the server's two minutes and one day. */
private val QUIET_TIMES = listOf(0, 300, 900, 1_800, 3_600, 7_200, 28_800, 86_400)
/** The refusal codes [RoomFormFields] shows under the field they are about. */
internal val ROOM_FIELD_PROBLEMS = setOf("invalid_room_name", "invalid_room_info", "invalid_minimum_age")
