package io.github.thiesi.chitchat.feature.admin

import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.pluralStringResource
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
import io.github.thiesi.chitchat.core.admin.BackupHealth
import io.github.thiesi.chitchat.core.admin.LOCKDOWN_MESSAGE_MAX
import io.github.thiesi.chitchat.core.admin.Lockdown
import io.github.thiesi.chitchat.core.admin.PushHealth
import io.github.thiesi.chitchat.core.admin.ServerStatus
import io.github.thiesi.chitchat.core.media.attachmentSizeText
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
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.core.ui.sizeText
import io.github.thiesi.chitchat.feature.account.accountError
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.feature.auth.installationOf
import io.github.thiesi.chitchat.feature.moderation.Retry
import java.text.NumberFormat
import java.time.Instant

@Composable private fun moment(at: Instant, session: SessionState) = messageTime(at.toString(), session.chatPolicy?.display)

/** How the server is doing: what needs someone's attention first, then the figures. */
@Composable
fun ServerStatusScreen(model: ServerStatusViewModel, session: SessionState) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    val status = state.status
    Column(Modifier.fillMaxWidth().testTag("server_status"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (state.refused) { Text(stringResource(R.string.status_refused), Modifier.testTag("status_refused")); return@Column }
        state.error?.let { Column { Retry(it, R.string.status_load_failed, !state.loading, "status_retry", model::load) } }
        if (status == null) { if (state.loading) LoadingRows(Lantern.person); return@Column }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("status_busy"))
        Attention(status)
        Figures(status, session)
        LanternOutlinedButton(onClick = model::load, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("status_refresh")) {
            Text(stringResource(R.string.status_refresh))
        }
    }
}

@Composable
private fun Attention(status: ServerStatus) {
    @Composable fun notice(@StringRes lead: Int, @StringRes body: Int, tag: String) = WarningNotice(stringResource(lead), stringResource(body), Modifier.testTag(tag))
    if (status.cleanupOverdue) notice(R.string.status_cleanup_lead, R.string.status_cleanup_body, "status_cleanup_notice")
    if (status.push == PushHealth.DELAYED) notice(R.string.status_push_lead, R.string.status_push_body, "status_push_notice")
    if (status.backups == BackupHealth.FAILED) notice(R.string.status_backup_failed_lead, R.string.status_backup_body, "status_backup_notice")
    if (status.backups == BackupHealth.OVERDUE) notice(R.string.status_backup_overdue_lead, R.string.status_backup_body, "status_backup_notice")
}

@Composable
private fun Figures(status: ServerStatus, session: SessionState) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val whole = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val tenths = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 } }
    @Composable fun size(bytes: Long) = sizeText(attachmentSizeText(bytes, locale))
    Section(R.string.status_now) {
        Figure(R.string.status_people, whole.format(status.connectedPeople))
        Figure(R.string.status_in_rooms, whole.format(status.peopleInRooms))
        Figure(R.string.status_connections, whole.format(status.connections))
        Figure(R.string.status_failed_sign_ins, whole.format(status.failedSignIns))
    }
    Section(R.string.status_storage) {
        val files = status.files.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        Figure(R.string.status_files, pluralStringResource(R.plurals.status_files_value, files, size(status.fileBytes), whole.format(files)))
        status.diskFree?.let { free -> Figure(R.string.status_disk,
            status.diskTotal?.let { stringResource(R.string.status_disk_value, size(free), size(it)) } ?: size(free)) }
        Figure(R.string.status_database, size(status.databaseBytes))
        Figure(R.string.status_database_time, stringResource(R.string.status_millis, tenths.format(status.databaseMillis)))
    }
    Section(R.string.status_upkeep) {
        Figure(R.string.status_cleanup, status.lastCleanup?.let { moment(it, session) } ?: stringResource(R.string.status_never))
        status.push?.let { Figure(R.string.status_push, stringResource(when (it) {
            PushHealth.OK -> R.string.status_push_ok
            PushHealth.DELAYED -> R.string.status_push_delayed
            PushHealth.OFF -> R.string.status_push_off
        })) }
        status.backups?.let { health -> Figure(R.string.status_backup, status.lastBackup?.let { moment(it, session) } ?: stringResource(when (health) {
            BackupHealth.NOT_TRACKED -> R.string.status_backup_not_tracked
            BackupHealth.UNKNOWN, BackupHealth.OK -> R.string.status_backup_unknown
            BackupHealth.FAILED, BackupHealth.OVERDUE -> R.string.status_never
        })) }
        Figure(R.string.status_version, status.version)
        // Only worth a line when it isn't an ordinary server.
        if (status.environment.isNotBlank() && status.environment != "production") Figure(R.string.status_environment, status.environment)
    }
}

