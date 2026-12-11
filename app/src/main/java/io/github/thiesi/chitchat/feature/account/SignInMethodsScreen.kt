package io.github.thiesi.chitchat.feature.account

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.ConnectedService
import io.github.thiesi.chitchat.core.account.SignInMethods
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.session.BrowserProblem
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.browserProblem
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.OnScreenLeft
import io.github.thiesi.chitchat.core.ui.noBreakDate
import io.github.thiesi.chitchat.feature.auth.BrowserWaiting
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.feature.auth.installationOf
import java.time.OffsetDateTime
import java.time.ZoneId

/** Sign-in methods: the services connected to this account, its password, and what else can be connected. */
@Composable
internal fun SignInMethodsScreen(model: SignInMethodsViewModel, session: SessionState, onPassword: () -> Unit, onSetPassword: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val prompt by model.stepUp.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) model.background() }
    OnScreenLeft(model::leave)
    var leaving by rememberSaveable { mutableStateOf<String?>(null) }
    val methods = state.methods
    val enabled = state.working == null && !state.loading && !session.busy && !session.refreshRequired && !session.updateRequired
    val waiting = session.browser?.takeIf { it.purpose == BrowserPurpose.CONNECT }
    Column(Modifier.fillMaxWidth().testTag("methods_screen"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (waiting != null) BrowserWaiting(waiting, busy = false, onCancel = model::cancel, cancel = R.string.cancel)
        else {
            Text(stringResource(R.string.methods_lead, installationOf(session)))
            MethodsOutcomeLine(state.outcome)
            if (state.loadError != null) InlineError(stringResource(R.string.methods_load_failed))
            if (state.loading || state.working != null) CircularProgressIndicator(Modifier.testTag("methods_busy"))
            else if (methods == null) LanternTextButton(onClick = model::load, enabled = !session.busy, modifier = Modifier.testTag("methods_retry")) {
                Text(stringResource(R.string.places_try_again))
            }
            if (methods != null) {
                methods.connected.forEach { service -> ServiceRow(service, enabled) { leaving = service.provider.id } }
                PasswordRow(methods.hasPassword, session.user?.username.orEmpty(), enabled, if (methods.hasPassword) onPassword else onSetPassword)
                Connectable(session, methods, enabled, model::connect)
            }
        }
    }
    // A service that's gone from the list takes its question with it.
    if (waiting == null) methods?.connected?.firstOrNull { it.provider.id == leaving }?.provider?.let { provider ->
        if (methods.isLast(provider.id)) Decision(stringResource(R.string.methods_last_title, provider.label), stringResource(R.string.methods_last_body),
            stringResource(R.string.password_set), onConfirm = { leaving = null; onSetPassword() }, onDismiss = { leaving = null }, destructive = false)
        else Decision(stringResource(R.string.methods_disconnect_title, provider.label), stringResource(R.string.methods_disconnect_body, provider.label),
            stringResource(R.string.methods_disconnect), onConfirm = { leaving = null; model.disconnect(provider) }, onDismiss = { leaving = null })
    }
    prompt?.let { shown ->
        StepUpDialog(title = stringResource(R.string.sign_in_step_up_title), methods = shown.methods, busy = shown.busy,
            errorMessage = shown.error?.let { accountError(it, refreshShown = false) }, onVerify = model::verify,
            onCancel = model::cancel, failure = shown.error, installation = installationOf(session))
    }
}

@Composable
private fun PasswordRow(set: Boolean, username: String, enabled: Boolean, onOpen: () -> Unit) =
    Method(stringResource(R.string.methods_password), "method_password",
        stringResource(if (set) R.string.methods_password_set else R.string.methods_password_none, username)) {
        val label = stringResource(if (set) R.string.password_change else R.string.password_set)
        LanternTextButton(onClick = onOpen, enabled = enabled, modifier = Modifier.testTag("method_password_action")
            .semantics { contentDescription = label }) { Text(stringResource(if (set) R.string.methods_change else R.string.password_set)) }
    }

/** What the server offers and this account doesn't use yet, while the app can open its sign-in page. */
@Composable
private fun Connectable(session: SessionState, methods: SignInMethods, enabled: Boolean, onConnect: (SignInProvider) -> Unit) {
    val others = session.public?.takeIf { it.browserSignIn }?.providers.orEmpty()
        .filter { offered -> methods.connected.none { it.provider.id == offered.id } }
    if (others.isNotEmpty()) {
        Text(stringResource(R.string.methods_add_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.methods_add_body), color = ChitChatTheme.colors.textMuted)
        others.forEach { provider ->
            LanternOutlinedButton(onClick = { onConnect(provider) }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("method_connect:${provider.id}")) {
                Text(stringResource(R.string.methods_connect, provider.label))
            }
        }
    }
}

@Composable
private fun MethodsOutcomeLine(outcome: MethodsOutcome?) {
    val said = Modifier.testTag("methods_outcome").semantics { liveRegion = LiveRegionMode.Polite }
    when (outcome) {
        is MethodsOutcome.Connected -> Text(stringResource(R.string.methods_connected, outcome.label), said)
        is MethodsOutcome.Disconnected -> Text(stringResource(R.string.methods_disconnected, outcome.label), said)
        MethodsOutcome.LastWayIn -> InlineError(stringResource(R.string.methods_last_body))
        MethodsOutcome.Unconfirmed -> Text(stringResource(R.string.places_unconfirmed), said)
        is MethodsOutcome.Failed -> InlineError(connectError(outcome.failure))
        null -> Unit
    }
}

@Composable
private fun connectError(failure: ApiFailure): String = when (failure.browserProblem()) {
    BrowserProblem.SOMEONE_ELSES -> stringResource(R.string.methods_someone_elses)
    null -> accountError(failure, refreshShown = false)
    else -> stringResource(browserStepText(failure.browserProblem()!!))
}

/** A step in the browser, for an account that's signed in, that came to nothing. */
internal fun browserStepText(problem: BrowserProblem): Int = when (problem) {
    BrowserProblem.TOO_LATE -> R.string.browser_step_too_late
    BrowserProblem.START_AGAIN -> R.string.browser_step_start_again
    BrowserProblem.NOT_HERE -> R.string.browser_step_not_here
    BrowserProblem.SOMEONE_ELSES -> R.string.browser_step_other_account
}

@Composable
private fun ServiceRow(service: ConnectedService, enabled: Boolean, onDisconnect: () -> Unit) {
    val zone = ZoneId.systemDefault()
    @Composable fun date(at: OffsetDateTime) = noBreakDate(at.atZoneSameInstant(zone), io.github.thiesi.chitchat.core.ui.shownLocale())
    val used = service.lastUsedAt
    val label = stringResource(R.string.methods_disconnect_named, service.provider.label)
    Method(service.provider.label, "method:${service.provider.id}",
        if (used == null) stringResource(R.string.methods_service_unused, date(service.connectedAt))
        else stringResource(R.string.methods_service_used, date(service.connectedAt), date(used))) {
        LanternTextButton(onClick = onDisconnect, enabled = enabled, modifier = Modifier.testTag("method_disconnect:${service.provider.id}")
            .semantics { contentDescription = label }) { Text(stringResource(R.string.methods_disconnect)) }
    }
}

/** One way in: its name and facts read as one; its action sits below, so long names and large text have the whole width. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Method(title: String, tag: String, supporting: String, action: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().testTag(tag)) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(supporting, color = ChitChatTheme.colors.textMuted)
    }
    FlowRow { action() }
}
