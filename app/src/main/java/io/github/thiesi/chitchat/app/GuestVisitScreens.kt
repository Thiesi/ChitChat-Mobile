package io.github.thiesi.chitchat.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.GuestStart
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.untilTime
import io.github.thiesi.chitchat.feature.auth.authErrorText
import io.github.thiesi.chitchat.feature.auth.installationOf
import kotlinx.coroutines.delay

/*
 * Guest visits (docs/design/guests.md): what a visit is and can do, said before it starts; the guest's You tab; and the
 * ways a visit ends.
 */

/** The account form a guest is offered: Create while sign-up is open, else Sign in. */
internal fun guestAccountFlow(session: SessionState): AuthFlow =
    if (session.public?.registrationEnabled == true && session.public.lockdown.enabled != true) AuthFlow.REGISTER else AuthFlow.SIGN_IN

/**
 * "Look around as a guest" (P-195): the limits first, then the guidelines and the server's rules, then one start. A phone
 * that already agreed to the guidelines for guests here goes straight on, unless the server has rules of its own: every
 * visit is a new guest to the server, so those are agreed to each time.
 */
@Composable
internal fun GuestVisitStart(session: SessionState, agreed: Boolean, onAgree: () -> Unit, onStart: () -> Unit, onCheck: () -> Unit,
    onBack: () -> Unit, onPolicy: ((PolicyDocumentName) -> Unit)?) {
    var reading by rememberSaveable { mutableStateOf(false) }
    val starting = session.guestStart == GuestStart.STARTING
    // Like the forms: no leaving while the start is on its way, its outcome shows here.
    BackHandler { if (!session.busy) { if (reading) reading = false else onBack() } }
    val waiting by produceState(session.retryAtMillis > System.currentTimeMillis(), session.retryAtMillis) {
        val left = session.retryAtMillis - System.currentTimeMillis()
        value = left > 0
        if (left > 0) { delay(left); value = false }
    }
    val ready = !session.busy && !session.refreshRequired && !waiting
    Column(Modifier.testTag(if (reading) "guest_agreement" else "guest_explainer"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (reading) GuidelinesText(session, installationOf(session), onPolicy)
        else {
            Text(stringResource(R.string.guest_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.guest_explain_name))
            Text(stringResource(R.string.guest_explain_limits))
            Text(stringResource(R.string.guest_explain_messages))
        }
        GuestStartStatus(session)
        // A lost answer, or a session that has to be read again first: never a second start before that.
        if (session.refreshRequired) PrimaryButton(onClick = onCheck, enabled = !session.busy,
            modifier = Modifier.fillMaxWidth().testTag("guest_check")) { Text(stringResource(R.string.password_check)) }
        else if (reading) PrimaryButton(onClick = onAgree, enabled = ready, modifier = Modifier.fillMaxWidth().testTag("guest_agree")) {
            Text(stringResource(R.string.guidelines_agree))
        }
        else PrimaryButton(onClick = { if (agreed && session.public?.policies?.rules == null) onStart() else reading = true }, enabled = ready,
            modifier = Modifier.fillMaxWidth().testTag("guest_start")) { Text(stringResource(R.string.guest_start)) }
        LanternTextButton(onClick = { if (reading) reading = false else onBack() }, enabled = !starting && !session.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("guest_back")) { Text(stringResource(R.string.back)) }
    }
}

/** At most one line: the running start, or what came of the last one. */
@Composable
private fun GuestStartStatus(session: SessionState) {
    val installation = installationOf(session)
    val failure = session.error
    when (session.guestStart) {
        GuestStart.STARTING -> Row(Modifier.testTag("guest_starting").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.guest_starting), color = ChitChatTheme.colors.textMuted)
        }
        GuestStart.PAUSED -> InlineError(stringResource(R.string.maintenance_notice))
        GuestStart.BLOCKED -> InlineError(stringResource(R.string.guest_blocked))
        GuestStart.FULL -> InlineError(stringResource(R.string.guest_full))
        GuestStart.RULES_CHANGED -> InlineError(stringResource(R.string.guidelines_rules_outdated, installation))
        GuestStart.UNKNOWN -> InlineError(stringResource(R.string.guest_unknown))
        GuestStart.NOT_STARTED -> InlineError(stringResource(R.string.guest_not_started))
        // NOT_OFFERED shows on Server found, where the entry disappears.
        GuestStart.IDLE, GuestStart.NOT_OFFERED -> if (failure != null)
            InlineError(stringResource(authErrorText(failure, session.phase, refreshRequired = false)))
    }
}

/** Between the visit's end and the server's own page or the form. */
@Composable
internal fun GuestLeaving() = Row(Modifier.testTag("guest_leaving").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(stringResource(R.string.guest_leaving))
}

