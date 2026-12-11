package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.AccessibilityFeedbackLink
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.OpenRow
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.SheetEdge

/*
 * Onboarding (onboarding-restyle.md, O2a): 1 Welcome, 2 Where do you chat? (ServerEditor), 3 Server found, then the
 * existing forms. Behaviour, copy and tags; the visual restyle (lantern, server chip, always-dark Welcome) is Fable's.
 */

/** Step 1. No server saved yet; Get started leads to step 2. Back exits the app (no handler here). */
@Composable
internal fun LinkOfferLine(host: String, onUse: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    // Server prefill P1, C and E (PL): a muted line, "Use this address" and a 48dp dismiss; nothing replaces typed text by itself.
    androidx.compose.foundation.layout.Column(modifier.testTag("prefill_offer")) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.prefill_offer, host), androidx.compose.ui.Modifier.weight(1f),
                color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
            androidx.compose.material3.IconButton(onClick = onDismiss, modifier = androidx.compose.ui.Modifier.size(48.dp).testTag("prefill_offer_dismiss")) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.prefill_dismiss), androidx.compose.ui.Modifier.size(24.dp))
            }
        }
        LanternTextButton(onClick = onUse, modifier = androidx.compose.ui.Modifier.heightIn(min = 48.dp).testTag("prefill_offer_use")) {
            Text(stringResource(R.string.prefill_use))
        }
    }
}

@Composable
internal fun WelcomeScreen(onStart: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.welcome_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.bodyLarge)
        PrimaryButton(onClick = onStart, modifier = Modifier.fillMaxWidth().testTag("onboarding_welcome_start")) {
            Text(stringResource(R.string.onboarding_get_started))
        }
        PreviewDisclosure()
        // The app's own privacy policy at Welcome's foot (PL, play-readiness surface table): "Privacy policy", since
        // Welcome has no server context. No accessibility-feedback footer here (P-221 stays on the forms).
        AppPrivacyTextLink(stringResource(R.string.app_privacy_policy_short), "welcome_app_privacy")
    }
}

/** P-55: "What works in this preview" stays reachable before sign-in (AGENTS: keep availability disclosures). */
@Composable
internal fun PreviewDisclosure() {
    var open by rememberSaveable { mutableStateOf(false) }
    LanternTextButton(onClick = { open = true }, Modifier.heightIn(min = 48.dp).testTag("onboarding_preview")) {
        Text(stringResource(R.string.onboarding_preview))
    }
    if (open) ChoiceSheet(stringResource(R.string.onboarding_preview), "onboarding_preview_sheet", { open = false }) {
        Text(stringResource(R.string.preview_limit), Modifier.padding(horizontal = SheetEdge, vertical = 8.dp))
    }
}

/** Which emphasis an onboarding action has; tests pin one persimmon primary per screen (visual-vocabulary.md). */
internal val OnboardingEmphasis = SemanticsPropertyKey<String>("OnboardingEmphasis")
private var SemanticsPropertyReceiver.emphasis by OnboardingEmphasis

/**
 * The server's privacy policy, rules and terms rows, in that order (PL, #429), each only when `policies` discovery
 * publishes it (missing or None shows nothing). They open the document screen. Each wraps with the 24dp corner cap
 * (P-78, the wrapping-button rule), so a label on three lines keeps its glyphs. [rows] is the You tab's list form.
 */
