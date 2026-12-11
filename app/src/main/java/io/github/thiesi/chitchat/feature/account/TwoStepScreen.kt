package io.github.thiesi.chitchat.feature.account

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.Passkey
import io.github.thiesi.chitchat.core.account.PasskeyProblem
import io.github.thiesi.chitchat.core.account.TwoStepStatus
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.core.status.Wait
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.FormDialog
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.OnScreenLeft
import io.github.thiesi.chitchat.core.ui.WarningLine
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.feature.auth.passkeyNotAddedText
import io.github.thiesi.chitchat.feature.status.waitText

/** Few enough recovery codes to make new ones soon (account-security.md). */
private const val FEW_CODES = 3

/**
 * The Two-step sign-in row in Privacy and security, with what's on. It shows while the server offers an authenticator app
 * or the account already has a second step; a status that couldn't be read leaves the line out.
 */
@Composable
internal fun TwoStepRow(model: TwoStepViewModel, session: SessionState, onOpen: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    // Opened during a session refresh, when nothing could be read: read once it's over.
    LaunchedEffect(session.busy) { if (!session.busy && state.status == null && state.loadError != null) model.load() }
    val status = state.status
    if (!session.authenticatorOffered && (status == null || !status.enabled && !status.passkeysOffered)) return
    AccountRow(stringResource(R.string.two_step_title), status?.let { twoStepSummary(it) }, "two_step_row", onOpen)
}

@Composable
internal fun twoStepSummary(status: TwoStepStatus): String = if (!status.enabled) stringResource(R.string.two_step_off) else listOfNotNull(
    stringResource(R.string.two_step_on),
    stringResource(R.string.authenticator_title).takeIf { status.authenticator != null },
    status.passkeys.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.two_step_passkeys, it, it) },
    pluralStringResource(R.plurals.two_step_codes_left, status.codesLeft, status.codesLeft)).joinToString(" · ")

/** What's asked before something changes; it survives rotation. */
private enum class Ask { REMOVE_AUTHENTICATOR, ADD_PASSKEY, RENAME, REMOVE_PASSKEY, NEW_CODES, TURN_OFF }

