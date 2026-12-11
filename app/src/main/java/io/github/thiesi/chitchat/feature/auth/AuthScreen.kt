package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SESSION_REVOKED
import io.github.thiesi.chitchat.core.network.isTotpUnavailable
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.BrowserProblem
import io.github.thiesi.chitchat.core.session.browserProblem
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.ResetSupport
import io.github.thiesi.chitchat.core.account.passkeyProblem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(state: SessionState, model: AuthViewModel, onBack: (() -> Unit)? = null,
    onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)? = null,
    top: (@Composable () -> Unit)? = null) {
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.pauseRegistration() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.retryAtMillis, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { now = System.currentTimeMillis(); if (now < state.retryAtMillis) delay(1000) }
            while (now < state.retryAtMillis)
        }
    }
    val waiting = now < state.retryAtMillis
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Server prefill P1, E (PL): a link's offer sits at the top of the form's scroller.
        top?.invoke()
        // The reset form shows its own refusals beside its action or field (PL, O4b2).
        // Only on the form itself: the pending MFA step has no lines of its own, so its errors stay here (review, #294).
        // #426 B (PL): the registration form shows its own refusals on their field or above Create.
        state.error?.takeUnless { state.authFlow == AuthFlow.RESET && state.reset.pending == null && state.resetOwnsError() }
            ?.takeUnless { state.registrationOwnsError() }?.let { failure ->
            InlineError(if (failure.isTotpUnavailable()) stringResource(totpUnavailableText(state.recoveryCodeOffered()), installationOf(state))
                else when (failure.code) {
                // Rules acceptance at registration (play-readiness.md §1): the account wasn't created.
                "rules_version_outdated" -> stringResource(R.string.registration_rules_outdated, installationOf(state))
                "rules_acceptance_required" -> stringResource(R.string.registration_rules_required)
                else -> labelled(registrationTopLineText(failure, state) ?: authErrorText(failure, state.phase, state.refreshRequired))
            })
        }
        if (state.registrationMayHaveSucceeded) Text(stringResource(R.string.registration_unknown))
        // #445: register()'s own 429 shows its wait in the block above Create instead (registrationOwnsError).
        if (waiting && !(state.authFlow == AuthFlow.RESET && state.reset.pending == null) && !state.registrationOwnsError()) {
            val seconds = ((state.retryAtMillis - now + 999) / 1000).toInt()
            Text(pluralStringResource(R.plurals.retry_after, seconds, seconds))
        }
        if (state.storageWarning) {
            Text(stringResource(if (state.phase == SessionPhase.SIGNED_OUT || state.phase == SessionPhase.INVALIDATED)
                R.string.session_clear_warning else R.string.session_storage_warning), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = if (state.phase == SessionPhase.AUTHENTICATED) model::refresh else model::signOut) {
                Text(stringResource(R.string.retry_secure_storage))
            }
        }
        when (state.phase) {
            SessionPhase.NO_SERVER, SessionPhase.CONNECTING -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.checking_session))
            }
            SessionPhase.ANONYMOUS -> if (state.browser != null) BrowserWaiting(state.browser, state.busy, model::cancelBrowser) else {
                // The flow was chosen on Server found (O2a); each form has its own title.
                if (state.authFlow == AuthFlow.SIGN_IN) {
                    Text(stringResource(R.string.onboarding_sign_in_title), style = MaterialTheme.typography.titleLarge)
                    ResetCancelOutcome(state)
                    PasswordUnconfirmed(state)
                    if (state.browserInterrupted) io.github.thiesi.chitchat.core.ui.WarningNotice(stringResource(R.string.browser_interrupted_lead),
                        stringResource(R.string.browser_interrupted_body), Modifier.testTag("browser_interrupted"))
                }
                state.public?.lockdown?.takeIf { it.enabled }?.let {
                    Text(stringResource(R.string.maintenance_notice))
                    it.message?.takeIf(String::isNotBlank)?.let { message -> Text(message) }
                }
                if (state.refreshRequired) {
                    TextButton(onClick = model::refresh, enabled = !state.busy && !waiting) { Text(stringResource(R.string.refresh_session)) }
                }
                val enabled = !state.busy && !state.refreshRequired && !waiting
                if (state.authFlow == AuthFlow.REGISTER) {
                    if (state.public?.registrationEnabled == true) RegistrationForm(state, model, enabled && !state.public.lockdown.enabled, waiting, onPolicy)
                    else Text(stringResource(R.string.registration_disabled))
                }
                else if (state.authFlow == AuthFlow.RESET) ResetPassword(state, model, enabled, now)
                else {
                    if (state.authFlow == AuthFlow.RESTORE) {
                        Text(stringResource(R.string.restore_account), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.restoration_explanation))
                    }
                    PasswordForm(model, enabled, state.authFlow == AuthFlow.RESTORE,
                        forgot = if (state.authFlow == AuthFlow.SIGN_IN) { username -> ForgotPasswordRow(state, model, username) } else null)
                }
                if (state.authFlow != AuthFlow.RESET && state.pendingSignUp == null) {
                    if (state.public?.browserSignIn == true) ProviderButtons(state.public, enabled &&
                        !(state.authFlow == AuthFlow.REGISTER && state.public.lockdown.enabled)) { provider ->
                        model.continueWith(provider, restore = state.authFlow == AuthFlow.RESTORE)
                    }
                    else if (state.public?.providers?.isNotEmpty() == true) Text(stringResource(R.string.providers_unavailable))
                }
                // Flow selection moved to Server found; Back returns there (onboarding-restyle.md). The reset form has its
                // own Back to sign in.
                if (onBack != null && state.authFlow != AuthFlow.RESET) TextButton(onClick = onBack, enabled = !state.busy, modifier = Modifier.testTag("onboarding_back")) {
                    Text(stringResource(R.string.back))
                }
                // P-221: below every action on Sign in and Create account only (no other screen gains it).
                if (state.authFlow != AuthFlow.RESTORE && state.authFlow != AuthFlow.RESET)
                    io.github.thiesi.chitchat.core.ui.AccessibilityFeedbackLink(state.public?.accessibilityFeedback)
            }
            SessionPhase.PENDING_MFA -> {
                // #436 (PL b–f): the authenticator first when the pending sign-in offers it, with a switch to a recovery
                // code and back. Without it (or once it answered unavailable) this is today's recovery step unchanged.
                val pending = state.pendingMfa
                val totpOffered = pending?.totpOffered == true
                val recoveryOffered = state.recoveryCodeOffered()
                var recoveryChosen by rememberSaveable { mutableStateOf(false) }
                val authenticator = totpOffered && (!recoveryChosen || !recoveryOffered)
                // The server names "passkey" for every account, so with an authenticator app it's only an offer beside the
                // code. Without one, it's most likely what the person has.
                val passkeyOffered = pending?.passkeyOffered == true
                val passkeyFirst = passkeyOffered && !totpOffered && !(recoveryChosen && recoveryOffered)
                val ready = !state.busy && !waiting && !state.refreshRequired
                Text(stringResource(if (state.authFlow == AuthFlow.RESTORE) R.string.finish_restoration else R.string.finish_sign_in), style = MaterialTheme.typography.titleLarge)
                if (state.authFlow == AuthFlow.RESTORE) Text(stringResource(R.string.restoration_mfa_pending))
                Text(stringResource(when {
                    passkeyFirst -> R.string.mfa_passkey_explanation
                    authenticator -> R.string.mfa_totp_explanation
                    passkeyOffered -> R.string.mfa_recovery_only_explanation
                    else -> R.string.mfa_recovery_explanation
                }))
                if (state.refreshRequired) Text(stringResource(if (pending != null && "totp" in pending.methods)
                    R.string.mfa_restart_needed_totp else R.string.mfa_restart_needed))
                if (passkeyFirst) {
                    PrimaryButton(onClick = model::passkey, modifier = Modifier.testTag("mfa_passkey"), enabled = ready) {
                        Text(stringResource(R.string.passkey_use))
                    }
                    if (recoveryOffered) MfaSwitch(toRecovery = true, enabled = ready) { recoveryChosen = true }
                } else {
                    MfaCodeForm(model, ready, authenticator,
                        switchTo = when {
                            authenticator && recoveryOffered -> true
                            !authenticator && totpOffered -> false
                            else -> null
                        }, onSwitch = { recoveryChosen = authenticator })
                    if (passkeyOffered) PasskeyInstead(enabled = ready, onClick = model::passkey)
                }
                TextButton(onClick = model::signOut) { Text(stringResource(R.string.cancel_sign_in)) }
            }
            SessionPhase.AUTHENTICATED -> {
                Text(stringResource(R.string.signed_in_as, state.user?.username.orEmpty()), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.auth_preview_limit))
                if (state.accountRestored) Text(stringResource(R.string.account_restored))
                if (!state.storageWarning && !state.busy) Text(stringResource(R.string.session_retention))
                state.recoveryCodesRemaining?.let { Text(stringResource(R.string.recovery_remaining, it)) }
                if (state.refreshRequired) Text(stringResource(R.string.status_refresh_title)) // #426: beside Refresh session
                LanternOutlinedButton(onClick = model::refresh, enabled = !state.busy && !waiting) { Text(stringResource(R.string.refresh_session)) }
                LanternOutlinedButton(onClick = model::signOut) { Text(stringResource(R.string.sign_out)) }
            }
            SessionPhase.GUEST -> Unit // The visit's own screens are in the shell.
            SessionPhase.INVALIDATED -> {
                // Nothing is lost when only the server couldn't be asked: the saved sign-in is still here.
                Text(stringResource(if (state.serverUnreachable()) R.string.session_unreachable else R.string.session_not_available),
                    style = MaterialTheme.typography.titleLarge)
                // A deletion refused after the session ended for another reason (PL, D2): a caption under the title.
                io.github.thiesi.chitchat.feature.account.EndedRefusalCaption(state.closure)
                PasswordUnconfirmed(state)
                // #430 (PL): the caption's slot and style, after it when both show; no live region. Only while a retry
                // will really happen (the trigger's own predicate); an attempt leaves this page, so it shows no text then.
                if (state.retriesAutomatically()) Text(stringResource(R.string.session_retry_automatic),
                    Modifier.testTag("session_retry_automatic"), color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
                // A sign-in the server ended is already forgotten here, so the one thing left is signing in again.
                val ended = !state.storageWarning && state.error?.let { it.kind == FailureKind.EXPIRED || it.status == 401 } == true
                PrimaryButton(onClick = model::reconnect, enabled = !waiting) {
                    Text(stringResource(if (ended) R.string.back_to_sign_in else R.string.reconnect))
                }
                if (!ended) TextButton(onClick = model::signOut) { Text(stringResource(R.string.clear_local_session)) }
            }
            SessionPhase.SIGNED_OUT -> {
                Text(stringResource(if (state.storageWarning) R.string.sign_out_needs_attention else R.string.signed_out), style = MaterialTheme.typography.titleLarge)
                if (state.busy) Text(stringResource(R.string.confirming_logout))
                else if (state.logoutUnconfirmed && !state.storageWarning) Text(stringResource(R.string.logout_unconfirmed))
                PrimaryButton(onClick = model::reconnect, enabled = !state.busy && !state.storageWarning && !waiting) {
                    Text(stringResource(R.string.back_to_sign_in))
                }
            }
        }
        if (state.busy && state.phase != SessionPhase.SIGNED_OUT) CircularProgressIndicator()
    }
}