@Composable
internal fun PolicyRows(session: SessionState, server: String?,
    onPolicy: (io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit, tagPrefix: String, rows: Boolean = false) {
    val installation = session.installationName ?: breakableHost(server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty())
    val policies = session.public?.policies ?: return
    @Composable fun Document(title: Int, tag: String, name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName) {
        val label = stringResource(title, installation)
        if (rows) OpenRow(label, "${tagPrefix}_$tag") { onPolicy(name) }
        else LanternTextButton(onClick = { onPolicy(name) }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("${tagPrefix}_$tag")) { Text(label) }
    }
    if (policies.privacy != null) Document(R.string.policy_privacy_title, "privacy_policy", io.github.thiesi.chitchat.core.policies.PolicyDocumentName.PRIVACY)
    if (policies.rules != null) Document(R.string.policy_rules_title, "rules", io.github.thiesi.chitchat.core.policies.PolicyDocumentName.RULES)
    if (policies.terms != null) Document(R.string.policy_terms_title, "terms", io.github.thiesi.chitchat.core.policies.PolicyDocumentName.TERMS)
}

/** Step 2's notice for a failed bootstrap of a server saved during this onboarding (onboarding-restyle.md copy table). */
internal fun stepTwoNotice(failure: ApiFailure): Int = when {
    failure.kind == FailureKind.TLS -> R.string.onboarding_tls
    failure.kind == FailureKind.INCOMPATIBLE || failure.kind == FailureKind.REDIRECT -> R.string.onboarding_incompatible
    failure.status == 503 -> R.string.onboarding_busy
    else -> R.string.onboarding_not_answering
}

/** The installation's own words, below the choices as on the website: plain text, read aloud in its language. */
@Composable
private fun AboutInstallation(about: io.github.thiesi.chitchat.core.network.InstallationAbout, name: String) {
    val language = about.language?.let { SpanStyle(localeList = LocaleList(it)) } ?: SpanStyle()
    Column(Modifier.testTag("onboarding_about"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.onboarding_about, name), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        about.paragraphs.forEach { Text(AnnotatedString(it, language)) }
    }
}

/**
 * Step 3, after a successful anonymous bootstrap (P-52). The name (when the server reports one) with the host always
 * visible, the choices, the privacy line and the P-221 footer. An outdated server shows O1's notice instead of the
 * choices. A guest visit is offered only while the server offers one.
 */
@Composable
internal fun ServerFound(session: SessionState, server: String?, onChoose: (AuthFlow) -> Unit, onOtherServer: () -> Unit,
    onPolicy: ((io.github.thiesi.chitchat.core.policies.PolicyDocumentName) -> Unit)? = null,
    onProvider: ((String) -> Unit)? = null, onGuest: (() -> Unit)? = null) {
    val host = server?.let { runCatching { java.net.URI(it).host }.getOrNull() } ?: server.orEmpty()
    val public = session.public
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.testTag("onboarding_server_card")) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = ChitChatTheme.colors.textMuted)
            Column {
                // The host breaks after its dots for display only (#259); semantics carry the raw host.
                val name = session.installationName
                Text(name ?: breakableHost(host), Modifier.clearAndSetSemantics { text = AnnotatedString(name ?: host) },
                    style = MaterialTheme.typography.titleLarge)
                if (name != null) Text(breakableHost(host), Modifier.clearAndSetSemantics { text = AnnotatedString(host) },
                    style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
            }
        }
        if (session.updateRequired) ServerUpdateNotice(session, server, onOtherServer)
        else {
            Text(stringResource(R.string.connected_to_server), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            // At most one level-2 notice: lockdown first, then providers-unavailable.
            if (public?.lockdown?.enabled == true) InlineError(public.lockdown.message?.takeIf(String::isNotBlank)
                ?.let { "${stringResource(R.string.maintenance_notice)} $it" } ?: stringResource(R.string.maintenance_notice))
            else if (public?.providers?.isNotEmpty() == true && !public.browserSignIn) Text(stringResource(R.string.providers_unavailable))
            if (session.guestStart == io.github.thiesi.chitchat.core.session.GuestStart.NOT_OFFERED) Text(stringResource(R.string.guest_not_offered,
                session.installationName ?: breakableHost(host)), Modifier.testTag("onboarding_guest_not_offered"))
            // One persimmon primary: Create when sign-up is open (Sign in is then the outlined secondary), else Sign in.
            val canCreate = public?.registrationEnabled == true && !public.lockdown.enabled
            if (canCreate)
                PrimaryButton(onClick = { onChoose(AuthFlow.REGISTER) },
                    modifier = Modifier.fillMaxWidth().testTag("onboarding_create").semantics { emphasis = "primary" }) {
                    Text(stringResource(R.string.onboarding_create_account))
                }
            else Text(stringResource(R.string.registration_disabled), Modifier.testTag("onboarding_signup_closed"))
            // Material's outlined button lays out at 40dp; the secondary matches the primary's 52dp (A-floor 48dp target).
            if (canCreate) LanternOutlinedButton(onClick = { onChoose(AuthFlow.SIGN_IN) },
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("onboarding_sign_in")
                    .semantics { emphasis = "secondary" }) {
                Text(stringResource(R.string.onboarding_sign_in))
            }
            else PrimaryButton(onClick = { onChoose(AuthFlow.SIGN_IN) },
                modifier = Modifier.fillMaxWidth().testTag("onboarding_sign_in").semantics { emphasis = "primary" }) {
                Text(stringResource(R.string.onboarding_sign_in))
            }
            if (onProvider != null) io.github.thiesi.chitchat.feature.auth.ProviderButtons(public, enabled = !session.busy, onProvider)
            if (onGuest != null && public?.guestVisits == true && !public.lockdown.enabled)
                LanternTextButton(onClick = onGuest, Modifier.heightIn(min = 48.dp).testTag("onboarding_guest")) {
                    Text(stringResource(R.string.guest_title))
                }
            LanternTextButton(onClick = { onChoose(AuthFlow.RESTORE) }, Modifier.heightIn(min = 48.dp).testTag("onboarding_restore")) {
                Text(stringResource(R.string.onboarding_restore))
            }
            LanternTextButton(onClick = onOtherServer, Modifier.heightIn(min = 48.dp).testTag("onboarding_other_server")) {
                Text(stringResource(R.string.server_update_other_server))
            }
        }
        public?.about?.let { AboutInstallation(it, session.installationName ?: breakableHost(host)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = ChitChatTheme.colors.textMuted)
            Text(stringResource(R.string.onboarding_privacy_line), color = ChitChatTheme.colors.textMuted)
        }
        // The server's own documents, only when discovery publishes them (P-173/P-176; O2a deferred this link).
        if (onPolicy != null && !session.updateRequired) PolicyRows(session, server, onPolicy, "onboarding")
        PreviewDisclosure()
        AccessibilityFeedbackLink(public?.accessibilityFeedback) // P-221: below every action.
    }
}