/** Two-step sign-in: what's on, and everything the app can change about it. */
@Composable
fun TwoStepScreen(model: TwoStepViewModel, session: SessionState, installation: String, pushOn: Boolean, unsentDrafts: Boolean, onSetup: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val colors = ChitChatTheme.colors
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    OnScreenLeft(model::leave)
    val openSetup = state.setup?.opened == false
    LaunchedEffect(openSetup) { if (openSetup) { model.setupOpened(); onSetup() } }
    var ask by rememberSaveable { mutableStateOf<Ask?>(null) }
    var askedId by rememberSaveable { mutableLongStateOf(0L) }
    val status = state.status
    val enabled = !state.working && !state.loading && state.setup == null && !session.busy && !session.refreshRequired && !session.updateRequired
    Column(Modifier.fillMaxWidth().testTag("two_step_screen"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val appPossible = session.authenticatorOffered || status?.authenticator != null
        Text(stringResource(if (appPossible) R.string.two_step_lead else R.string.two_step_lead_passkeys))
        state.outcome?.let { Outcome(it) }
        state.loadError?.let { InlineError(stringResource(R.string.two_step_load_failed)) }
        if (state.loading || state.working || state.setup?.busy == true) CircularProgressIndicator(Modifier.testTag("two_step_busy"))
        else if (status == null) LanternTextButton(onClick = model::load, enabled = !session.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("two_step_retry")) { Text(stringResource(R.string.places_try_again)) }
        if (status != null) {
            Surface(Modifier.fillMaxWidth().testTag("two_step_status"), color = colors.raised, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(if (status.enabled) R.string.two_step_on else R.string.two_step_off), style = MaterialTheme.typography.titleMedium)
                    Text(when {
                        status.required -> stringResource(R.string.two_step_required, installation)
                        status.enabled -> stringResource(R.string.two_step_on_body)
                        else -> stringResource(R.string.two_step_off_body)
                    }, color = colors.textMuted)
                }
            }
            if (appPossible) AuthenticatorSection(status, session, installation, enabled, model::beginSetup) { ask = Ask.REMOVE_AUTHENTICATOR }
            if (status.passkeys.isNotEmpty() || status.passkeysOffered) PasskeySection(status, installation, enabled,
                onAdd = { ask = Ask.ADD_PASSKEY }.takeIf { status.passkeysOffered && session.public?.passkeys == true },
                onRename = { askedId = it.id; ask = Ask.RENAME }, onRemove = { askedId = it.id; ask = Ask.REMOVE_PASSKEY })
            if (status.enabled) CodesSection(status, enabled) { ask = Ask.NEW_CODES }
            if (status.enabled && !status.required) LanternTextButton(onClick = { ask = Ask.TURN_OFF }, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("two_step_turn_off")) {
                Text(stringResource(R.string.two_step_turn_off), color = if (enabled) MaterialTheme.colorScheme.error else colors.textMuted)
            }
        }
    }
    val passkey = status?.passkeys?.firstOrNull { it.id == askedId }
    fun close() { ask = null }
    when (ask) {
        Ask.REMOVE_AUTHENTICATOR -> Decision(stringResource(R.string.authenticator_remove_title), stringResource(R.string.authenticator_remove_body),
            stringResource(R.string.two_step_remove), { close(); model.removeAuthenticator() }, ::close)
        Ask.REMOVE_PASSKEY -> if (passkey != null) Decision(stringResource(R.string.passkey_remove_title, passkeyName(passkey)),
            stringResource(R.string.passkey_remove_body), stringResource(R.string.two_step_remove), { close(); model.removePasskey(passkey.id) }, ::close)
        // The phone's model, as it's shown in its own settings: the person sees it and can change it before it's sent.
        Ask.ADD_PASSKEY -> PasskeyName(stringResource(R.string.passkey_add), stringResource(R.string.passkey_add_name_body),
            remember { Build.MODEL.orEmpty().take(TwoStepViewModel.PASSKEY_NAME_MAX) }, stringResource(R.string.mfa_totp_continue),
            { close(); model.addPasskey(it) }, ::close)
        Ask.RENAME -> if (passkey != null) PasskeyName(stringResource(R.string.passkey_rename_title), null, passkey.label,
            stringResource(R.string.username_choose_save), { close(); model.renamePasskey(passkey.id, it) }, ::close)
        Ask.NEW_CODES -> Decision(stringResource(R.string.two_step_new_codes_title), stringResource(R.string.two_step_new_codes_body),
            stringResource(R.string.two_step_new_codes_confirm), { close(); model.replaceCodes() }, ::close)
        Ask.TURN_OFF -> Decision(stringResource(R.string.two_step_turn_off_title), listOfNotNull(R.string.two_step_turn_off_body,
            R.string.password_change_push.takeIf { pushOn }, R.string.password_change_drafts.takeIf { unsentDrafts }).map { stringResource(it) }.joinToString(" "),
            stringResource(R.string.two_step_turn_off_confirm), { close(); model.turnOff() }, ::close)
        null -> Unit
    }
    if (state.setup == null) TwoStepProof(model, installation)
}

/** The proof dialog, on whichever of the two screens asked for it. */
@Composable
internal fun TwoStepProof(model: TwoStepViewModel, installation: String) {
    val prompt by model.stepUp.collectAsStateWithLifecycle()
    prompt?.let { shown ->
        StepUpDialog(title = stringResource(R.string.two_step_step_up_title), methods = shown.methods, busy = shown.busy,
            errorMessage = shown.error?.let { accountError(it, refreshShown = false) }, onVerify = model::verify,
            onCancel = model::cancelVerification, failure = shown.error, installation = installation)
    }
}