/** A password change whose answer was lost ended this sign-in: which password to try first. */
@Composable
private fun PasswordUnconfirmed(state: SessionState) {
    if (state.passwordUnconfirmed) io.github.thiesi.chitchat.core.ui.WarningNotice(stringResource(R.string.password_maybe_changed_lead),
        stringResource(R.string.password_maybe_changed_body), Modifier.testTag("password_maybe_changed"))
}

@Composable
private fun PasswordForm(model: AuthViewModel, enabled: Boolean, restore: Boolean,
    forgot: (@Composable (username: String) -> Unit)? = null) {
    var username by rememberSaveable { mutableStateOf("") }
    // Never put a password or recovery code in saved instance state or a ViewModel.
    var password by remember(restore) { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { password = "" }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val canSubmit = enabled && username.isNotBlank() && password.isNotEmpty()
    val submit = {
        if (canSubmit) {
            val entered = password
            password = ""
            focus.clearFocus(); keyboard?.hide()
            model.signIn(username, entered, restore)
        }
    }
    OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth().testTag("sign_in_username").semantics { contentType = ContentType.Username },
        label = { Text(stringResource(R.string.username)) }, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next), shape = MaterialTheme.shapes.medium)
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().testTag("sign_in_password").semantics { contentType = ContentType.Password },
        label = { Text(stringResource(R.string.password)) }, enabled = enabled, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }, onDone = { submit() }), shape = MaterialTheme.shapes.medium)
    // In the scroller after the password field, before Back and the P-221 footer (PL, O4b2); the pinned block is unchanged.
    forgot?.invoke(username)
    // Pinned above the keyboard, outside the scroller (#275, PL): it stays visible while typing.
    io.github.thiesi.chitchat.core.ui.PinnedAction {
        PrimaryButton(onClick = submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth().testTag("sign_in_submit")) {
            Text(stringResource(if (restore) R.string.restore_and_sign_in else R.string.sign_in))
        }
    }
}

