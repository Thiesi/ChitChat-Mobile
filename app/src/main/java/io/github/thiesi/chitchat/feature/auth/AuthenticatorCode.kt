package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.session.SessionState

/**
 * #436 T2 (PL, autofill): the authenticator-app one-time-code hint, the value of androidx.autofill's
 * `HintConstants.AUTOFILL_HINT_2FA_APP_OTP` (that constant needs autofill 1.1; Compose 1.11.4 takes the string through its
 * public Android `ContentType(String)`). Never the SMS hint: these codes come from an app, not a message.
 */
internal const val AUTHENTICATOR_CODE_HINT = "2faAppOTPCode"

internal val AuthenticatorCodeContentType: ContentType = ContentType(AUTHENTICATOR_CODE_HINT)

/** The authenticator field's keyboard (PL h: unmasked, so no visual transformation): digits, no autocorrect, Done. */
internal val AuthenticatorCodeKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false,
    imeAction = ImeAction.Done)

/**
 * The switch between the authenticator and a recovery code (PL b): a Lantern text button (28dp corner, so a label
 * that wraps at 200% is never clipped, P-78 / #397) with a 48dp target. The caller clears
 * its field in [onClick]; nothing here moves focus or asks for the keyboard (#70).
 */
@Composable
internal fun MfaSwitch(toRecovery: Boolean, enabled: Boolean, onClick: () -> Unit) {
    LanternTextButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).testTag(if (toRecovery) "mfa_switch_recovery" else "mfa_switch_authenticator")) {
        Text(stringResource(if (toRecovery) R.string.mfa_use_recovery_instead else R.string.mfa_use_authenticator_instead))
    }
}

/**
 * The line for `503 totp_unavailable` (PL g), naming the installation. It ends with "Use a recovery code." only while
 * one can still be entered here, and with "Try again later." otherwise.
 */
internal fun totpUnavailableText(recoveryOffered: Boolean): Int =
    if (recoveryOffered) R.string.totp_unavailable_use_recovery else R.string.totp_unavailable_try_later

/** Whether the pending reset or sign-in can still take a recovery code (an unknown list keeps today's recovery form). */
internal fun SessionState.recoveryCodeOffered(): Boolean =
    reset.pending?.let { "recovery_code" in it.methods } ?: pendingMfa?.let { "recovery_code" in it.methods } ?: true
