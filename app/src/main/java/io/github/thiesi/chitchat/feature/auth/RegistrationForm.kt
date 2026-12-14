package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.isImeVisible

import androidx.compose.foundation.layout.WindowInsets

import kotlinx.coroutines.launch

import androidx.compose.ui.semantics.contentDescription

import androidx.compose.ui.semantics.LiveRegionMode

import androidx.compose.ui.semantics.liveRegion

import androidx.compose.runtime.key

import androidx.compose.foundation.layout.size

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.relocation.bringIntoViewRequester


import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.layout.onSizeChanged

import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.ui.ZeroFootprintStrip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RegistrationForm(state: SessionState, model: AuthViewModel, enabled: Boolean, waiting: Boolean,
    onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)? = null) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var birthDate by remember { mutableStateOf<LocalDate?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        password = ""; confirmation = ""; birthDate = null; pickerOpen = false
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Another service confirmed this person (browser-sign-in.md): the account gets no password, only a username.
    val provider = state.pendingSignUp
    val problem = if (provider != null) usernameProblem(username) else registrationProblem(username, password, confirmation)
    val ready = enabled && state.registration == RegistrationPreparation.READY
    // #445 (TL, PL): after register()'s own 429, one fresh check (a challenge GET and the local solve, never register())
    // once the server's wait ends. [waiting] comes from the screen's composition-bound ticker, which runs only while
    // STARTED, so nothing runs in the background; on return after the deadline this prepares exactly once. Preparing
    // clears the refusal, so the effect can't fire again for it. No other path prepares here.
    val ownRateLimit = state.error.let { it != null && it === state.registrationRefusal && it.status == 429 }
    LaunchedEffect(ownRateLimit, state.registration, state.busy, waiting, state.refreshRequired) {
        if (ownRateLimit && state.registration == RegistrationPreparation.IDLE && !state.busy && !waiting && !state.refreshRequired)
            model.prepareRegistration()
    }
    // #426 B (PL): a refusal of this form shows on its field or first in the block above Create. Keyed on the attempt
    // (one per Create tap), so an edit clears only that tap's field line, and rotation neither re-shows a cleared line
    // nor counts the tap again (the carrier's trailing space comes from the attempt's parity, not a local counter).
    val place = state.registrationRefusalPlace()
    var cleared by rememberSaveable(state.registrationAttempt) { mutableStateOf(false) }
    val shown = place?.takeUnless { cleared && it != RefusalPlace.BLOCK }
    val refusal = shown?.let { refusalText(state) }
    val parity = state.registrationAttempt % 2 == 1L
    fun lineAt(at: RefusalPlace) = refusal?.takeIf { shown == at }
    fun clearAt(at: RefusalPlace) { if (place == at) cleared = true }
    val usernameView = remember { BringIntoViewRequester() }
    val passwordView = remember { BringIntoViewRequester() }
    val birthDateView = remember { BringIntoViewRequester() }
    var brought by rememberSaveable(state.registrationAttempt) { mutableStateOf(false) }
    // Each field's Column and line, as laid out (not state): the bring's target is chosen from their sizes at the bring.
    val laidOut = remember { RefusalPlace.entries.associateWith { FieldLayout() } }
    val pinned = io.github.thiesi.chitchat.core.ui.LocalPinnedActions.current
    LaunchedEffect(shown, state.registrationAttempt) {
        // Once per refused tap: the field and its line come into view (PL's D). Never a focus or keyboard request.
        val view = when (shown) {
            RefusalPlace.USERNAME -> usernameView
            RefusalPlace.PASSWORD -> passwordView
            RefusalPlace.BIRTH_DATE -> birthDateView
            RefusalPlace.BLOCK, null -> null
        }
        if (view != null && !brought) {
            brought = true
            view.bringIntoView(laidOut.getValue(shown!!).bringRect(pinned?.frame))
        }
    }
    fun column(at: RefusalPlace) = Modifier.onGloballyPositioned { laidOut.getValue(at).column = it }
    fun line(at: RefusalPlace) = Modifier.onGloballyPositioned { laidOut.getValue(at).line = it }
    val submit = {
        attempted = true
        if (ready && problem == null) {
            val entered = password
            val date = birthDate?.toString()
            password = ""; confirmation = ""; attempted = false
            focus.clearFocus(); keyboard?.hide()
            model.register(username, entered, date)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.create_account_title), style = MaterialTheme.typography.titleLarge)
        if (provider != null) {
            Text(stringResource(R.string.provider_sign_up_lead, provider.label), Modifier.testTag("provider_sign_up_lead"))
            Text(stringResource(R.string.provider_sign_up_existing), color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
        }
        Text(stringResource(R.string.registration_policy))
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(usernameView).then(column(RefusalPlace.USERNAME))) {
            OutlinedTextField(username, { username = it; clearAt(RefusalPlace.USERNAME) }, Modifier.fillMaxWidth()
                .testTag("registration_username").semantics { contentType = ContentType.NewUsername },
                label = { Text(stringResource(R.string.username)) }, enabled = enabled, singleLine = true,
                isError = (attempted && problem == RegistrationProblem.USERNAME) || lineAt(RefusalPlace.USERNAME) != null,
                supportingText = { Text(stringResource(R.string.username_policy)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false,
                    imeAction = if (provider != null) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); keyboard?.hide() }), shape = MaterialTheme.shapes.medium)
            RefusalLine(lineAt(RefusalPlace.USERNAME), parity, "registration_username_refusal", line(RefusalPlace.USERNAME))
        }
        if (provider == null) {
            Column(Modifier.fillMaxWidth().bringIntoViewRequester(passwordView).then(column(RefusalPlace.PASSWORD))) {
                OutlinedTextField(password, { password = it; clearAt(RefusalPlace.PASSWORD) }, Modifier.fillMaxWidth()
                    .testTag("registration_password").semantics { contentType = ContentType.NewPassword },
                    label = { Text(stringResource(R.string.password)) }, enabled = enabled, singleLine = true,
                    isError = (attempted && problem == RegistrationProblem.PASSWORD) || lineAt(RefusalPlace.PASSWORD) != null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Next), shape = MaterialTheme.shapes.medium)
                RefusalLine(lineAt(RefusalPlace.PASSWORD), parity, "registration_password_refusal", line(RefusalPlace.PASSWORD))
            }
            OutlinedTextField(confirmation, { confirmation = it }, Modifier.fillMaxWidth().testTag("registration_confirmation"),
                label = { Text(stringResource(R.string.confirm_password)) }, enabled = enabled, singleLine = true,
                isError = attempted && problem == RegistrationProblem.CONFIRMATION,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); keyboard?.hide() }), shape = MaterialTheme.shapes.medium)
        }
        if (attempted && problem != null) InlineError(stringResource(when (problem) {
            RegistrationProblem.USERNAME -> R.string.username_policy
            RegistrationProblem.PASSWORD -> R.string.password_policy
            RegistrationProblem.CONFIRMATION -> R.string.password_mismatch
        }))
        Text(stringResource(R.string.birth_date_explanation))
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(birthDateView).then(column(RefusalPlace.BIRTH_DATE))) {
            LanternOutlinedButton(onClick = { focus.clearFocus(); keyboard?.hide(); pickerOpen = true }, enabled = enabled) {
                Text(birthDate?.let { stringResource(R.string.selected_birth_date, it.toString()) } ?: stringResource(R.string.add_birth_date))
            }
            RefusalLine(lineAt(RefusalPlace.BIRTH_DATE), parity, "registration_birth_date_refusal", line(RefusalPlace.BIRTH_DATE))
        }
        if (birthDate != null) TextButton(onClick = { birthDate = null; clearAt(RefusalPlace.BIRTH_DATE) }, enabled = enabled) {
            Text(stringResource(R.string.remove_birth_date))
        }
        when (state.registration) {
            RegistrationPreparation.PREPARING -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.preparing_registration))
            }
            RegistrationPreparation.READY -> Text(stringResource(R.string.registration_ready))
            RegistrationPreparation.IDLE, RegistrationPreparation.FAILED -> TextButton(onClick = model::prepareRegistration, enabled = enabled) {
                Text(stringResource(R.string.refresh_registration_check))
            }
        }
        CreateBlock(state, onPolicy, enabled = ready, submit = submit, refusal = lineAt(RefusalPlace.BLOCK), parity = parity)
    }
    if (pickerOpen) {
        val today = remember { LocalDate.now(ZoneOffset.UTC) }
        val latest = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        // Birth date, including the picker's internal selection, stays out of saved-instance state.
        val picker = remember { DatePickerState(
            locale = Locale.getDefault(),
            initialSelectedDateMillis = birthDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
            yearRange = (today.year - 120)..today.year,
            initialDisplayMode = DisplayMode.Input,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= latest
            },
        ) }
        DatePickerDialog(onDismissRequest = { pickerOpen = false }, confirmButton = {
            TextButton(onClick = {
                birthDate = picker.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                pickerOpen = false
                clearAt(RefusalPlace.BIRTH_DATE)
            }, enabled = picker.selectedDateMillis != null) { Text(stringResource(R.string.use_birth_date)) }
        }, dismissButton = { TextButton(onClick = { pickerOpen = false }) { Text(stringResource(android.R.string.cancel)) } }) {
            // Date-input children can be saveable internally even when the outer state is not.
            CompositionLocalProvider(LocalSaveableStateRegistry provides null) { DatePicker(picker) }
        }
    }
}