@Composable
private fun Section(@StringRes title: Int, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    content()
}

/** The figure follows its name, or goes below it when both don't fit in one line. */
@Composable
private fun Figure(@StringRes name: Int, value: String) = FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
    horizontalArrangement = Arrangement.SpaceBetween) {
    Text(stringResource(name), Modifier.padding(end = 16.dp), color = ChitChatTheme.colors.textMuted)
    Text(value)
}

/** The maintenance lockdown: whether it's on and what people see, and turning it on or off after confirming who's asking. */
@Composable
fun LockdownScreen(model: LockdownViewModel, session: SessionState) {
    val state by model.state.collectAsStateWithLifecycle()
    val prompt by model.stepUp.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    DisposableEffect(model) { onDispose { if (activity?.isChangingConfigurations != true) model.leave() } }
    val lockdown = state.lockdown
    Column(Modifier.fillMaxWidth().testTag("lockdown"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.refused) { Text(stringResource(R.string.lockdown_refused), Modifier.testTag("lockdown_refused")); return@Column }
        if (lockdown != null) StatusCard(lockdown, session)
        if (state.form == null) state.outcome?.let { Outcome(it, state, model) }
        // An unclear answer has its own Check.
        state.error?.takeIf { state.outcome?.result != LockdownResult.UNSURE }?.let { failure ->
            Column { Retry(failure, R.string.lockdown_load_failed, !state.loading, "lockdown_retry", model::load) } }
        if (state.loading || state.working != null) { if (lockdown == null) LoadingRows(Lantern.person) else LinearProgressIndicator(Modifier.fillMaxWidth().testTag("lockdown_busy")) }
        if (lockdown == null) return@Column
        Text(stringResource(R.string.lockdown_what))
        @Composable fun action(@StringRes label: Int, tag: String, onClick: () -> Unit) =
            LanternOutlinedButton(onClick = onClick, enabled = state.canChange, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(label)) }
        if (lockdown.on) {
            action(R.string.lockdown_turn_off, "lockdown_turn_off", model::askToEnd)
            action(R.string.lockdown_change, "lockdown_change", model::start)
        } else action(R.string.lockdown_turn_on, "lockdown_turn_on", model::start)
    }
    val asking = prompt
    if (asking != null) StepUpDialog(title = stringResource(R.string.lockdown_step_up_title), methods = asking.methods, busy = asking.busy,
        errorMessage = asking.error?.let { accountError(it, refreshShown = false) }, onVerify = model::verify,
        onCancel = model::cancelVerification, failure = asking.error, installation = installationOf(session))
    else state.form?.let { LockdownDialog(state, it, model) }
    if (state.ending) AlertDialog(onDismissRequest = model::keep, modifier = Modifier.lanternDialogEdge().testTag("lockdown_off_dialog"),
        title = { Text(stringResource(R.string.lockdown_off_title)) },
        text = { DialogScrollBody { Text(stringResource(R.string.lockdown_off_body)) } },
        dismissButton = { LanternTextButton(onClick = model::keep) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { LanternTextButton(onClick = model::end, modifier = Modifier.testTag("lockdown_off_confirm")) { Text(stringResource(R.string.lockdown_off_confirm)) } })
}