/**
 * Step 4a's reset entry (PL, O4b2; #298). At most one completed discovery per runtime per visit ([ResetDiscoveryVisit]):
 * the visit asks while it can, so an ask the repository dropped while the session was busy is asked again once it
 * settles. While nothing is known, an empty 48dp row keeps the layout still; then the Forgot password? button or the
 * static line. A quiet change: no semantics on the empty row and no live region.
 *
 * #438: a check that failed (anything but a 404) says nothing about the server, so the button shows too and its tap
 * checks again: a supported server opens the reset form, another failure adds one announced line.
 */
@Composable
private fun ForgotPasswordRow(state: SessionState, model: AuthViewModel, username: String) {
    var visit by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<ResetDiscoveryVisit, ArrayList<String>>(
        save = { ResetDiscoveryVisit.save(it) }, restore = { ResetDiscoveryVisit.restore(it) })) { mutableStateOf(ResetDiscoveryVisit()) }
    androidx.compose.runtime.LaunchedEffect(state.generation, state.server, state.phase, state.busy, state.reset.support) {
        visit = visit.observe(state)
        if (visit.shouldAsk(state)) {
            visit = visit.asked(state) // Before the call: a fixture may answer synchronously.
            model.discoverPasswordReset()
        }
    }
    val observed = Modifier.semantics { this[ResetVisitState] = visit.scalars() }
    val scope = rememberCoroutineScope() // Leaving the form drops a running tap: nothing opens behind the person's back.
    var rechecking by remember { mutableStateOf(false) }
    var checkFailed by remember(state.generation) { mutableStateOf(false) }
    if (rechecking || state.reset.support == ResetSupport.UNAVAILABLE) Column {
        TextButton(onClick = {
            rechecking = true; checkFailed = false
            scope.launch {
                try { model.discoverPasswordReset().join() } finally { rechecking = false }
                when (model.state.value.reset.support) {
                    ResetSupport.SUPPORTED -> model.startReset(username)
                    ResetSupport.UNAVAILABLE -> checkFailed = true
                    else -> Unit
                }
            }
        }, enabled = !state.busy && !rechecking, modifier = Modifier.heightIn(min = 48.dp).testTag("forgot_password").then(observed)) {
            Text(stringResource(R.string.forgot_password))
        }
        if (checkFailed) Text(stringResource(R.string.forgot_password_check_failed),
            Modifier.testTag("forgot_password_check_failed").semantics { liveRegion = LiveRegionMode.Polite },
            color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
    } else when (state.reset.support) {
        io.github.thiesi.chitchat.core.session.ResetSupport.SUPPORTED -> TextButton(onClick = { model.startReset(username) },
            enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("forgot_password").then(observed)) {
            Text(stringResource(R.string.forgot_password))
        }
        io.github.thiesi.chitchat.core.session.ResetSupport.UNSUPPORTED -> androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).then(observed), contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
            Text(stringResource(R.string.forgot_password_static), Modifier.testTag("forgot_password_static"),
                color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
        }
        else -> androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().height(48.dp).testTag("forgot_password_pending").then(observed))
    }
}

