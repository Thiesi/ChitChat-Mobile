package io.github.thiesi.chitchat.feature.account

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.SignInPlace
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.noBreakDate
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.feature.auth.installationOf
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** How recently a place was used, coarsely: the server only updates it every few minutes. */
internal sealed interface PlaceActivity {
    data object LastHour : PlaceActivity
    data object Today : PlaceActivity
    data object Yesterday : PlaceActivity
    data class On(val at: ZonedDateTime) : PlaceActivity
}

internal fun placeActivity(lastActive: OffsetDateTime, now: ZonedDateTime): PlaceActivity {
    val at = lastActive.atZoneSameInstant(now.zone)
    return when {
        Duration.between(at, now) < Duration.ofHours(1) -> PlaceActivity.LastHour // A clock slightly behind the server's too.
        at.toLocalDate() == now.toLocalDate() -> PlaceActivity.Today
        at.toLocalDate() == now.toLocalDate().minusDays(1) -> PlaceActivity.Yesterday
        else -> PlaceActivity.On(at)
    }
}

/**
 * Where you're signed in (signed-in-sessions.md): this phone first, then the others, most recently used first. These are
 * sign-ins, not devices that are online, and the labels are other clients' own text: plain, one line, never a link.
 */
@Composable
fun SignInPlacesScreen(model: SignInPlacesViewModel, session: SessionState) {
    val state by model.state.collectAsStateWithLifecycle()
    val prompt by model.stepUp.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val colors = ChitChatTheme.colors
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) model.background() }
    DisposableEffect(model) { onDispose { if (activity?.isChangingConfigurations != true) model.leave() } }
    var leavingId by rememberSaveable { mutableStateOf<String?>(null) }
    var leavingAll by rememberSaveable { mutableStateOf(false) }
    val places = state.places
    val enabled = state.working == null && !state.loading && !session.busy && !session.refreshRequired && !session.updateRequired
    Column(Modifier.fillMaxWidth().testTag("places_screen"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.places_lead))
        when (val outcome = state.outcome) {
            is PlacesOutcome.SignedOut -> Text(when (val count = outcome.count) {
                null -> stringResource(R.string.places_signed_out)
                0 -> stringResource(R.string.places_signed_out_none)
                else -> pluralStringResource(R.plurals.places_signed_out_count, count, count)
            }, Modifier.testTag("places_outcome").semantics { liveRegion = LiveRegionMode.Polite })
            PlacesOutcome.Unconfirmed -> Text(stringResource(R.string.places_unconfirmed), Modifier.testTag("places_outcome")
                .semantics { liveRegion = LiveRegionMode.Polite })
            is PlacesOutcome.Failed -> InlineError(accountError(outcome.failure, refreshShown = false))
            null -> Unit
        }
        state.loadError?.let { InlineError(stringResource(R.string.places_load_failed)) }
        if (state.loading || state.working != null) CircularProgressIndicator(Modifier.testTag("places_busy"))
        else if (places == null) LanternTextButton(onClick = model::load, enabled = !session.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("places_retry")) { Text(stringResource(R.string.places_try_again)) }
        if (places != null) {
            places.places.firstOrNull { it.current }?.let { PlaceRow(it, null, false) {} }
            if (places.others.isEmpty()) Text(stringResource(R.string.places_only_here), Modifier.testTag("places_only_here"), color = colors.textMuted)
            places.others.forEach { place -> PlaceRow(place, state.working, enabled) { leavingId = place.id } }
            if (places.others.isNotEmpty()) LanternTextButton(onClick = { leavingAll = true }, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("places_sign_out_others")) {
                Text(stringResource(R.string.places_sign_out_others), color = if (enabled) MaterialTheme.colorScheme.error else colors.textMuted)
            }
            Text(stringResource(R.string.places_limit, installationOf(session), places.maximum), color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    // A place that's gone from the list takes its question with it.
    places?.others?.firstOrNull { it.id == leavingId }?.let { place ->
        PlacesDialog(stringResource(R.string.places_sign_out_title, place.title), stringResource(R.string.places_sign_out_body),
            onConfirm = { leavingId = null; model.signOut(place.id) }, onDismiss = { leavingId = null })
    }
    if (leavingAll) PlacesDialog(stringResource(R.string.places_sign_out_others_title), stringResource(R.string.places_sign_out_others_body),
        onConfirm = { leavingAll = false; model.signOutOthers() }, onDismiss = { leavingAll = false })
    prompt?.let { shown ->
        StepUpDialog(title = stringResource(R.string.places_step_up_title), methods = shown.methods, busy = shown.busy,
            errorMessage = shown.error?.let { accountError(it, refreshShown = false) }, onVerify = model::verify,
            onCancel = model::cancelVerification, failure = shown.error, installation = installationOf(session))
    }
}

@Composable
private fun PlaceRow(place: SignInPlace, working: String?, enabled: Boolean, onSignOut: () -> Unit) {
    val colors = ChitChatTheme.colors
    val zone = ZoneId.systemDefault()
    val signedIn = noBreakDate(place.createdAt.atZoneSameInstant(zone), io.github.thiesi.chitchat.core.ui.shownLocale())
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(if (place.current) "place_this_phone" else "place:${place.id}"),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            if (place.current) Text(stringResource(R.string.places_this_phone), style = MaterialTheme.typography.titleMedium)
            Text(place.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (place.current) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium)
            if (place.deviceLabel != null) Text(place.clientHint, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.textMuted)
            Text(if (place.current) stringResource(R.string.places_signed_in, signedIn)
                else when (val activity = placeActivity(place.lastActiveAt, ZonedDateTime.now(zone))) {
                    PlaceActivity.LastHour -> stringResource(R.string.places_active_hour, signedIn)
                    PlaceActivity.Today -> stringResource(R.string.places_active_today, signedIn)
                    PlaceActivity.Yesterday -> stringResource(R.string.places_active_yesterday, signedIn)
                    is PlaceActivity.On -> stringResource(R.string.places_active_on, noBreakDate(activity.at, io.github.thiesi.chitchat.core.ui.shownLocale()), signedIn)
                }, color = colors.textMuted)
        }
        if (!place.current) {
            val label = stringResource(R.string.places_sign_out_named, place.title)
            LanternTextButton(onClick = onSignOut, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("place_sign_out:${place.id}").semantics { contentDescription = label }) {
                Text(stringResource(if (working == place.id) R.string.places_signing_out else R.string.sign_out))
            }
        }
    }
}

@Composable
private fun PlacesDialog(title: String, body: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(onDismissRequest = onDismiss,
    modifier = Modifier.lanternDialogEdge(), title = { Text(title) },
    text = { DialogScrollBody(Modifier.testTag("places_dialog_body")) { Text(body) } },
    dismissButton = { TextButton(onClick = onDismiss, Modifier.testTag("places_dialog_cancel")) { Text(stringResource(R.string.cancel)) } },
    confirmButton = { TextButton(onClick = onConfirm, Modifier.testTag("places_dialog_confirm")) {
        Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
    } })
