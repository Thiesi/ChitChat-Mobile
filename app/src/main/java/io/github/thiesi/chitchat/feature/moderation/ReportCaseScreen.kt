package io.github.thiesi.chitchat.feature.moderation

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.media.FileNames
import io.github.thiesi.chitchat.core.media.ProfilePictures
import io.github.thiesi.chitchat.core.media.attachmentSizeText
import io.github.thiesi.chitchat.core.moderation.CASE_NOTE_MAX
import io.github.thiesi.chitchat.core.moderation.CaseOutcome
import io.github.thiesi.chitchat.core.moderation.CasePerson
import io.github.thiesi.chitchat.core.moderation.CaseReport
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.ReportCaseDetail
import io.github.thiesi.chitchat.core.moderation.ReportedMessage
import io.github.thiesi.chitchat.core.moderation.ReportedMessageState
import io.github.thiesi.chitchat.core.moderation.looksAfterEveryRoom
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.DialogTextArea
import io.github.thiesi.chitchat.core.ui.DialogTextCounter
import io.github.thiesi.chitchat.core.ui.FormDialog
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.LocalFormDialogCaret
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.core.ui.sizeText
import io.github.thiesi.chitchat.feature.account.AccountRow
import io.github.thiesi.chitchat.feature.account.accountError
import io.github.thiesi.chitchat.feature.reports.reportCategoryLabel
import java.time.Instant

/**
 * One report: what was reported as it was kept, what people said about it, and what can be done. Everything people wrote is
 * shown as plain text. [onModerate] opens what may be done to the person and answers whether it did; [onHistory] shows
 * everything that was reported about them.
 */
@Composable
internal fun ReportCaseScreen(model: ReportCaseViewModel, session: SessionState, id: Long, onModerate: (ProfileSnapshot) -> Boolean, onHistory: (CasePerson) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.open(id) }
    val found = state.person
    LaunchedEffect(found) { if (found != null) { onModerate(found); model.looked(found) } }
    val detail = state.detail?.takeIf { it.case.id == id }
    Column(Modifier.fillMaxWidth().testTag("report_case"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.gone) Text(stringResource(R.string.case_gone), Modifier.testTag("case_gone").semantics { liveRegion = LiveRegionMode.Polite })
        if (detail != null) CaseHeader(detail, session)
        Notices(state, detail, model)
        if (detail == null) { if (state.loading) LoadingRows(Lantern.person); return@Column }
        val display = session.chatPolicy?.display
        if (detail.case.about == CaseSubject.PERSON) PersonThen(state, detail, model) else Messages(state, detail, display)
        CaseActions(state, detail, session, model)
        Section(R.string.case_reports) { for (report in detail.reports) ReportLine(report, display) }
        state.history?.let { counts ->
            fun count(status: CaseStatus) = counts[status] ?: 0
            AccountRow(stringResource(R.string.case_history, detail.case.person.username), stringResource(R.string.case_history_counts, count(CaseStatus.OPEN),
                count(CaseStatus.IN_REVIEW), count(CaseStatus.RESOLVED), count(CaseStatus.DISMISSED)), "case_history") { onHistory(detail.case.person) }
        }
    }
    if (state.removing && detail != null) AlertDialog(onDismissRequest = model::keepMessage, modifier = Modifier.lanternDialogEdge().testTag("case_remove_dialog"),
        title = { Text(stringResource(R.string.remove_message_title)) },
        text = { DialogScrollBody { Text(stringResource(R.string.remove_message_body, detail.case.person.username)) } },
        dismissButton = { LanternTextButton(onClick = model::keepMessage) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { LanternTextButton(onClick = model::removeMessage, enabled = state.canStep, modifier = Modifier.testTag("case_remove_confirm")) {
            Text(stringResource(R.string.remove_message_confirm), color = MaterialTheme.colorScheme.error) } })
    val form = state.form
    if (form != null && detail != null) CloseDialog(state, form, detail, session, model)
}

@Composable
private fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    content()
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)

@Composable
private fun time(at: Instant, display: DisplayPreferences?) = messageTime(at.toString(), display)