/**
 * A cancelled reset back on step 4a (PL, O4b2): "Nothing changed" as a muted caption under the title, announced once;
 * an uncertain cancel as the level-2 block. Both end on the next sign-in attempt or on leaving step 4a.
 */
@Composable
private fun ResetCancelOutcome(state: SessionState) {
    when (state.reset.outcome) {
        io.github.thiesi.chitchat.core.session.ResetOutcome.CANCELLED -> Text(stringResource(R.string.reset_cancelled),
            Modifier.testTag("reset_cancelled").semantics { liveRegion = LiveRegionMode.Polite },
            color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
        io.github.thiesi.chitchat.core.session.ResetOutcome.CANCEL_UNCERTAIN -> io.github.thiesi.chitchat.core.ui.WarningNotice(
            stringResource(R.string.reset_cancel_unknown_lead), stringResource(R.string.reset_cancel_unknown_body),
            Modifier.testTag("reset_cancel_unknown"))
        else -> Unit
    }
}

/**
 * The pending sign-in's code: a recovery code (today's form) or, with [authenticator], the authenticator code (PL c, h:
 * "Authenticator code", unmasked, digits, the 2FA-app autofill hint). One field in both views, so a switch keeps focus
 * where it is; the code stays in composition memory only and clears on submit, on a switch and on ON_STOP. [switchTo]
 * is true for "Use a recovery code instead", false for the way back, null for no switch.
 */
@Composable
private fun MfaCodeForm(model: AuthViewModel, enabled: Boolean, authenticator: Boolean, switchTo: Boolean?, onSwitch: () -> Unit) {
    var code by remember { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { code = "" }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val canSubmit = enabled && code.isNotBlank()
    val submit = {
        if (canSubmit) {
            val entered = code
            code = ""
            focus.clearFocus(); keyboard?.hide()
            if (authenticator) model.totp(entered) else model.recovery(entered)
        }
    }
    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth().testTag("mfa_code")
        .then(if (authenticator) Modifier.semantics { contentType = AuthenticatorCodeContentType } else Modifier), label = { Text(stringResource(if (authenticator) R.string.authenticator_code else R.string.recovery_code)) },
        enabled = enabled, singleLine = true,
        visualTransformation = if (authenticator) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = if (authenticator) AuthenticatorCodeKeyboard
            else KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }), shape = MaterialTheme.shapes.medium)
    PrimaryButton(onClick = submit, modifier = Modifier.testTag("mfa_submit"), enabled = canSubmit) {
        Text(stringResource(if (authenticator) R.string.mfa_totp_continue else R.string.use_recovery_code))
    }
    switchTo?.let { toRecovery -> MfaSwitch(toRecovery, enabled) { code = ""; onSwitch() } }
}

