package io.github.thiesi.chitchat.core.ui

import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Constraints

/** Presentation only. Owner-specific canonical requests, authorization and jobs stay in the VM.
 * Private text is not saved or logged; intentionally no generated content string representation.
 */
internal class AuthorDialogPresentation(val kind: AuthorChangeKind, val body: String, val originalBody: String,
    val validationText: String?, val checked: Boolean, val pendingMessageId: Long?, val recovery: Boolean = false)

@Composable
internal fun MessageAuthorChangeDialog(dialog: AuthorDialogPresentation, targetCurrent: Boolean, available: Boolean,
    busy: Boolean, onChange: (String) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit,
    canConfirm: Boolean = available, currentPreview: String? = null, error: String? = null,
    rateLine: (@Composable (RateLineSlot) -> Unit)? = null) {
    val editing = dialog.kind == AuthorChangeKind.EDIT
    if (editing) {
        // A floating alert can pan its footer beneath the IME when large text makes the form tall.
        // This complex editor owns a full native dialog window and consumes insets exactly once.
        // Keep one editor node through IME resize; short, wide windows place actions beside it.
        Dialog(onDismissRequest = { if (!busy) onDismiss() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize().testTag("author_change_dialog"), color = MaterialTheme.colorScheme.surface) {
                BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val compact = maxHeight < 200.dp && maxWidth >= 400.dp
                    // #323b2 (TL, PL after the re-J on a942d9a): the wait line sits in the body directly after the field,
                    // brought into view whenever it appears or a tap is refused (no focus or caret change). In compact a
                    // refusal also hides the keyboard (a plain hide, focus kept, as the composer's rule b), so the line shows
                    // beside the field. Opening with a known wait brings it into view but leaves the keyboard alone.
                    val lineRequester = androidx.compose.runtime.remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                    val lineScope = androidx.compose.runtime.rememberCoroutineScope()
                    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                    val currentCompact by androidx.compose.runtime.rememberUpdatedState(compact)
                    // A reveal asked for before the line is laid out (the dialog opening with a known wait: run 45439159759
                    // left it below the fold) waits for the line's own positioning, then runs once.
                    val revealPending = androidx.compose.runtime.remember { booleanArrayOf(false) }
                    val editLine: (@Composable () -> Unit)? = rateLine?.let { line -> {
                        line(RateLineSlot(EditLinePadding, Modifier.bringIntoViewRequester(lineRequester).onGloballyPositioned {
                            if (revealPending[0] && it.size.height > 1) {
                                revealPending[0] = false
                                lineScope.launch { lineRequester.bringIntoView() }
                            }
                        }) { initial ->
                            if (currentCompact && !initial) keyboard?.hide()
                            // Only the opening waits for positioning; later reveals act on a laid-out line, and a lingering
                            // flag would scroll on some unrelated relayout (typing) later.
                            if (initial) revealPending[0] = true
                            lineScope.launch { lineRequester.bringIntoView() }
                        })
                    } }
                    AuthorEditorLayout(compact) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.message_edit_action), style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() })
                        AuthorChangeText(dialog, targetCurrent, available, busy, onChange, currentPreview, error, compact, editLine)
                    }
                    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LanternTextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                        AuthorConfirm(dialog, canConfirm && !busy, onConfirm, compact)
                    }
                    }
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, modifier = Modifier.testTag("author_change_dialog").lanternDialogEdge(),
            title = { Text(stringResource(R.string.author_delete_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                // #323b2 (PL J, TL): the delete dialog's wait line is the first item of its text, read after the title. Its
                // gap below is drawn padding, and the text keeps main's spaced column, so with no notice nothing moves.
                rateLine?.invoke(RateLineSlot(DeleteLinePadding))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AuthorChangeText(dialog, targetCurrent, available, busy, onChange, currentPreview, error)
                }
            } },
            confirmButton = { AuthorConfirm(dialog, canConfirm && !busy, onConfirm) },
            dismissButton = { LanternTextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } })
    }
}

/**
 * #323b2: how a dialog draws its wait line. [padding] is applied only while the line is drawn, so an empty carrier adds
 * nothing and the dialog matches main (PL re-J); [modifier] and [onShown] let the dialog bring the line into view.
 */
internal class RateLineSlot(val padding: androidx.compose.foundation.layout.PaddingValues, val modifier: Modifier = Modifier,
    val onShown: ((initial: Boolean) -> Unit)? = null)

private val EditLinePadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp)
private val DeleteLinePadding = androidx.compose.foundation.layout.PaddingValues(bottom = 8.dp)

/** Measure each slot once without moving/recreating the focused field when the IME changes height. */
@Composable
private fun AuthorEditorLayout(compact: Boolean, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxSize()) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val actions = children[1].measure(Constraints(maxWidth = if (compact) width / 2 else width, maxHeight = height))
        val bodyWidth = if (compact) width - actions.width else width
        val bodyHeight = if (compact) height else (height - actions.height).coerceAtLeast(0)
        val body = children[0].measure(Constraints.fixed(bodyWidth, bodyHeight))
        layout(width, height) {
            body.placeRelative(0, 0)
            actions.placeRelative(width - actions.width, if (compact) 0 else height - actions.height)
        }
    }
}

