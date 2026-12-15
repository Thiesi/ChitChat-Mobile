package io.github.thiesi.chitchat.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.moderation.MODERATION_REASON_MAX
import io.github.thiesi.chitchat.core.moderation.moderationReasonTooLong
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogTextArea
import io.github.thiesi.chitchat.core.ui.DialogTextCounter
import io.github.thiesi.chitchat.core.ui.FormDialog
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.LocalFormDialogCaret
import io.github.thiesi.chitchat.core.ui.messageExcerpt

/**
 * A moderator takes someone else's room message away (moderation.md). The request, its canonical row and its uncertainty are
 * the conversation's own author changes; only the words and the optional reason differ. [unsure]: the answer got lost, and
 * the only way on is to look at the message.
 */
@Composable
internal fun RemoveMessageDialog(dialog: RoomAuthorDialog, name: String, targetCurrent: Boolean, unsure: Boolean, busy: Boolean, canConfirm: Boolean,
    error: String?, onReason: (String) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.remove_message_title)
    FormDialog(onDismissRequest = { if (!busy) onDismiss() }, dismissOnOutsideTap = false,
        modifier = Modifier.lanternDialogEdge().semantics { paneTitle = title }.testTag("remove_message_dialog"),
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        body = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    unsure -> Text(stringResource(R.string.author_unconfirmed) + " " + stringResource(R.string.unsure_check_first), Modifier.testTag("remove_message_unsure"))
                    !targetCurrent -> Text(stringResource(R.string.message_actions_unavailable))
                    else -> {
                        Text(stringResource(R.string.remove_message_body, name))
                        dialog.request.original.body?.takeIf { it.isNotBlank() }?.let {
                            Text(stringResource(R.string.remove_message_quote, messageExcerpt(it)), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted) }
                        Reason(dialog, name, !busy, onReason)
                    }
                }
                error?.let { InlineError(it) }
            }
        },
        dismissButton = { LanternTextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("remove_message_cancel")) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            val enabled = canConfirm && !busy && (unsure || !moderationReasonTooLong(dialog.body))
            LanternTextButton(onClick = onConfirm, enabled = enabled, modifier = Modifier.testTag("remove_message_confirm")) {
                if (unsure) Text(stringResource(R.string.author_check_history))
                else Text(stringResource(R.string.remove_message_confirm), color = if (enabled) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted)
            }
        })
}

@Composable
private fun Reason(dialog: RoomAuthorDialog, name: String, enabled: Boolean, onReason: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val caret = LocalFormDialogCaret.current
    DisposableEffect(caret) { onDispose { caret?.publishLabel(null) } }
    Text(stringResource(R.string.moderation_reason_optional), style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.onGloballyPositioned { caret?.publishLabel(it) })
    // The field's own value: one read back through the model lags a frame and would move the caret. Memory only.
    var field by remember(dialog.request) { mutableStateOf(TextFieldValue(dialog.body, TextRange(dialog.body.length))) }
    DialogTextArea(field, { changed -> field = changed; onReason(changed.text) }, enabled = enabled, tag = "remove_message_reason")
    val count = ReportDetails.length(dialog.body)
    DialogTextCounter(stringResource(R.string.moderation_reason_counter, count, MODERATION_REASON_MAX),
        stringResource(R.string.moderation_reason_too_long, count, MODERATION_REASON_MAX), moderationReasonTooLong(dialog.body), "remove_message_counter")
    Text(stringResource(R.string.moderation_reason_private, name), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
}