/** account_closure_pending names the Restore a closed account button from its own resource, so they always match (PL, D2). */
@Composable
private fun labelled(id: Int): String =
    if (id == R.string.account_closure_pending) stringResource(id, stringResource(R.string.onboarding_restore)) else stringResource(id)

/**
 * #426 B (TL, PL): "Your account wasn't created…" comes only from register()'s own refusal, which the form shows on its
 * field or in the block. On the registration form's top line, any other `registration_*` code (a preparation failure,
 * register() with a 401 or 5xx carrying one, an older or newer server's code) gets neutral copy, chosen from the state
 * the form renders in the same composition: with the Refresh anti-bot check row (IDLE, FAILED) the line names it,
 * otherwise (PREPARING, READY) it names Create without promising it's there now. Null leaves [authErrorText]'s mapping.
 */
/**
 * #445, #476: a server wait in #323's words (`waitWords`) from the stored [deadlineMillis], computed once per [key] (the
 * refusal) and deadline, so a line never ticks with the screen's 1 s ticker; a recreation computes it again from the same
 * deadline. Callers show it only for the server's own positive wait.
 */
@Composable
internal fun frozenWaitWords(key: Any?, deadlineMillis: Long): String {
    val remaining = remember(key, deadlineMillis) { deadlineMillis - System.currentTimeMillis() }
    return io.github.thiesi.chitchat.core.ui.waitWords(remaining)
}