@Composable
private fun AuthorChangeText(dialog: AuthorDialogPresentation, targetCurrent: Boolean, available: Boolean,
    busy: Boolean, onChange: (String) -> Unit, currentPreview: String?, error: String?, compact: Boolean = false,
    rateLine: (@Composable () -> Unit)? = null) {
    val editing = dialog.kind == AuthorChangeKind.EDIT
    val pending = dialog.pendingMessageId
    Text(stringResource(R.string.author_retention))
    if (pending != null) Text(stringResource(R.string.author_unconfirmed) + " " + stringResource(R.string.unsure_check_first))
    if (editing && (pending != null || dialog.checked)) Text(stringResource(R.string.author_proposal_retained))
    if (dialog.checked) Text(if (currentPreview == null) stringResource(R.string.author_current_unavailable)
        else stringResource(R.string.author_current_message, messageExcerpt(currentPreview)))
    if (editing && (targetCurrent || pending != null || dialog.checked)) {
        // #70/#284 (PL, TL 2026-11-23): a state change never gives focus or brings up the keyboard by itself. A read-only
        // body (unknown, checked) holds no input focus: focus clears on the same transition that makes it read-only, so
        // the keyboard closes once, as before. Review then makes it editable without focus; only a tap on it focuses it.
        // Otherwise Review restarted the focused field's input session, the keyboard came up unasked and Save moved
        // under the next tap. The initial open is unchanged. Input focus only: accessibility focus isn't touched.
        val focus = LocalFocusManager.current
        val readOnly = !available
        // canFocus = false keeps a read-only body from taking focus; the clear below drops focus it already holds, on the
        // read-only transition itself. It's a plain clear (no moveFocus), so no other node takes input focus. It stays
        // because a canFocus change isn't guaranteed to release focus that's already held.
        LaunchedEffect(readOnly) { if (readOnly) focus.clearFocus() }
        // #323b2: the field and the wait line directly after it share an unspaced column; the line's gap is drawn padding,
        // so with no notice the body is exactly main's.
        Column {
            MessageInput(dialog.body, onChange, !busy,
                stringResource(if (pending != null || dialog.checked) R.string.author_proposed_text else R.string.author_edit_body), compact,
                Modifier.fillMaxWidth().focusProperties { canFocus = !readOnly }.testTag("author_edit_body"), readOnly = readOnly)
            rateLine?.invoke()
        }
        Text(stringResource(R.string.author_character_count, dialog.body.codePointCount(0, dialog.body.length)))
    } else if (!targetCurrent) Column { Text(stringResource(R.string.message_actions_unavailable)); rateLine?.invoke() }
    else if (pending == null) Text(messageExcerpt(dialog.originalBody))
    error?.let { Text(it) }
    dialog.validationText?.let { Text(it) }
    if (busy) Text(stringResource(R.string.author_working))
    else if (targetCurrent && !available && pending == null && !dialog.checked) Text(stringResource(R.string.author_temporarily_unavailable))
}

@Composable
private fun AuthorConfirm(dialog: AuthorDialogPresentation, enabled: Boolean, onConfirm: () -> Unit, compact: Boolean = false) {
    val pending = dialog.pendingMessageId
    LanternTextButton(onClick = onConfirm, enabled = enabled,
        modifier = Modifier.testTag(if (pending != null) "author_check_history" else "author_change_confirm")) {
        val label = stringResource(when {
            pending != null -> R.string.author_check_history
            dialog.checked -> R.string.author_review_edit
            dialog.kind == AuthorChangeKind.EDIT -> R.string.author_save
            else -> R.string.author_delete_confirm
        })
        if (dialog.kind == AuthorChangeKind.EDIT && dialog.recovery && !compact) {
            // #70/#284 (PL ruling B, 2026-11-23): on the recovery path (from the transition into unknown until the dialog
            // closes) the confirm keeps the width of the widest recovery label, so the action row keeps one arrangement
            // across Check, Review and Save. At 150% and 200% "Review proposed edit" stacked under Cancel while "Save edit"
            // fit beside it, so the row reflowed on Review and a tap aimed at Review landed between the buttons. A first edit keeps
            // today's arrangement. The sizing labels are invisible and silent; the visible one is end-aligned and read.
            // Not in the compact layout (PL J, 2026-11-23): it exists only while the keyboard is up, which on the recovery
            // path means editing after Review, always "Save edit". There the actions get half the width, and the reserved
            // label pushed "Save edit" onto a second line that the shortened window can't show.
            Box(contentAlignment = androidx.compose.ui.Alignment.CenterEnd) {
                for (sizing in listOf(R.string.author_check_history, R.string.author_review_edit, R.string.author_save))
                    Text(stringResource(sizing), Modifier.alpha(0f).clearAndSetSemantics { })
                Text(label)
            }
        } else if (pending == null && !dialog.checked && dialog.kind == AuthorChangeKind.DELETE) DestructiveLabel(label, enabled)
        else Text(label)
    }
}