@Composable
private fun CaseHeader(detail: ReportCaseDetail, session: SessionState) {
    val case = detail.case
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Pebble(case.person.username, case.person.id, size = 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(caseTitle(case), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            // The number is what moderators quote to each other.
            Muted("${caseScope(case)} · ${stringResource(R.string.case_number, case.id)}")
            val outcome = case.outcome
            Text(if (case.status.closed && outcome != null) stringResource(R.string.case_closed, stringResource(statusLabel(case.status)), stringResource(outcomeLabel(outcome)))
                else caseStatus(case, session.user?.id), Modifier.testTag("case_status"), color = ChitChatTheme.colors.steward)
        }
    }
    if (case.status.closed) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val by = detail.closedBy
        case.closedAt?.let { at -> val on = time(at, session.chatPolicy?.display)
            Muted(if (by == null) stringResource(R.string.case_closed_on, on) else stringResource(R.string.case_closed_by, by.username, on)) }
        detail.note?.let { Text(stringResource(R.string.case_note, it), Modifier.testTag("case_note")) }
    }
}

@Composable
private fun Notices(state: ReportCaseUi, detail: ReportCaseDetail?, model: ReportCaseViewModel) {
    if (state.working != null || state.looking || state.loading && detail != null) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("case_busy"))
    val outcome = state.outcome
    val spoken = Modifier.testTag("case_outcome").semantics { liveRegion = LiveRegionMode.Polite }
    when (outcome?.result) {
        null -> Unit
        StepResult.UNSURE -> WarningNotice(stringResource(R.string.room_change_unsure_lead), stringResource(R.string.moderation_unsure_body), Modifier.testTag("case_unsure")) {
            LanternTextButton(onClick = model::load, enabled = !state.loading, modifier = Modifier.testTag("case_check")) { Text(stringResource(R.string.moderation_check)) }
        }
        StepResult.DONE -> Text(stringResource(when (outcome.step) {
            CaseStep.Claim -> R.string.case_done_claimed
            CaseStep.Release -> R.string.case_done_released
            is CaseStep.Close -> R.string.case_done_closed
            CaseStep.RemoveMessage -> R.string.remove_message_done
        }), spoken)
        StepResult.NOT_THERE -> Text(stringResource(R.string.moderation_not_there), spoken)
        // While the form is open, it shows this itself.
        StepResult.REFUSED -> if (state.form == null) Column { InlineError(stepRefusal(outcome, detail?.case?.assignedTo)) }
    }
    val error = state.error
    if (error != null && outcome?.result != StepResult.UNSURE) Column { Retry(error, R.string.case_load_failed, !state.loading, "case_retry", model::load) }
    val person = state.personError
    when {
        person != null && person.status == 404 -> Text(stringResource(R.string.case_person_gone), Modifier.testTag("case_person_gone").semantics { liveRegion = LiveRegionMode.Polite })
        person != null -> Column { Retry(person, R.string.moderation_read_failed, !state.looking, "case_look_retry", model::look) }
        state.powerless -> Text(stringResource(R.string.case_powerless), Modifier.testTag("case_powerless").semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun stepRefusal(outcome: StepOutcome, holder: CasePerson?): String {
    val failure = outcome.failure ?: return stringResource(R.string.request_rejected)
    return when (failure.code) {
        "moderation_case_assigned" -> if (holder == null) stringResource(R.string.case_taken_someone) else stringResource(R.string.case_taken, holder.username)
        "moderation_case_closed" -> stringResource(R.string.case_already_closed)
        "forbidden" -> stringResource(R.string.moderation_rights_changed)
        "message_already_deleted", "message_not_found" -> stringResource(R.string.case_message_already_gone)
        else -> accountError(failure, refreshShown = false)
    }
}

/** Never formatted, never a link, never a file to open: exactly what was kept. */
@Composable
private fun Messages(state: ReportCaseUi, detail: ReportCaseDetail, display: DisplayPreferences?) {
    val versions = detail.messages
    Section(if (versions.size > 1) R.string.case_messages else R.string.case_message) {
        if (detail.case.about == CaseSubject.DIRECT_MESSAGE) Text(stringResource(R.string.case_message_private), Modifier.testTag("case_private"),
            style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.steward)
        for (message in versions) MessageThen(message, detail.case.person.username, display)
        Muted(stringResource(if (state.message == ReportedMessageState.GONE) R.string.case_message_gone else R.string.case_message_kept),
            Modifier.testTag("case_message_now"))
    }
}

@Composable
private fun MessageThen(message: ReportedMessage, name: String, display: DisplayPreferences?) =
    Column(Modifier.fillMaxWidth().background(ChitChatTheme.colors.raised, MaterialTheme.shapes.medium).padding(12.dp).testTag("case_message"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, style = MaterialTheme.typography.labelLarge)
        val text = message.text?.takeIf { it.isNotBlank() }
        if (text != null) Text(text, Modifier.testTag("case_message_text")) else if (message.file == null) Muted(stringResource(R.string.case_message_empty))
        message.file?.let { file ->
            val locale = LocalConfiguration.current.locales[0]
            Text(stringResource(R.string.case_file, "\u2068${FileNames.withoutBidiControls(file.name)}\u2069", file.mimeType,
                sizeText(attachmentSizeText(file.bytes.coerceAtLeast(0), locale))), style = MaterialTheme.typography.bodyMedium)
        }
        message.sentAt?.let { at -> Muted(time(at, display).let { if (message.edited) stringResource(R.string.case_message_edited, it) else it }) }
    }

@Composable
private fun PersonThen(state: ReportCaseUi, detail: ReportCaseDetail, model: ReportCaseViewModel) = Section(R.string.case_person) {
    val now = detail.case.person.username
    detail.nameThen?.let { Text(stringResource(R.string.case_name_then, it), Modifier.testTag("case_name_then")) }
    if (detail.nameThen != now) Text(stringResource(R.string.case_name_now, now), Modifier.testTag("case_name_now"))
    if (!detail.hasPicture) Muted(stringResource(R.string.case_picture_none)) else {
        val bytes = state.pictureBytes
        val picture = remember(bytes) { bytes?.let { ProfilePictures.decodePicture(it) } }
        val label = stringResource(R.string.case_picture_then)
        Muted(label)
        when {
            picture != null -> Image(picture, contentDescription = label, Modifier.size(128.dp).clip(Lantern.person).testTag("case_picture"))
            state.picture == PictureThen.FAILED || bytes != null -> {
                Text(stringResource(R.string.case_picture_failed), Modifier.testTag("case_picture_failed"))
                // One that arrived but can't be shown wouldn't be any better the second time.
                if (bytes == null) LanternTextButton(onClick = model::load, enabled = !state.loading, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
            }
            else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (detail.pictureChanged) Text(stringResource(R.string.case_picture_changed), Modifier.testTag("case_picture_changed"))
}

/** Claim or release, what may be done to the person, and closing the report. Only what can be done now is there. */
@Composable
private fun CaseActions(state: ReportCaseUi, detail: ReportCaseDetail, session: SessionState, model: ReportCaseViewModel) {
    val case = detail.case
    val me = session.user?.id
    val everyRoom = looksAfterEveryRoom(session.user)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val tall = Modifier.heightIn(min = 48.dp)
            if (case.status == CaseStatus.OPEN) LanternOutlinedButton(onClick = model::claim, enabled = state.canStep, modifier = tall.testTag("case_claim")) {
                Text(stringResource(R.string.case_claim)) }
            // Someone else's claim is only for people who look after every room to undo.
            if (case.status == CaseStatus.IN_REVIEW && (case.assignedTo == null || case.assignedTo.id == me || everyRoom))
                LanternOutlinedButton(onClick = model::release, enabled = state.canStep, modifier = tall.testTag("case_release")) { Text(stringResource(R.string.case_release)) }
            if (case.person.id != me) LanternOutlinedButton(onClick = model::look, enabled = state.canStep && !state.looking, modifier = tall.testTag("case_act")) {
                Text(stringResource(R.string.case_act)) }
            if (state.message == ReportedMessageState.REMOVABLE) LanternOutlinedButton(onClick = model::askToRemove, enabled = state.canStep,
                modifier = tall.testTag("case_remove_message")) { Text(stringResource(R.string.remove_message_action)) }
        }
        if (case.status == CaseStatus.OPEN) Muted(stringResource(R.string.case_claim_hint))
        if (!case.status.closed) PrimaryButton(onClick = model::startClosing, enabled = state.canStep, modifier = Modifier.fillMaxWidth().testTag("case_close")) {
            Text(stringResource(R.string.case_close)) }
        if (state.form == null) RateWaitDialogLine(session, state.limit, R.string.moderation_rate, R.string.moderation_rate_unknown, "case_rate",
            parity = state.refusals % 2 == 1)
    }
}

@Composable
private fun ReportLine(report: CaseReport, display: DisplayPreferences?) = Column(Modifier.fillMaxWidth().testTag("case_report:${report.id}").semantics(mergeDescendants = true) {},
    verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(stringResource(report.category?.let(::reportCategoryLabel) ?: R.string.case_category_other), style = MaterialTheme.typography.titleSmall)
    report.details?.let { Text(it) }
    Muted("${report.reporter.username} · ${time(report.at, display)}")
}

/** How a closed report reads. */
@StringRes
private fun outcomeLabel(outcome: CaseOutcome) = if (outcome == CaseOutcome.USER_WARNED) R.string.case_outcome_warned_done else choiceLabel(outcome)

@StringRes
private fun choiceLabel(outcome: CaseOutcome) = when (outcome) {
    CaseOutcome.NO_VIOLATION -> R.string.case_outcome_none
    CaseOutcome.CONTENT_REMOVED -> R.string.case_outcome_content
    CaseOutcome.USER_WARNED -> R.string.case_outcome_warned
    CaseOutcome.ACCOUNT_RESTRICTED -> R.string.case_outcome_restricted
    CaseOutcome.PICTURE_REMOVED -> R.string.case_outcome_picture
    CaseOutcome.NAME_REQUIRED -> R.string.case_outcome_name
    CaseOutcome.OTHER -> R.string.case_outcome_other
}

/** One question with one answer. Picking "No rule was broken" dismisses the report; everything else resolves it. */
@Composable
private fun CloseDialog(state: ReportCaseUi, form: CloseForm, detail: ReportCaseDetail, session: SessionState, model: ReportCaseViewModel) {
    val sending = state.working != null
    val title = stringResource(R.string.case_close_title)
    FormDialog(onDismissRequest = model::cancelClosing, dismissOnOutsideTap = false,
        modifier = Modifier.lanternDialogEdge().semantics { paneTitle = title }.testTag("case_dialog"),
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        body = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.case_close_body, detail.case.person.username))
                Column(Modifier.selectableGroup()) {
                    Text(stringResource(R.string.case_close_question), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    for (outcome in CaseOutcome.offered(detail.case.about)) OutcomeRow(outcome, form.outcome == outcome, !sending) { model.edit { it.copy(outcome = outcome) } }
                }
                NoteField(form, !sending, model)
                state.outcome?.takeIf { it.result == StepResult.REFUSED }?.let { InlineError(stepRefusal(it, detail.case.assignedTo)) }
                RateWaitDialogLine(session, state.limit, R.string.moderation_rate, R.string.moderation_rate_unknown, "case_close_rate", parity = state.refusals % 2 == 1)
            }
        },
        dismissButton = { LanternTextButton(onClick = model::cancelClosing, enabled = !sending, modifier = Modifier.testTag("case_close_cancel")) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { LanternTextButton(onClick = model::close, enabled = !sending && form.complete, modifier = Modifier.testTag("case_close_confirm")) {
            Text(stringResource(R.string.case_close_confirm)) } })
}

@Composable
private fun OutcomeRow(outcome: CaseOutcome, selected: Boolean, enabled: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(vertical = 4.dp).testTag("case_outcome:${outcome.name}"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(stringResource(choiceLabel(outcome)))
            if (outcome == CaseOutcome.USER_WARNED) Muted(stringResource(R.string.case_outcome_warned_help))
        }
    }

@Composable
private fun NoteField(form: CloseForm, enabled: Boolean, model: ReportCaseViewModel) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val caret = LocalFormDialogCaret.current
    DisposableEffect(caret) { onDispose { caret?.publishLabel(null) } }
    Text(stringResource(if (form.noteRequired) R.string.case_close_note else R.string.case_close_note_optional),
        style = MaterialTheme.typography.titleSmall, modifier = Modifier.onGloballyPositioned { caret?.publishLabel(it) })
    // The field's own value: one read back through the model lags a frame and would move the caret. Memory only.
    var field by remember { mutableStateOf(TextFieldValue(form.note, TextRange(form.note.length))) }
    DialogTextArea(field, { changed -> field = changed; model.edit { it.copy(note = changed.text) } }, enabled = enabled, tag = "case_note_field")
    val count = ReportDetails.length(form.note)
    DialogTextCounter(stringResource(R.string.moderation_reason_counter, count, CASE_NOTE_MAX),
        stringResource(R.string.moderation_reason_too_long, count, CASE_NOTE_MAX), form.tooLong, "case_note_counter")
    Muted(stringResource(R.string.case_close_note_seen))
}