@Composable
private fun StatusCard(lockdown: Lockdown, session: SessionState) =
    Column(Modifier.fillMaxWidth().background(ChitChatTheme.colors.raised, MaterialTheme.shapes.medium).padding(16.dp).testTag("lockdown_status"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (lockdown.on) R.string.lockdown_on else R.string.lockdown_off), Modifier.testTag("lockdown_state"), style = MaterialTheme.typography.titleMedium,
            color = if (lockdown.on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (lockdown.on) {
            lockdown.since?.let { Text(stringResource(R.string.lockdown_since, moment(it, session)), color = ChitChatTheme.colors.textMuted) }
            Text(stringResource(R.string.lockdown_message_seen), color = ChitChatTheme.colors.textMuted)
            Text(lockdown.message, Modifier.testTag("lockdown_message_shown"))
        }
    }

@Composable
private fun Outcome(outcome: LockdownOutcome, state: LockdownUi, model: LockdownViewModel) {
    if (outcome.result == LockdownResult.REFUSED) { InlineError(refusal(outcome)); return }
    val signedOut = outcome.signedOut
    val text = when (outcome.result) {
        LockdownResult.NOT_THERE -> stringResource(R.string.lockdown_not_there)
        LockdownResult.UNSURE -> stringResource(R.string.lockdown_unsure)
        else -> if (!outcome.change.on) stringResource(R.string.lockdown_done_off) else listOfNotNull(stringResource(R.string.lockdown_done_on),
            signedOut?.let { pluralStringResource(R.plurals.lockdown_signed_out, it, it) }).joinToString(" ")
    }
    Text(text, Modifier.testTag("lockdown_outcome").semantics { liveRegion = LiveRegionMode.Polite })
    if (outcome.result == LockdownResult.UNSURE) LanternOutlinedButton(onClick = model::load, enabled = !state.loading,
        modifier = Modifier.heightIn(min = 48.dp).testTag("lockdown_check")) { Text(stringResource(R.string.lockdown_check)) }
}

@Composable
private fun refusal(outcome: LockdownOutcome): String {
    val failure = outcome.failure ?: return stringResource(R.string.request_rejected)
    return if (failure.status == 403 && failure.code != "step_up_required") stringResource(R.string.lockdown_refused) else accountError(failure, refreshShown = false)
}

@Composable
private fun LockdownDialog(state: LockdownUi, form: LockdownForm, model: LockdownViewModel) {
    val on = state.lockdown?.on == true
    val title = stringResource(if (on) R.string.lockdown_change_title else R.string.lockdown_on_title)
    val idle = state.working == null
    FormDialog(onDismissRequest = model::cancelForm, dismissOnOutsideTap = false,
        modifier = Modifier.lanternDialogEdge().semantics { paneTitle = title }.testTag("lockdown_dialog"),
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        body = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!on) Text(stringResource(R.string.lockdown_what))
                MessageField(form, idle, model)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(form.signOutOthers, enabled = idle, role = Role.Switch) { chosen -> model.edit { it.copy(signOutOthers = chosen) } }
                    .testTag("lockdown_sign_out"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.lockdown_sign_out))
                        Text(stringResource(R.string.lockdown_sign_out_help), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
                    }
                    Switch(form.signOutOthers, onCheckedChange = null, enabled = idle)
                }
                state.outcome?.takeIf { it.result == LockdownResult.REFUSED }?.let { InlineError(refusal(it)) }
            }
        },
        dismissButton = { LanternTextButton(onClick = model::cancelForm, enabled = idle, modifier = Modifier.testTag("lockdown_cancel")) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            val enabled = idle && !form.tooLong
            LanternTextButton(onClick = model::confirm, enabled = enabled, modifier = Modifier.testTag("lockdown_confirm")) {
                Text(stringResource(if (on) R.string.lockdown_save else R.string.lockdown_on_confirm), color = if (enabled) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted)
            }
        })
}

@Composable
private fun MessageField(form: LockdownForm, enabled: Boolean, model: LockdownViewModel) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val caret = LocalFormDialogCaret.current
    DisposableEffect(caret) { onDispose { caret?.publishLabel(null) } }
    Text(stringResource(R.string.lockdown_message), style = MaterialTheme.typography.titleSmall, modifier = Modifier.onGloballyPositioned { caret?.publishLabel(it) })
    // The field's own value: one read back through the model lags a frame and would move the caret.
    var field by remember { mutableStateOf(TextFieldValue(form.message, TextRange(form.message.length))) }
    DialogTextArea(field, { changed -> field = changed; model.edit { it.copy(message = changed.text) } }, enabled = enabled, tag = "lockdown_message")
    val count = ReportDetails.length(form.message)
    DialogTextCounter(stringResource(R.string.moderation_reason_counter, count, LOCKDOWN_MESSAGE_MAX),
        stringResource(R.string.moderation_reason_too_long, count, LOCKDOWN_MESSAGE_MAX), form.tooLong, "lockdown_counter")
    Text(stringResource(R.string.lockdown_message_help), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
}
