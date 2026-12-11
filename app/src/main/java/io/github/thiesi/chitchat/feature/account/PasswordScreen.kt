package io.github.thiesi.chitchat.feature.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PasswordChangedNotice
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.OnScreenLeft
import io.github.thiesi.chitchat.core.ui.PinnedAction
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.feature.auth.ResetProblem
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.feature.auth.installationOf
import io.github.thiesi.chitchat.feature.auth.resetProblem

/** A settings row that opens a screen: a title and, when there's something to say, a muted line. */
@Composable
internal fun AccountRow(title: String, supporting: String?, tag: String, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).padding(vertical = 8.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        supporting?.let { Text(it, color = ChitChatTheme.colors.textMuted) }
    }
}

/**
 * Change password, or the [first] one of an account that has none (no current one to ask for). The fields live in composition memory only: never saved, cleared when the app leaves the screen,
 * kept after a refusal so only the wrong one needs typing again. A change that went through shows on Rooms as a fresh
 * sign-in ([PasswordChangedStrip]); one whose answer was lost offers Check, never a second attempt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PasswordScreen(model: PasswordViewModel, session: SessionState, onRefresh: () -> Unit, pushOn: Boolean, unsentDrafts: Boolean,
    first: Boolean = false) {
    val state by model.state.collectAsStateWithLifecycle()
    val prompt by model.stepUp.collectAsStateWithLifecycle()
    OnScreenLeft(model::cancelVerification)
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { current = ""; next = ""; confirmation = ""; visible = false; attempted = false }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = ChitChatTheme.colors
    val ready = session.phase == SessionPhase.AUTHENTICATED && !session.busy && !session.refreshRequired && !session.storageWarning &&
        !session.updateRequired && !state.sending
    val problem = resetProblem(session.user?.username.orEmpty(), next, confirmation)
    val outcome = state.outcome
    val unknown = outcome == PasswordChange.Unknown
    fun edit(change: () -> Unit) { change(); attempted = false; model.edited() }
    val transformation = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    fun options(action: ImeAction) = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = action)
    Column(Modifier.testTag("password_screen"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(if (first) stringResource(R.string.password_set_lead, session.user?.username.orEmpty()) else stringResource(R.string.password_change_lead))
        val also = listOfNotNull(R.string.password_change_push.takeIf { pushOn }, R.string.password_change_drafts.takeIf { unsentDrafts })
        if (also.isNotEmpty()) Text(also.map { stringResource(it) }.joinToString(" "), Modifier.testTag("password_change_also"), color = colors.textMuted)
        if (unknown) WarningNotice(stringResource(if (first) R.string.password_set_unknown_lead else R.string.password_unknown_lead), stringResource(R.string.password_unknown_body),
            Modifier.testTag("password_unknown"))
        if (!first) OutlinedTextField(current, { edit { current = it } }, Modifier.fillMaxWidth().testTag("password_current")
            .semantics { contentType = ContentType.Password }, label = { Text(stringResource(R.string.password_current)) },
            enabled = !state.sending, singleLine = true, isError = outcome == PasswordChange.WrongCurrentPassword,
            supportingText = if (outcome == PasswordChange.WrongCurrentPassword) { {
                Text(stringResource(R.string.password_current_wrong), Modifier.testTag("password_current_wrong")
                    .semantics { liveRegion = LiveRegionMode.Polite })
            } } else null,
            visualTransformation = transformation, keyboardOptions = options(ImeAction.Next), shape = MaterialTheme.shapes.medium)
        val weak = attempted && problem == ResetProblem.PASSWORD || outcome == PasswordChange.WeakPassword
        OutlinedTextField(next, { edit { next = it } }, Modifier.fillMaxWidth().testTag("password_new")
            .semantics { contentType = ContentType.NewPassword }, label = { Text(stringResource(R.string.reset_new_password)) },
            enabled = !state.sending, singleLine = true, isError = weak,
            supportingText = { Text(stringResource(R.string.password_new_rules),
                if (weak) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier) },
            visualTransformation = transformation, keyboardOptions = options(ImeAction.Next), shape = MaterialTheme.shapes.medium)
        val mismatch = attempted && problem == ResetProblem.CONFIRMATION
        OutlinedTextField(confirmation, { edit { confirmation = it } }, Modifier.fillMaxWidth().testTag("password_confirm"),
            label = { Text(stringResource(R.string.reset_confirm_password)) }, enabled = !state.sending, singleLine = true, isError = mismatch,
            supportingText = if (mismatch) { {
                Text(stringResource(R.string.password_mismatch), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } } else null,
            visualTransformation = transformation, keyboardOptions = options(ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); keyboard?.hide() }), shape = MaterialTheme.shapes.medium)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("password_visible")
            .toggleable(value = visible, role = Role.Checkbox) { visible = it },
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = visible, onCheckedChange = null)
            Text(stringResource(R.string.password_show))
        }
        // Below the fields while the keyboard is hidden, gone while it shows (#275), as on Reset your password.
        if (!WindowInsets.isImeVisible) PinnedAction(hideWhileImeVisible = true) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    outcome == PasswordChange.NotChanged -> InlineError(stringResource(if (first) R.string.password_not_set else R.string.password_not_changed))
                    outcome is PasswordChange.Failed -> InlineError(accountError(outcome.failure, refreshShown = false))
                }
                if (state.sending) Row(Modifier.testTag("password_sending").semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(stringResource(if (first) R.string.password_setting else R.string.password_changing))
                }
                if (unknown) PrimaryButton(onClick = onRefresh, enabled = !session.busy,
                    modifier = Modifier.fillMaxWidth().testTag("password_check")) { Text(stringResource(R.string.password_check)) }
                else PrimaryButton(onClick = {
                    attempted = true
                    if (problem == null) { focus.clearFocus(); keyboard?.hide(); if (first) model.set(next) else model.change(current, next) }
                }, enabled = ready && (first || current.isNotEmpty()) && next.isNotEmpty() && confirmation.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("password_submit")) { Text(stringResource(if (first) R.string.password_set else R.string.password_change)) }
            }
        }
    }
    prompt?.let { shown ->
        StepUpDialog(title = stringResource(R.string.password_set_step_up_title), methods = shown.methods, busy = shown.busy,
            errorMessage = shown.error?.let { accountError(it, refreshShown = false) }, onVerify = model::verify,
            onCancel = model::cancelVerification, failure = shown.error, installation = installationOf(session))
    }
}

/** On the Rooms screen after a change: what it did, and the way back to notifications when it ended them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PasswordChangedStrip(notice: PasswordChangedNotice, onNotifications: (() -> Unit)?, onDone: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("password_changed")
        .semantics { liveRegion = LiveRegionMode.Polite }, color = ChitChatTheme.colors.raised, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Box(Modifier.padding(end = 8.dp)) {
                Text(stringResource(when {
                    notice.twoStepOff -> if (notice.pushStopped) R.string.two_step_turned_off_push else R.string.two_step_turned_off
                    notice.firstPassword -> if (notice.pushStopped) R.string.password_added_push else R.string.password_added
                    notice.pushStopped -> R.string.password_changed_push
                    else -> R.string.password_changed
                }))
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LanternTextButton(onClick = onDone, Modifier.heightIn(min = 48.dp).testTag("password_changed_ok")) {
                    Text(stringResource(R.string.password_changed_ok))
                }
                if (notice.pushStopped && onNotifications != null) LanternTextButton(onClick = onNotifications,
                    Modifier.heightIn(min = 48.dp).testTag("password_changed_notifications")) {
                    Text(stringResource(R.string.password_changed_turn_on))
                }
            }
        }
    }
}