@Composable
private fun Outcome(outcome: TwoStepOutcome) {
    val line = when (outcome) {
        TwoStepOutcome.AuthenticatorOn -> R.string.authenticator_turned_on
        TwoStepOutcome.AuthenticatorRemoved -> R.string.authenticator_removed
        TwoStepOutcome.PasskeyAdded -> R.string.passkey_added
        TwoStepOutcome.PasskeyRenamed -> R.string.passkey_renamed
        TwoStepOutcome.PasskeyRemoved -> R.string.passkey_removed
        TwoStepOutcome.LastMethod -> R.string.two_step_last_method
        TwoStepOutcome.AuthenticatorUnavailable -> R.string.authenticator_unavailable
        TwoStepOutcome.NotTurnedOff -> R.string.two_step_not_turned_off
        TwoStepOutcome.Unconfirmed -> R.string.two_step_unconfirmed
        TwoStepOutcome.OnWithoutCodes -> return WarningNotice(stringResource(R.string.authenticator_turned_on),
            stringResource(R.string.two_step_codes_missing), Modifier.testTag("two_step_outcome"))
        TwoStepOutcome.CodesLost -> return WarningNotice(stringResource(R.string.two_step_codes_lost_lead),
            stringResource(R.string.two_step_codes_lost_body), Modifier.testTag("two_step_outcome"))
        TwoStepOutcome.PasskeyWithoutCodes -> return WarningNotice(stringResource(R.string.passkey_added),
            stringResource(R.string.two_step_codes_missing), Modifier.testTag("two_step_outcome"))
        // Closing the phone's window is the person's own choice, not an error.
        is TwoStepOutcome.PasskeyNotAdded -> if (outcome.problem == PasskeyProblem.CANCELLED) passkeyNotAddedText(outcome.problem)
            else return InlineError(stringResource(passkeyNotAddedText(outcome.problem)))
        is TwoStepOutcome.Failed -> return InlineError(twoStepError(outcome.failure))
    }
    Text(stringResource(line), Modifier.testTag("two_step_outcome").semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun twoStepError(failure: ApiFailure): String = if (!failure.isRateBudgetRefusal()) accountError(failure, refreshShown = false)
    else failure.retryAfterSeconds?.let { stringResource(R.string.two_step_rate_limited, waitText(Wait.of(it * 1000))) }
        ?: stringResource(R.string.two_step_rate_limited_unknown)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, tag: String, actions: (@Composable () -> Unit)? = null, lines: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        lines()
        if (actions != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }

@Composable
private fun dates(created: String?, used: String?): String? = recoveryKeyDate(created, io.github.thiesi.chitchat.core.ui.shownLocale())?.let { added ->
    recoveryKeyDate(used, io.github.thiesi.chitchat.core.ui.shownLocale())?.let { stringResource(R.string.two_step_added_used, added, it) } ?: stringResource(R.string.two_step_added_never, added)
}

@Composable
private fun AuthenticatorSection(status: TwoStepStatus, session: SessionState, installation: String, enabled: Boolean, onSetup: () -> Unit, onRemove: () -> Unit) {
    val colors = ChitChatTheme.colors
    val app = status.authenticator
    Section(stringResource(R.string.authenticator_title), "authenticator_section", actions = {
        if (app == null) LanternOutlinedButton(onClick = onSetup, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("authenticator_set_up")) {
            Text(stringResource(R.string.authenticator_set_up))
        } else {
            // A server that can't set one up can't replace one either.
            if (session.authenticatorOffered) LanternTextButton(onClick = onSetup, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("authenticator_new_phone")) { Text(stringResource(R.string.authenticator_new_phone)) }
            if (status.canRemoveAuthenticator) LanternTextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("authenticator_remove")) { Text(stringResource(R.string.two_step_remove)) }
        }
    }) {
        if (app == null) Text(stringResource(R.string.authenticator_about), color = colors.textMuted)
        else {
            dates(app.createdAt, app.lastUsedAt)?.let { Text(it, color = colors.textMuted) }
            if (!app.working) Text(stringResource(R.string.authenticator_not_working, installation), Modifier.testTag("authenticator_not_working"))
            if (!status.canRemoveAuthenticator && !status.required) Text(stringResource(R.string.authenticator_only_method), color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PasskeySection(status: TwoStepStatus, installation: String, enabled: Boolean, onAdd: (() -> Unit)?,
    onRename: (Passkey) -> Unit, onRemove: (Passkey) -> Unit) =
    Section(stringResource(R.string.passkeys_title), "passkeys_section", actions = if (onAdd == null) null else { {
        LanternOutlinedButton(onClick = onAdd, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("passkey_add")) {
            Text(stringResource(R.string.passkey_add))
        }
    } }) {
        if (onAdd != null && status.passkeys.isEmpty()) Text(stringResource(R.string.passkeys_about), color = ChitChatTheme.colors.textMuted)
        status.passkeys.forEach { passkey -> PasskeyRow(passkey, enabled, status.canRemovePasskey, { onRename(passkey) }, { onRemove(passkey) }) }
        if (status.passkeys.isNotEmpty() && !status.canRemovePasskey) Text(stringResource(R.string.passkeys_last),
            color = ChitChatTheme.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        if (onAdd == null && status.passkeysOffered) Text(stringResource(R.string.passkeys_add_on_website, installation), color = ChitChatTheme.colors.textMuted)
    }

@Composable
private fun passkeyName(passkey: Passkey) = passkey.label.ifEmpty { stringResource(R.string.passkey_unnamed) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasskeyRow(passkey: Passkey, enabled: Boolean, removable: Boolean, onRename: () -> Unit, onRemove: () -> Unit) =
    Column(Modifier.fillMaxWidth().testTag("passkey:${passkey.id}")) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(passkeyName(passkey), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = listOfNotNull(dates(passkey.createdAt, passkey.lastUsedAt), stringResource(R.string.passkey_synced).takeIf { passkey.synced })
            if (line.isNotEmpty()) Text(line.joinToString(" · "), color = ChitChatTheme.colors.textMuted)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val rename = stringResource(R.string.passkey_rename_named, passkeyName(passkey))
            LanternTextButton(onClick = onRename, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("passkey_rename:${passkey.id}")
                .semantics { contentDescription = rename }) { Text(stringResource(R.string.passkey_rename)) }
            val remove = stringResource(R.string.passkey_remove_named, passkeyName(passkey))
            if (removable) LanternTextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("passkey_remove:${passkey.id}").semantics { contentDescription = remove }) { Text(stringResource(R.string.two_step_remove)) }
        }
    }

@Composable
private fun CodesSection(status: TwoStepStatus, enabled: Boolean, onNew: () -> Unit) = Section(stringResource(R.string.two_step_codes_title),
    "codes_section", actions = {
        LanternTextButton(onClick = onNew, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("two_step_new_codes")) {
            Text(stringResource(R.string.two_step_new_codes))
        }
    }) {
        val left = pluralStringResource(R.plurals.two_step_codes_left_line, status.codesLeft, status.codesLeft)
        if (status.codesLeft > FEW_CODES) Text(left, color = ChitChatTheme.colors.textMuted)
        else WarningLine(left, stringResource(R.string.two_step_codes_soon), Modifier.testTag("two_step_codes_few"))
        Text(stringResource(R.string.two_step_codes_about), color = ChitChatTheme.colors.textMuted)
    }

@Composable
internal fun Decision(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true) = AlertDialog(onDismissRequest = onDismiss,
    modifier = Modifier.lanternDialogEdge(), title = { Text(title) },
    text = { DialogScrollBody(Modifier.testTag("two_step_dialog_body")) { Text(body) } },
    dismissButton = { LanternTextButton(onClick = onDismiss, Modifier.testTag("two_step_dialog_cancel")) { Text(stringResource(R.string.cancel)) } },
    confirmButton = { LanternTextButton(onClick = onConfirm, Modifier.testTag("two_step_dialog_confirm")) {
        if (destructive) Text(confirm, color = MaterialTheme.colorScheme.error) else Text(confirm)
    } })

@Composable
private fun PasskeyName(title: String, body: String?, initial: String, confirm: String, onName: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val trimmed = name.trim()
    val long = trimmed.codePointCount(0, trimmed.length) > TwoStepViewModel.PASSKEY_NAME_MAX
    FormDialog(onDismissRequest = onDismiss, title = { Text(title) }, modifier = Modifier.lanternDialogEdge(),
        dismissOnOutsideTap = false,
        dismissButton = { LanternTextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { LanternTextButton(onClick = { onName(trimmed) }, enabled = trimmed.isNotEmpty() && !long,
            modifier = Modifier.testTag("passkey_name_save")) { Text(confirm) } }) {
        if (body != null) Text(body)
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("passkey_name"), label = { Text(stringResource(R.string.passkey_name)) },
            singleLine = true, isError = long, supportingText = if (long) { { Text(stringResource(R.string.passkey_name_long)) } } else null,
            shape = MaterialTheme.shapes.medium)
    }
}