internal fun registrationTopLineText(failure: ApiFailure, state: SessionState): Int? {
    if (state.phase != SessionPhase.ANONYMOUS || state.authFlow != AuthFlow.REGISTER) return null
    if (state.registrationRefusalPlace() != null || failure.kind != FailureKind.HTTP) return null
    val code = failure.code ?: return null
    if (!code.startsWith("registration_") || code == "registration_disabled" || failure.status == 429 ||
        failure.status == 503) return null
    return when (state.registration) {
        RegistrationPreparation.IDLE, RegistrationPreparation.FAILED -> R.string.registration_check_timeout
        else -> R.string.registration_check_resubmit
    }
}

/**
 * The top error line's text. #426 (PL): a line that names Refresh session only where that button is on screen, which is
 * AUTHENTICATED, and ANONYMOUS only while a refresh is needed (AuthScreen shows the button only then). Elsewhere (the MFA step, whose action is "Cancel this attempt",
 * an ended session's Reconnect, a guest visit) the line states what's true and names no control.
 */
internal fun authErrorText(failure: ApiFailure, phase: SessionPhase, refreshRequired: Boolean): Int {
    val refreshShown = phase == SessionPhase.AUTHENTICATED || (phase == SessionPhase.ANONYMOUS && refreshRequired)
    return when {
    failure.kind == FailureKind.STORAGE -> R.string.secure_storage_unavailable
    failure.passkeyProblem() != null -> passkeyText(failure.passkeyProblem()!!)
    failure.browserProblem() != null -> when (failure.browserProblem()!!) {
        BrowserProblem.TOO_LATE -> R.string.browser_too_late
        BrowserProblem.START_AGAIN -> R.string.browser_start_again
        BrowserProblem.NOT_HERE -> R.string.browser_not_here
        BrowserProblem.SOMEONE_ELSES -> R.string.browser_someone_elses
    }
    failure.kind == FailureKind.TLS -> R.string.tls_error
    failure.kind == FailureKind.REDIRECT -> R.string.redirect_error
    failure.kind == FailureKind.INCOMPATIBLE -> R.string.incompatible_server
    failure.code == SESSION_REVOKED -> R.string.session_revoked
    failure.kind == FailureKind.EXPIRED -> R.string.session_expired
    // #426: a dropped sign-in, registration or reset still needs a refresh first (those rotate the session); a dropped
    // session read or anti-bot check doesn't.
    failure.kind == FailureKind.NETWORK || failure.kind == FailureKind.TIMEOUT -> when {
        !refreshRequired -> R.string.network_error
        refreshShown -> R.string.network_error_refresh
        else -> R.string.network_error_unconfirmed
    }
    failure.status == 429 -> R.string.rate_limited
    failure.status == 503 -> R.string.server_unavailable
    failure.code == "invalid_credentials" -> R.string.invalid_credentials
    failure.code == "invalid_recovery_code" -> R.string.invalid_recovery_code
    failure.code == "invalid_totp" -> R.string.invalid_totp // #436 (account-security.md)
    failure.needsSessionRefresh() -> if (refreshShown) R.string.session_refresh_needed else R.string.session_refresh_needed_short
    failure.code == "account_banned" -> R.string.account_banned
    failure.code == "mfa_enrollment_required" -> R.string.mfa_setup_required
    failure.code == "account_closure_pending" -> R.string.account_closure_pending
    failure.code == "account_closed" || failure.code == "account_restoration_expired" -> R.string.account_cannot_restore
    failure.code == "account_not_pending" -> R.string.account_not_pending
    failure.code == "registration_disabled" -> R.string.registration_disabled
    failure.code == "username_taken" -> R.string.username_taken
    failure.code == "invalid_username" -> R.string.username_policy
    failure.code == "weak_password" -> R.string.password_policy
    failure.code == "invalid_birth_date" -> R.string.invalid_birth_date
    failure.code == "registration_too_fast" -> R.string.registration_too_fast
    failure.code == "registration_challenge_timeout" -> R.string.registration_check_timeout // #426 B (PL)
    failure.code?.startsWith("registration_") == true -> R.string.registration_check_failed
    failure.status == 401 -> R.string.session_expired
    else -> R.string.request_rejected
    }
}

/** The installation's name, or its host with break points (as on Server found). */
internal fun installationOf(state: SessionState): String = state.installationName
    ?: io.github.thiesi.chitchat.app.breakableHost(state.server?.value?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty())