/**
 * Above Create my account while the server publishes rules or terms (play-readiness.md §1, #429): one full sentence per
 * published combination ([ConsentCase], PL 1a), e.g. "By creating an account, you agree to {installation}'s rules and
 * acknowledge its privacy policy". The linked words open the document; their ranges come from the sentence's argument
 * positions (PL 1d). Registration still sends only the rendered rules version (O3b1); terms send nothing.
 */
@Composable
private fun RulesConsent(consent: ConsentText,
    onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)?,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}) {
    val linkStyle = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(
        color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.steward,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
    val text = androidx.compose.ui.text.buildAnnotatedString {
        append(consent.sentence.text)
        if (onPolicy != null) consent.sentence.links.forEach { link ->
            addLink(androidx.compose.ui.text.LinkAnnotation.Clickable(consentLinkTag(link.name), linkStyle) { onPolicy(link.name) },
                link.start, link.end)
        }
    }
    Text(text, androidx.compose.ui.Modifier.testTag("registration_rules_consent"),
        color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted, onTextLayout = onTextLayout)
}

private fun consentLinkTag(name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName) = when (name) {
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.RULES -> "registration_rules_link"
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.TERMS -> "registration_terms_link"
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.PRIVACY -> "registration_privacy_link"
}

/** The consent line's case and composed sentence, from one place (RulesConsent and #390's review key). */
private class ConsentText(val case: ConsentCase, val sentence: ConsentSentence)

/** Null when no line shows: neither rules nor terms are published (PL 1b). */
@Composable
private fun consentText(state: SessionState): ConsentText? {
    val case = consentCase(state.public?.policies) ?: return null
    val installation = installationOf(state)
    val phrases = case.links.mapIndexed { index, name ->
        name to when (name) {
            io.github.thiesi.chitchat.core.policies.PolicyDocumentName.RULES -> stringResource(R.string.registration_rules_link, installation)
            // "{installation}'s terms of service" when it's the first link, "terms of service" after the rules (PL 1a).
            io.github.thiesi.chitchat.core.policies.PolicyDocumentName.TERMS ->
                if (index == 0) stringResource(R.string.registration_terms_link_first, installation)
                else stringResource(R.string.registration_terms_link)
            io.github.thiesi.chitchat.core.policies.PolicyDocumentName.PRIVACY -> stringResource(R.string.registration_privacy_link)
        }
    }
    // The template itself (no arguments), filled by position so each link's range is known.
    return ConsentText(case, consentSentence(stringResource(case.sentence), phrases))
}

/** #390: where the consent line is laid out (its coordinates and its first text line's bottom), read at a tap. Not state. */
private class ConsentPlace {
    var line: androidx.compose.ui.layout.LayoutCoordinates? = null
    var firstLineBottom = 0f
}

/**
 * The consent line and Create my account as one block (#275; PL and TL): the line is visible whenever Create can be
 * tapped.
 * - **Keyboard hidden:** pinned above the bottom, outside the scroller.
 * - **Keyboard up:** absent entirely, so there's no Create while typing. The last field's Done hides the keyboard and
 *   brings the block back. A hardware keyboard never shows the IME, so the block stays.
 * - **Very short windows:** when the block would take more than half the height, it sits in flow at the end of the
 *   scroller. A tap on Create while any part of the line is off screen only brings the block into view and announces
 *   why (announced only, no visible text); it doesn't submit.
 * - **The line taller than it can be shown with Create (#390, owner's rule):** see [consentTap]. The first tap brings the
 *   line's top into view, announces and marks it reviewed for this visit; a later tap submits.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CreateBlock(state: SessionState, onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)?,
    enabled: Boolean, submit: () -> Unit, refusal: String?, parity: Boolean) {
    if (WindowInsets.isImeVisible) return
    val slot = io.github.thiesi.chitchat.core.ui.LocalPinnedActions.current
    var pinnedHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val inFlow = slot != null && slot.availableHeight > 0 && pinnedHeight * 2 > slot.availableHeight
    if (slot == null || inFlow) InFlowCreateBlock(state, onPolicy, enabled, submit, slot, refusal, parity)
    else io.github.thiesi.chitchat.core.ui.PinnedAction(hideWhileImeVisible = true) {
        Column(Modifier.fillMaxWidth().onSizeChanged { pinnedHeight = it.height }.testTag("registration_create_block"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val consent = consentText(state)
            if (consent != null) Column(Modifier.fillMaxWidth()) {
                BlockRefusalLine(refusal, parity)
                RulesConsent(consent, onPolicy)
            }
            Column(Modifier.fillMaxWidth()) {
                if (consent == null) BlockRefusalLine(refusal, parity)
                PrimaryButton(onClick = submit, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("registration_submit")) {
                    Text(stringResource(R.string.onboarding_create_account))
                }
            }
        }
    }
}

/** A refusable field's Column and its line as last laid out (layout coordinates; not state). */
private class FieldLayout {
    var column: androidx.compose.ui.layout.LayoutCoordinates? = null
    var line: androidx.compose.ui.layout.LayoutCoordinates? = null

    /** The bring's rect in the Column's coordinates from their sizes now and the scroller's [frame]; null brings the Column. */
    fun bringRect(frame: androidx.compose.ui.layout.LayoutCoordinates?): androidx.compose.ui.geometry.Rect? {
        val box = column?.takeIf { it.isAttached } ?: return null
        val drawn = line?.takeIf { it.isAttached } ?: return null
        val viewport = frame?.takeIf { it.isAttached } ?: return null
        return refusalBringRect(box.size.width.toFloat(), box.size.height.toFloat(),
            box.localPositionOf(drawn, androidx.compose.ui.geometry.Offset.Zero).y, drawn.size.height.toFloat(),
            viewport.size.height.toFloat())
    }
}

/**
 * #426 B, the PL's D: where one bring puts a refused field and its line, in the field Column's coordinates. Null brings
 * the whole Column: it fits the viewport, so the field and its line are whole. Otherwise a rect exactly the viewport's
 * height, which the default bring-into-view spec can place only one way, edge to edge: ending at the Column's bottom
 * (the line's), so the line is whole at the viewport's bottom with as much of the field as fits above it; or, when the
 * line alone is taller than the viewport, starting at the line's top, so the start of the sentence shows. A nearer-edge
 * rule (the default for a taller child) would otherwise depend on where the scroll started.
 */
internal fun refusalBringRect(width: Float, columnHeight: Float, lineTop: Float, lineHeight: Float, viewport: Float):
    androidx.compose.ui.geometry.Rect? = when {
    viewport <= 0f || columnHeight <= viewport -> null
    lineHeight <= viewport -> androidx.compose.ui.geometry.Rect(0f, columnHeight - viewport, width, columnHeight)
    else -> androidx.compose.ui.geometry.Rect(0f, lineTop, width, lineTop + viewport)
}

/** #426 B: where Create shows a refusal of this form, or null when the screen's top line shows it. */
internal enum class RefusalPlace { USERNAME, PASSWORD, BIRTH_DATE, BLOCK }

/**
 * #426 B (PL, TL): only a refusal register() published ([SessionState.registrationRefusal]) has a place here: under its field (username_taken and invalid_username on Username,
 * weak_password on Password, invalid_birth_date on Birth date) or first in the block above Create (every other server
 * answer refusing the form: the anti-bot check's codes, the rules codes, other 4xx, and #445's 429: register.php's
 * limiter runs before the check and the account, so the account wasn't created and its wait shows in the block, with no
 * top countdown). Null, so the screen's top line keeps it: any failure from preparing a check (a 429 there included);
 * outside the registration form; transport and session states (no status, or a needed refresh); 401; 503 (uncertain, its
 * countdown at the top); 5xx; registration_disabled (the form itself changes).
 */
internal fun SessionState.registrationRefusalPlace(): RefusalPlace? {
    val failure = error ?: return null
    // Only register()'s own refusal (TL, PL): a failure from preparing a check is a different object and stays on top.
    if (failure !== registrationRefusal) return null
    if (phase != SessionPhase.ANONYMOUS || authFlow != AuthFlow.REGISTER || failure.kind != FailureKind.HTTP) return null
    val status = failure.status ?: return null
    return when {
        failure.needsSessionRefresh() || failure.code == "registration_disabled" -> null
        // The solver's timeout comes only from preparing a check, never from a submit (PL: top line, its own string).
        failure.code == "registration_challenge_timeout" -> null
        status == 401 || status >= 500 -> null
        status == 429 -> RefusalPlace.BLOCK
        failure.code == "username_taken" || failure.code == "invalid_username" -> RefusalPlace.USERNAME
        failure.code == "weak_password" -> RefusalPlace.PASSWORD
        failure.code == "invalid_birth_date" -> RefusalPlace.BIRTH_DATE
        status in 400..499 -> RefusalPlace.BLOCK
        else -> null
    }
}

/** True when the registration form shows the current error itself, so the screen's top line doesn't. */
internal fun SessionState.registrationOwnsError(): Boolean = registrationRefusalPlace() != null

@Composable
private fun refusalText(state: SessionState): String {
    val failure = state.error ?: return ""
    if (failure.status == 429) return rateWaitText(state, failure)
    return when (failure.code) {
        "username_taken" -> stringResource(R.string.username_taken)
        "invalid_username" -> stringResource(R.string.username_refused)
        "weak_password" -> stringResource(R.string.password_refused)
        "invalid_birth_date" -> stringResource(R.string.invalid_birth_date)
        // Rules acceptance at registration (play-readiness.md §1): the account wasn't created.
        "rules_version_outdated" -> stringResource(R.string.registration_rules_outdated, installationOf(state))
        "rules_acceptance_required" -> stringResource(R.string.registration_rules_required)
        else -> stringResource(authErrorText(failure, state.phase, state.refreshRequired))
    }
}

/**
 * #445 (PL): register()'s own 429. A server wait reads in #323's words, computed from the stored deadline when the line
 * is first drawn for this refusal and deadline, so it never ticks (a recreation computes it again from the same
 * deadline). With no server wait (the app's 30 s default) it's the unknown form. The line goes when the fresh check
 * after the wait starts, which clears the refusal.
 */
@Composable
private fun rateWaitText(state: SessionState, failure: io.github.thiesi.chitchat.core.network.ApiFailure): String =
    if (failure.retryAfterSeconds == null) stringResource(R.string.registration_rate_wait_unknown)
    else stringResource(R.string.registration_rate_wait, frozenWaitWords(failure, state.retryAtMillis))

/**
 * #426 B (PL; the #323b2 carrier): one persistent node per place, always composed with the form. While its refusal is
 * current it draws the line and is a polite live region whose description is the line, with one trailing space flipped
 * per refused tap ([parity]), so each tap is one change on an existing node: one announcement, even for the same text
 * twice. Otherwise it lays out at zero height with no description (no swipe stop), and clearing it is silent.
 */
@Composable
private fun RefusalLine(text: String?, parity: Boolean, tag: String, modifier: Modifier = Modifier, block: Boolean = false) {
    val spoken = text?.let { if (parity) "$it " else it }
    // A field's line: bodySmall, 16dp in, 4dp below the field (PL). The block's: body text, the block's 12dp gap below it.
    val drawn = if (block) Modifier.padding(bottom = 12.dp) else Modifier.padding(start = 16.dp, top = 4.dp)
    val style = if (block) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall
    Text(text.orEmpty(), modifier.fillMaxWidth().then(if (text != null) drawn else ZeroFootprintStrip).clearAndSetSemantics {
        if (spoken != null) contentDescription = spoken
        liveRegion = LiveRegionMode.Polite
        testTag = tag
    }, color = MaterialTheme.colorScheme.error, style = style)
}

/** The block's line: first in the block, the block's 12dp gap below it only while it's drawn. */
@Composable
private fun BlockRefusalLine(text: String?, parity: Boolean) =
    RefusalLine(text, parity, "registration_block_refusal", block = true)

@Composable
private fun InFlowCreateBlock(state: SessionState, onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)?,
    enabled: Boolean, submit: () -> Unit, slot: io.github.thiesi.chitchat.core.ui.PinnedActionSlot?, refusal: String?,
    parity: Boolean) {
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val placed = remember { ConsentPlace() }
    var announcement by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val policies = state.public?.policies
    val consent = consentText(state)
    val hasLine = consent != null
    // #390: reviewed in this visit (memory only, never saved): reset by a change of the agreement or when the block leaves
    // composition (leaving the screen, a configuration change).
    val reviewKey = consent?.let { consentReviewKey(it.sentence.text, it.case, policies) }
    var reviewed by remember(reviewKey) { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag("registration_create_block"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // The line's own coordinates, placed in the viewport frame at the tap (unclipped: a clipped rect of an off-screen
        // line could look "inside" the viewport), and its first text line's bottom (#390's placement).
        if (consent != null) Column(Modifier.fillMaxWidth()) {
            BlockRefusalLine(refusal, parity)
            Box(Modifier.onGloballyPositioned { placed.line = it }) {
                RulesConsent(consent, onPolicy) { placed.firstLineBottom = it.getLineBottom(0) }
            }
        }
        Column(Modifier.fillMaxWidth()) {
        if (consent == null) BlockRefusalLine(refusal, parity)
        PrimaryButton(onClick = {
            val frame = slot?.frame?.takeIf { it.isAttached }
            val line = placed.line?.takeIf { it.isAttached }
            val tap = if (!hasLine || frame == null || line == null) ConsentTap.Submit else {
                val rect = frame.localBoundingBoxOf(line, clipBounds = false)
                with(density) {
                    consentTap(rect.top, rect.height, placed.firstLineBottom, frame.size.height.toFloat(), reviewed,
                        gap = 12.dp.toPx(), button = 48.dp.toPx(), margin = 8.dp.toPx())
                }
            }
            when (tap) {
                ConsentTap.Submit -> submit()
                ConsentTap.BringFits -> { scope.launch { requester.bringIntoView() }; announcement++ }
                is ConsentTap.BringTop -> {
                    reviewed = true
                    announcement++
                    scope.launch { slot?.scrollBy?.invoke(tap.distance) }
                }
            }
        }, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("registration_submit")) {
            Text(stringResource(R.string.onboarding_create_account))
        }
        }
        // In flow, the block's refusal comes into view once per refused tap (pinned, it's always in view).
        var brought by rememberSaveable(state.registrationAttempt) { mutableStateOf(false) }
        LaunchedEffect(refusal != null, state.registrationAttempt) {
            if (refusal != null && !brought) { brought = true; requester.bringIntoView() }
        }
        // Announced only: the scroll shows sighted users what happened (TL and PL, #275).
        if (announcement > 0) key(announcement) {
            val message = stringResource(R.string.registration_review_agreement)
            Box(Modifier.size(1.dp).testTag("registration_review_announcement").semantics {
                liveRegion = LiveRegionMode.Polite; contentDescription = message
            })
        }
    }
}