/** "Your visit has ended" (P-197): never why, because the app can't know. Continue reads what the server offers now. */
@Composable
internal fun GuestVisitEnded(session: SessionState, name: String, onContinue: () -> Unit, onOtherServer: () -> Unit) {
    Column(Modifier.testTag("guest_ended"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.guest_ended_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.guest_ended_body, installationOf(session)))
        Text(stringResource(R.string.guest_ended_messages, name))
        PrimaryButton(onClick = onContinue, enabled = !session.busy, modifier = Modifier.fillMaxWidth().testTag("guest_ended_continue")) {
            Text(stringResource(R.string.guest_continue))
        }
        LanternOutlinedButton(onClick = onOtherServer, enabled = session.canChangeServer,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("guest_ended_other_server")) {
            Text(stringResource(R.string.server_update_other_server))
        }
    }
}

/** The guest's You tab (P-196): who they are here and until when, becoming a member, leaving, and the app's own pages. */
@Composable
internal fun GuestYouScreen(session: SessionState, server: String?, onJoin: () -> Unit, onLeave: () -> Unit, onAppearance: () -> Unit,
    onLicences: () -> Unit, onPolicy: ((PolicyDocumentName) -> Unit)?) {
    val user = session.user ?: return
    val ready = !session.busy
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.testTag("guest_header"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Pebble(user.username, user.id, size = 48.dp, guest = true)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(user.username, style = MaterialTheme.typography.titleLarge)
                session.visitEnds?.let { Text(stringResource(R.string.guest_until, untilTime(it, session.chatPolicy?.display)),
                    Modifier.testTag("guest_until"), color = ChitChatTheme.colors.textMuted) }
            }
        }
        Text(stringResource(R.string.guest_idle), color = ChitChatTheme.colors.textMuted)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(onClick = onJoin, enabled = ready, modifier = Modifier.fillMaxWidth().testTag("guest_join")) {
                Text(stringResource(guestJoinLabel(session)))
            }
            LanternTextButton(onClick = onLeave, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("guest_leave")) {
                Text(stringResource(R.string.guest_leave))
            }
        }
        LanternTextButton(onClick = onAppearance, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("you_appearance")) {
            Text(stringResource(R.string.appearance))
        }
        AboutSection(session, server, onLicences, onPolicy)
        PrivacyCard()
    }
}

internal fun guestJoinLabel(session: SessionState): Int =
    if (guestAccountFlow(session) == AuthFlow.REGISTER) R.string.guest_join else R.string.guest_sign_in

/** What a guest is asked before their visit ends by their own choice (P-198). */
internal enum class GuestQuestion { LEAVE, JOIN }

@Composable
internal fun GuestQuestionDialog(question: GuestQuestion, session: SessionState, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val name = session.user?.username.orEmpty()
    val register = guestAccountFlow(session) == AuthFlow.REGISTER
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("guest_question").lanternDialogEdge(),
        title = { Text(stringResource(when {
            question == GuestQuestion.LEAVE -> R.string.guest_leave_title
            register -> R.string.guest_join_title
            else -> R.string.guest_sign_in_title
        })) },
        text = { DialogScrollBody { Text(stringResource(when {
            question == GuestQuestion.LEAVE -> R.string.guest_leave_body
            register -> R.string.guest_join_body
            else -> R.string.guest_sign_in_body
        }, name)) } },
        dismissButton = { LanternTextButton(onClick = onDismiss, Modifier.heightIn(min = 48.dp).testTag("guest_question_cancel")) {
            Text(stringResource(R.string.cancel))
        } },
        confirmButton = { LanternTextButton(onClick = onConfirm, Modifier.heightIn(min = 48.dp).testTag("guest_question_confirm")) {
            Text(stringResource(if (question == GuestQuestion.LEAVE) R.string.guest_leave_confirm else R.string.guest_continue))
        } })
}

/**
 * One line under the status slot (P-197): the welcome until OK, and once, ten minutes before the latest end, when that is.
 * Composed for the whole visit, so an answer is remembered; it shows only while [visible], the welcome only on Rooms.
 * No countdown; the two-hour limit can't be foreseen, so nothing is said about it here.
 */
@Composable
internal fun GuestVisitStrip(session: SessionState, welcome: Boolean, visible: Boolean) {
    val user = session.user ?: return
    val ends = session.visitEnds
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val soon by produceState(false, ends, lifecycle) {
        if (ends != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val left = ends.toEpochMilli() - ENDING_NOTICE_MS - System.currentTimeMillis()
            value = left <= 0
            if (left > 0) { delay(left); value = true }
        }
    }
    var welcomed by rememberSaveable(user.id) { mutableStateOf(false) }
    var warned by rememberSaveable(user.id) { mutableStateOf(false) }
    val until = ends?.let { untilTime(it, session.chatPolicy?.display) }
    if (visible) when {
        soon && until != null -> if (!warned) NoticeStrip(stringResource(R.string.guest_ending, until), stringResource(R.string.password_changed_ok),
            "guest_ending", announce = true) { warned = true; welcomed = true }
        welcome && !welcomed -> NoticeStrip(if (until != null) stringResource(R.string.guest_welcome, user.username, until)
            else stringResource(R.string.guest_welcome_plain, user.username), stringResource(R.string.password_changed_ok),
            "guest_welcome", announce = true) { welcomed = true }
    }
}

private const val ENDING_NOTICE_MS = 10L * 60 * 1000
