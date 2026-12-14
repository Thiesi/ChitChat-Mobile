package io.github.thiesi.chitchat.feature.rooms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.WarningNotice

/**
 * New room, full screen over the list: the same fields as Room settings, plus the short name the server tells rooms apart
 * by. It follows the name until it's typed by hand. The window is laid out above the keyboard, so Create can always be
 * scrolled to. Back is Cancel, and while the request runs it does nothing.
 */
@Composable
internal fun CreateRoomDialog(state: RoomsUiState, model: RoomsViewModel, canMutate: Boolean, hasCreateRole: Boolean,
    sessionFeedback: @Composable () -> Unit) {
    val draft = state.draft ?: return
    val title = stringResource(R.string.rooms_create)
    // The server's refusals about one field belong under it, like the app's own.
    val problem = state.validation ?: state.error?.code
    val keyProblem = problem == "invalid_room_key" || problem == "room_key_taken"
    Dialog(onDismissRequest = model::closeCreate, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().testTag("create_room").semantics { paneTitle = title }, color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.rooms_create_ownership), color = ChitChatTheme.colors.textMuted)
                    sessionFeedback()
                    if (!hasCreateRole) InlineError(stringResource(R.string.rooms_forbidden))
                    RoomFormFields(draft.form(), problem?.takeIf { it in ROOM_FIELD_PROBLEMS }, enabled = !state.busy,
                        onChange = { model.updateDraft(draft.with(it)) })
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(draft.key, { model.updateDraft(draft.copy(key = it, ownKey = it.isNotEmpty())) },
                            Modifier.fillMaxWidth().testTag("room_key"), enabled = !state.busy, label = { Text(stringResource(R.string.rooms_key)) },
                            singleLine = true, isError = keyProblem, shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done))
                        if (keyProblem) InlineError(roomErrorCode(problem))
                        Text(stringResource(R.string.rooms_key_help), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
                    }
                    if (state.mutationUncertain) WarningNotice(stringResource(R.string.rooms_unconfirmed_lead), stringResource(R.string.rooms_unconfirmed_body),
                        Modifier.testTag("create_room_unconfirmed")) {
                        TextButton(onClick = model::refresh, enabled = !state.busy) { Text(stringResource(R.string.rooms_reconcile)) }
                    } else {
                        state.validation?.takeIf { it !in ROOM_FIELD_PROBLEMS && !keyProblem }?.let { InlineError(roomErrorCode(it)) }
                        state.error?.takeIf { it.code !in ROOM_FIELD_PROBLEMS && !keyProblem }?.let { InlineError(roomError(it)) }
                        if (state.stale && !state.busy) LanternTextButton(onClick = model::refresh, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.rooms_reconcile))
                        }
                    }
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    PrimaryButton(onClick = model::create, Modifier.fillMaxWidth().testTag("create_room_submit"), enabled = canMutate) {
                        Text(stringResource(R.string.rooms_create_submit))
                    }
                    // While it runs, Cancel stops waiting for it; what became of it is then read from the list.
                    LanternTextButton(onClick = { if (state.busy) model.cancelRequest() else model.closeCreate() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("create_room_cancel")) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}
