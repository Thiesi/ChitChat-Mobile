package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.mutationNotice
import io.github.thiesi.chitchat.core.ui.rateWaitSpoken
import io.github.thiesi.chitchat.feature.account.UsernameNotice
import io.github.thiesi.chitchat.feature.account.UsernameProblem
import io.github.thiesi.chitchat.feature.account.UsernameViewModel
import io.github.thiesi.chitchat.feature.account.accountError

/**
 * Choose a new username (play-readiness.md), full screen over the composed shell like the rules dialog: nothing departs
 * underneath, and the window's own focus suppresses read and typing proof. It's laid out above the keyboard, so Save can
 * always be scrolled to; the keyboard's Done saves too. System Back is Not now.
 */
@Composable
internal fun ChooseUsernameDialog(session: SessionState, server: String?, model: UsernameViewModel) {
    val ui by model.state.collectAsStateWithLifecycle()
    val required = session.requiredUsername ?: return
    var name by rememberSaveable(required.requiredAt) { mutableStateOf("") }
    val colors = ChitChatTheme.colors
    val installation = installationName(session, server)
    val title = stringResource(R.string.username_choose_title)
    val problem = ui.problem
    val limit = mutationNotice(session, (problem as? UsernameProblem.Limited)?.notice, RateBudget.USERNAME_CHANGE)
    val waiting = limit?.knownWait == true && rateWaitSpoken(session, limit, R.string.username_rate_wait, R.string.username_rate_wait_unknown) != null
    val canSave = name.isNotEmpty() && !ui.saving && !session.busy && !waiting
    Dialog(onDismissRequest = { model.notNow(session) }, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().testTag("choose_username").semantics { paneTitle = title }, color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    Surface(color = colors.raised, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.username_choose_from, installation), style = MaterialTheme.typography.labelLarge)
                            // The moderator's own words: plain text, whole, never a link.
                            Text(required.reason ?: stringResource(R.string.username_choose_no_reason, installation),
                                Modifier.testTag("choose_username_reason"))
                        }
                    }
                    Text(stringResource(R.string.username_choose_body, session.user?.username.orEmpty()), Modifier.testTag("choose_username_body"))
                    if (required.previousSignsIn) Text(stringResource(R.string.username_choose_previous), color = colors.textMuted)
                    val refused = when (problem) {
                        UsernameProblem.Invalid -> R.string.username_choose_invalid
                        UsernameProblem.Taken -> R.string.username_choose_taken
                        else -> null
                    }
                    OutlinedTextField(name, { name = it; model.edited() }, Modifier.fillMaxWidth().testTag("choose_username_field"),
                        label = { Text(stringResource(R.string.username_choose_field)) }, singleLine = true, enabled = !ui.saving,
                        isError = refused != null,
                        supportingText = { Text(stringResource(refused ?: R.string.username_choose_policy),
                            if (refused != null) Modifier.testTag("choose_username_refused").semantics { liveRegion = LiveRegionMode.Polite } else Modifier) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (canSave) model.save(name, session) }), shape = MaterialTheme.shapes.medium)
                    when (problem) {
                        UsernameProblem.Unknown -> InlineError(stringResource(R.string.username_choose_unknown))
                        UsernameProblem.NotChanged -> InlineError(stringResource(R.string.username_choose_not_changed))
                        is UsernameProblem.Failed -> InlineError(accountError(problem.failure, refreshShown = false))
                        else -> Unit
                    }
                    RateWaitDialogLine(session, limit, R.string.username_rate_wait, R.string.username_rate_wait_unknown, "choose_username_wait")
                    if (problem == UsernameProblem.Unknown) PrimaryButton(onClick = model::check, enabled = !ui.saving && !session.busy,
                        modifier = Modifier.fillMaxWidth().testTag("choose_username_check")) { Text(stringResource(R.string.password_check)) }
                    else PrimaryButton(onClick = { model.save(name, session) }, enabled = canSave,
                        modifier = Modifier.fillMaxWidth().testTag("choose_username_save")) {
                        Text(stringResource(if (ui.saving) R.string.guidelines_saving else R.string.username_choose_save))
                    }
                    LanternTextButton(onClick = { model.notNow(session) }, enabled = !ui.saving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("choose_username_not_now")) {
                        Text(stringResource(R.string.rules_updated_not_now))
                    }
                }
            }
        }
    }
}

/** A level-1 line with one action: what's needed in a conversation, or what just happened. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsernameStrip(text: String, action: String, tag: String, announce: Boolean, onAction: () -> Unit) {
    val colors = ChitChatTheme.colors
    FlowRow(Modifier.fillMaxWidth().testTag(tag).drawBehind {
        drawLine(colors.line, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.dp.toPx())
    }.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.padding(vertical = 8.dp).padding(end = 8.dp).semantics(mergeDescendants = true) {
            if (announce) liveRegion = LiveRegionMode.Polite
        }, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
            Icon(painterResource(R.drawable.ic_info), contentDescription = null,
                Modifier.padding(top = ((firstLine - 16.dp) / 2).coerceAtLeast(0.dp)).size(16.dp), tint = colors.textMuted)
            Text(text, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }
        LanternTextButton(onClick = onAction, Modifier.heightIn(min = 48.dp).testTag("${tag}_action")) { Text(action) }
    }
}

/** In conversations while a name has to be chosen; the composer stays usable for drafts. */
@Composable
internal fun UsernameBanner(onChoose: () -> Unit) = UsernameStrip(stringResource(R.string.username_banner),
    stringResource(R.string.username_banner_choose), "username_banner", announce = false, onAction = onChoose)

@Composable
internal fun UsernameNoticeStrip(notice: UsernameNotice, onDone: () -> Unit) = UsernameStrip(when (notice) {
    is UsernameNotice.Saved -> stringResource(R.string.username_saved, notice.name)
    UsernameNotice.NotNeeded -> stringResource(R.string.username_not_needed)
    UsernameNotice.AlreadyChosen -> stringResource(R.string.username_already_chosen)
}, stringResource(R.string.password_changed_ok), "username_notice", announce = true, onAction = onDone)
