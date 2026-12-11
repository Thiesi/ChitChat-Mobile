package io.github.thiesi.chitchat.core.ui

import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.formatting.MessageInline

/** Transient UI origin, never saved. Reopening even the same row creates a distinct request. */
internal class MessageActionSelection(val messageId: Long)

@Composable
internal fun MessageActions(available: Boolean, canReply: Boolean, canCopy: Boolean,
    onReply: () -> Unit, onCopy: () -> Unit, onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null, canEdit: Boolean = false,
    onDelete: (() -> Unit)? = null, canDelete: Boolean = false,
    onReactions: (() -> Unit)? = null, canReact: Boolean = false,
    links: List<MessageInline.Link> = emptyList(), onOpenLink: ((String) -> Unit)? = null,
    /** F5b: the message's file, for Save and Share (no Share for an APK-like file, TL). */
    attachment: io.github.thiesi.chitchat.core.media.AttachmentRef? = null,
    /** Reporting R2: Report… after Copy and Save/Share, only where the server allows a report (canReportMessage). */
    onReport: (() -> Unit)? = null,
    /** Who sent the message and the full date and time; a bubble shows only the clock. */
    about: String? = null, edited: Boolean = false,
    /** Every message reaches these here, as only a run's first and last messages show the name and the pebble (P-82). */
    onProfile: (() -> Unit)? = null, canProfile: Boolean = false,
    onAuthor: (() -> Unit)? = null, authorLabel: String = "", canAuthor: Boolean = false) {
    val transfers = LocalFileTransfers.current
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("message_actions").lanternDialogEdge(),
        title = { Text(stringResource(R.string.message_actions)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            about?.let { Text(it, Modifier.testTag("message_about"), style = MaterialTheme.typography.bodyMedium) }
            if (edited) Text(stringResource(R.string.message_edited_note), style = MaterialTheme.typography.bodySmall)
            if (!available) Text(stringResource(R.string.message_actions_unavailable))
            else if (!canReply) Text(stringResource(R.string.message_reply_disabled))
            LanternTextButton(onClick = onReply, enabled = available && canReply,
                modifier = Modifier.fillMaxWidth().testTag("message_reply_action")) {
                Text(stringResource(R.string.message_reply_action))
            }
            LanternTextButton(onClick = onCopy, enabled = available && canCopy,
                modifier = Modifier.fillMaxWidth().testTag("message_copy_action")) {
                Text(stringResource(R.string.message_copy_action))
            }
            if (attachment != null && transfers != null) {
                val apk = io.github.thiesi.chitchat.core.media.FileNames.isApkLike(attachment.attachment)
                val photo = attachment.attachment.previewable && !apk
                val usable = available && rememberTransfersUsable(transfers)
                LanternTextButton(onClick = { onDismiss(); transfers.save(attachment) }, enabled = usable,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_save_action")) {
                    Text(stringResource(if (photo) R.string.action_save_photo else R.string.action_save_file))
                }
                if (!apk) LanternTextButton(onClick = { onDismiss(); transfers.hand(attachment, io.github.thiesi.chitchat.core.media.TransferPurpose.SHARE) },
                    enabled = usable, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_share_action")) {
                    Text(stringResource(if (photo) R.string.action_share_photo else R.string.action_share_file))
                }
            }
            onProfile?.let { action ->
                LanternTextButton(onClick = action, enabled = available && canProfile,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_profile_action")) {
                    Text(stringResource(R.string.profile_open))
                }
            }
            onAuthor?.let { action ->
                LanternTextButton(onClick = action, enabled = available && canAuthor,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_author_action")) {
                    Text(authorLabel)
                }
            }
            // Enabled even while another report is sending: a tap then explains why, a disabled row wouldn't (PL).
            onReport?.let { report ->
                LanternTextButton(onClick = report, enabled = available,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_report_action")) {
                    Text(stringResource(R.string.report_action))
                }
            }
            onEdit?.let { action ->
                LanternTextButton(onClick = action, enabled = available && canEdit,
                    modifier = Modifier.fillMaxWidth().testTag("message_edit_action")) {
                    Text(stringResource(R.string.message_edit_action))
                }
            }
            onDelete?.let { action ->
                LanternTextButton(onClick = action, enabled = available && canDelete,
                    modifier = Modifier.fillMaxWidth().testTag("message_delete_action")) {
                    Text(stringResource(R.string.message_delete_action))
                }
            }
            onReactions?.let { action ->
                LanternTextButton(onClick = action, enabled = available && canReact,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_reactions_action")) {
                    Text(stringResource(R.string.room_reactions))
                }
            }
            if (available && links.isNotEmpty() && onOpenLink != null) {
                Text(stringResource(R.string.message_links_disclosure))
                links.forEachIndexed { index, link ->
                    // A changed destination retires its pointer/semantics node, rather than
                    // updating the handler underneath a press on the previous address.
                    key(link.target) {
                        LanternTextButton(onClick = { onOpenLink(link.target) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("message_link:$index")) {
                            Text(stringResource(R.string.message_open_link, link.target))
                        }
                    }
                }
            }
        } },
        confirmButton = { LanternTextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

/** Explicit user export only. Do not copy automatically, log contents, or clear another app's clip. */
internal fun copyMessage(context: Context, text: String) {
    val clip = ClipData.newPlainText(context.getString(R.string.app_name), text).apply {
        description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    val copied = try {
        val manager = context.getSystemService(ClipboardManager::class.java)
        if (manager == null) false else { manager.setPrimaryClip(clip); true }
    } catch (_: SecurityException) { false }
    if (!copied || Build.VERSION.SDK_INT < 33) Toast.makeText(context,
        if (copied) R.string.message_copied else R.string.message_copy_failed, Toast.LENGTH_SHORT).show()
}
