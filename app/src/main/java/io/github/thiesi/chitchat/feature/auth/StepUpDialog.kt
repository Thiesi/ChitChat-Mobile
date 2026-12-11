package io.github.thiesi.chitchat.feature.auth

import androidx.compose.material3.MaterialTheme
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.thiesi.chitchat.core.network.isTotpUnavailable
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.passkeyProblem
import io.github.thiesi.chitchat.core.session.browserProblem
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError

/**
 * Reusable sensitive-action prompt; credentials stay inside its non-saveable input/request.
 *
 * #436 (PL b, f, g): with a usable authenticator (`totpUsable`) the authenticator code comes first, with "Use a recovery code
 * instead" while codes remain and the way back. [failure] lets the dialog show `503 totp_unavailable`'s own line, naming
 * [installation], and say why a step in the browser came to nothing; every other error is the caller's [errorMessage].
 *
 * A passkey confirms it in the phone's own window: the dialog's main action when there's no authenticator, beside the code
 * otherwise.
 *
 * A connected service confirms it in the person's browser instead: one button each, then the same waiting text as a
 * sign-in, under this dialog's title. Cancel works throughout.
 */
@Composable
internal fun StepUpDialog(title: String, methods: VerificationMethods, busy: Boolean, errorMessage: String?,
    onVerify: (String, io.github.thiesi.chitchat.core.account.StepUpProof) -> Unit, onCancel: () -> Unit,
    failure: io.github.thiesi.chitchat.core.network.ApiFailure? = null, installation: String = "") {
    var recoveryChosen by remember { mutableStateOf(false) }
    var secret by remember(methods.mfaEnabled, methods.hasPassword) { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { secret = "" }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val codesLeft = methods.recoveryCodesRemaining > 0
    val totpOffered = methods.mfaEnabled && methods.totpUsable
    val totp = totpOffered && !recoveryChosen
    val recovery = methods.mfaEnabled && recoveryChosen && codesLeft
    val browser = LocalBrowserConfirmation.current
    val providers = if (methods.mfaEnabled) emptyList() else methods.providers
    val passkey = methods.mfaEnabled && methods.passkeyUsable && browser == null
    val usePasskey = {
        secret = ""; focus.clearFocus(); keyboard?.hide()
        onVerify("passkey", io.github.thiesi.chitchat.core.account.StepUpProof.PASSKEY)
    }
    val canEnter = browser == null && (totp || recovery || (!methods.mfaEnabled && methods.hasPassword))
    val filled = if (totp || recovery) secret.isNotBlank() else secret.isNotEmpty()
    val submit = {
        if (canEnter && !busy && filled) {
            val entered = secret
            secret = ""; focus.clearFocus(); keyboard?.hide()
            onVerify(entered, when {
                totp -> io.github.thiesi.chitchat.core.account.StepUpProof.TOTP
                recovery -> io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE
                else -> io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD
            })
        }
    }
    // A form dialog (P-220 amendment): its own window above the keyboard, so Verify and Cancel never sit under it, and one
    // scrolling column when a short window leaves the body under 120dp (PL, TL; #326's landscape finding).
    // PL (2026-11-22): an outside tap does nothing in every phase, empty included. The dialog moves up as the keyboard
    // shows, so a tap meant for Verify could land beside it and discard a typed password or recovery code (#333's run
    // 45032291123). Cancel and Back still cancel.
    io.github.thiesi.chitchat.core.ui.FormDialog(onDismissRequest = onCancel, dismissOnOutsideTap = false,
        title = { Text(title) },
        modifier = Modifier.lanternDialogEdge(),
        bodyArrangement = Arrangement.spacedBy(16.dp),
        dismissButton = { LanternTextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { if (canEnter) LanternTextButton(onClick = submit, enabled = !busy && filled) {
            Text(stringResource(R.string.verify_and_continue))
        } else if (passkey) LanternTextButton(onClick = usePasskey, modifier = Modifier.testTag("step_up_passkey"), enabled = !busy) {
            Text(stringResource(R.string.passkey_use))
        } }) {
                if (browser != null) BrowserWaiting(browser, busy = false, onCancel = null)
                else if (methods.mfaEnabled) {
                    if (totp) Text(stringResource(R.string.step_up_totp_explanation))
                    else {
                        // PL f: the passkey line only when no authenticator is usable.
                        if (!totpOffered) Text(stringResource(if (passkey) R.string.step_up_passkey_explanation else R.string.step_up_passkey_unavailable))
                        Text(stringResource(R.string.recovery_remaining, methods.recoveryCodesRemaining))
                        if (codesLeft && !recoveryChosen) LanternTextButton(onClick = { recoveryChosen = true }) {
                            Text(stringResource(R.string.choose_emergency_recovery))
                        }
                        if (recovery) Text(stringResource(R.string.step_up_recovery_warning))
                    }
                } else if (methods.hasPassword) Text(stringResource(R.string.step_up_password_explanation))
                else Text(stringResource(if (providers.isEmpty()) R.string.step_up_provider_unavailable else R.string.step_up_provider_explanation))
                if (failure != null && failure.isTotpUnavailable())
                    InlineError(stringResource(totpUnavailableText(methods.mfaEnabled && codesLeft), installation))
                else if (browser == null) (failure?.passkeyProblem()?.let { stringResource(passkeyText(it)) } ?: failure?.browserProblem()?.let { stringResource(io.github.thiesi.chitchat.feature.account.browserStepText(it)) }
                    ?: errorMessage)?.let { InlineError(it) }
                // #391: the field's whole node and its floating label, for SHOW_ON_SCREEN's label rule.
                val showInputs = io.github.thiesi.chitchat.core.ui.LocalFormDialogCaret.current
                androidx.compose.runtime.DisposableEffect(showInputs) {
                    onDispose { showInputs?.publishShowField(null); showInputs?.publishFloatingLabel(null) }
                }
                if (canEnter) OutlinedTextField(secret, { secret = it }, Modifier
                    .onGloballyPositioned { showInputs?.publishShowField(it) }.fillMaxWidth().testTag("step_up_secret").semantics {
                    if (totp) contentType = AuthenticatorCodeContentType else if (!recovery) contentType = ContentType.Password
                }, label = { Text(stringResource(when {
                    totp -> R.string.authenticator_code
                    recovery -> R.string.recovery_code
                    else -> R.string.current_password
                }), Modifier.onGloballyPositioned { showInputs?.publishFloatingLabel(it) }) },
                    singleLine = true, enabled = !busy,
                    // PL h: the authenticator code is unmasked.
                    visualTransformation = if (totp) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = if (totp) AuthenticatorCodeKeyboard
                        else KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }), shape = MaterialTheme.shapes.medium)
                // PL b: a switch clears the field and leaves focus and the keyboard where they are (#70).
                if (totp && codesLeft) MfaSwitch(toRecovery = true, enabled = !busy) { secret = ""; recoveryChosen = true }
                if (recovery && totpOffered) MfaSwitch(toRecovery = false, enabled = !busy) { secret = ""; recoveryChosen = false }
                if (canEnter && passkey) PasskeyInstead(enabled = !busy, onClick = usePasskey)
                if (browser == null && providers.isNotEmpty()) ProviderButtons(providers, enabled = !busy) { provider ->
                    secret = ""; focus.clearFocus(); keyboard?.hide()
                    onVerify(provider, io.github.thiesi.chitchat.core.account.StepUpProof.PROVIDER)
                }
                if (busy) CircularProgressIndicator()
    }
}
