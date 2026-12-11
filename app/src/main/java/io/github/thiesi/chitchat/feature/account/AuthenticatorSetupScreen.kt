package io.github.thiesi.chitchat.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.authenticatorCode
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.OnScreenLeft
import io.github.thiesi.chitchat.core.ui.PinnedAction
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.QrCode
import io.github.thiesi.chitchat.core.ui.SecureWindow
import io.github.thiesi.chitchat.core.ui.qrSquares
import io.github.thiesi.chitchat.feature.auth.AuthenticatorCodeContentType
import io.github.thiesi.chitchat.feature.auth.AuthenticatorCodeKeyboard

/**
 * Set up an authenticator app (account-security.md). The QR code is for an app on another device; the key is for one on
 * this phone, so switching to that app and back keeps everything here. Leaving the screen forgets the key and tells the
 * server once. The window stays out of screenshots, recordings and the recents thumbnail.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AuthenticatorSetupScreen(model: TwoStepViewModel, session: SessionState, installation: String, copy: (String) -> Boolean, onDone: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    SecureWindow()
    val token = remember { model.state.value.setup?.token }
    OnScreenLeft { model.closeSetup(token) }
    val shown = state.setup
    LaunchedEffect(shown == null) { if (shown == null) onDone() }
    if (shown == null) return
    val colors = ChitChatTheme.colors
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var code by remember(shown.setup.id) { mutableStateOf("") }
    var keyShown by rememberSaveable { mutableStateOf(false) }
    var copied by remember(shown.setup.id) { mutableStateOf(false) }
    val problem = shown.problem
    val over = problem == SetupProblem.Expired || problem == SetupProblem.NotTurnedOn
    val enabled = !shown.busy && !session.busy && !session.refreshRequired && !session.updateRequired
    // A refused code is worthless, so the field clears for the next one.
    LaunchedEffect(problem) { if (problem == SetupProblem.WrongCode) code = "" }
    val submit = { if (enabled && authenticatorCode(code) != null) { focus.clearFocus(); keyboard?.hide(); model.confirm(code) } }
    Column(Modifier.testTag("authenticator_setup"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(if (shown.replacing) R.string.authenticator_setup_replace_lead else R.string.authenticator_setup_lead))
        if (!over) {
            val squares = remember(shown.setup.uri) { qrSquares(shown.setup.uri) }
            if (squares != null) {
                QrCode(squares, stringResource(R.string.authenticator_qr), 232.dp, Modifier.align(Alignment.CenterHorizontally).testTag("authenticator_qr"))
                LanternTextButton(onClick = { keyShown = !keyShown }, Modifier.heightIn(min = 48.dp).testTag("authenticator_key_toggle")) {
                    Text(stringResource(if (keyShown) R.string.authenticator_key_hide else R.string.authenticator_key_show))
                }
            }
            if (keyShown || squares == null) KeyPanel(shown.setup.secret, stringResource(R.string.authenticator_key_account,
                session.user?.username.orEmpty(), installation), copied) { copied = copy(shown.setup.secret) }
            Text(stringResource(R.string.authenticator_setup_time), color = colors.textMuted, style = MaterialTheme.typography.bodySmall)
            if (problem != SetupProblem.Unknown) OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth().testTag("authenticator_code")
                .semantics { contentType = AuthenticatorCodeContentType }, label = { Text(stringResource(R.string.authenticator_code)) },
                enabled = !shown.busy, singleLine = true, isError = problem == SetupProblem.WrongCode,
                supportingText = if (problem == SetupProblem.WrongCode) { {
                    Text(stringResource(R.string.authenticator_code_wrong), Modifier.testTag("authenticator_code_wrong")
                        .semantics { liveRegion = LiveRegionMode.Polite })
                } } else null,
                keyboardOptions = AuthenticatorCodeKeyboard, keyboardActions = KeyboardActions(onDone = { submit() }), shape = MaterialTheme.shapes.medium)
        }
        if (!WindowInsets.isImeVisible) PinnedAction(hideWhileImeVisible = true) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (problem) {
                    SetupProblem.Expired -> InlineError(stringResource(R.string.authenticator_setup_expired))
                    SetupProblem.NotTurnedOn -> InlineError(stringResource(R.string.authenticator_not_turned_on))
                    SetupProblem.Unknown -> InlineError(stringResource(R.string.authenticator_setup_unknown))
                    is SetupProblem.Failed -> InlineError(accountError(problem.failure, refreshShown = false))
                    SetupProblem.WrongCode, null -> Unit
                }
                if (shown.busy) Row(Modifier.testTag("authenticator_busy").semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.two_step_working))
                }
                when {
                    over -> PrimaryButton(onClick = model::startAgain, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("authenticator_start_again")) { Text(stringResource(R.string.authenticator_start_again)) }
                    problem == SetupProblem.Unknown -> PrimaryButton(onClick = model::checkSetup, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("authenticator_check")) { Text(stringResource(R.string.password_check)) }
                    else -> PrimaryButton(onClick = submit, enabled = enabled && authenticatorCode(code) != null,
                        modifier = Modifier.fillMaxWidth().testTag("authenticator_turn_on")) { Text(stringResource(R.string.authenticator_turn_on)) }
                }
            }
        }
    }
    TwoStepProof(model, installation)
}

/** The setup key for typing or pasting into an authenticator app, in groups of four. */
@Composable
private fun KeyPanel(secret: String, account: String, copied: Boolean, onCopy: () -> Unit) {
    val spoken = stringResource(R.string.authenticator_key_spoken, secret.toList().joinToString(" "))
    Surface(Modifier.fillMaxWidth().testTag("authenticator_key_panel"), color = ChitChatTheme.colors.raised, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.authenticator_key_lead))
            Text(secret.chunked(4).joinToString(" "), Modifier.testTag("authenticator_key").clearAndSetSemantics { contentDescription = spoken },
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
            Text(account, color = ChitChatTheme.colors.textMuted)
            LanternOutlinedButton(onClick = onCopy, modifier = Modifier.heightIn(min = 48.dp).testTag("authenticator_key_copy")) {
                Text(stringResource(R.string.authenticator_key_copy))
            }
            if (copied) Text(stringResource(R.string.authenticator_key_copied), Modifier.testTag("authenticator_key_copied")
                .semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}
