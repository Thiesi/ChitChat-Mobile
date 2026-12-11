package io.github.thiesi.chitchat.core.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.MessageReaction
import io.github.thiesi.chitchat.core.formatting.MessageInline
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import io.github.thiesi.chitchat.core.reactions.selectedBy
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern

/** Transient UI origin, never saved. Reopening even the same row creates a distinct request. */
internal class MessageActionSelection(val messageId: Long)

/** The sheet's reaction row: the viewer's own reactions are marked, and each emoji is one explicit Add or Remove. */
internal class QuickReactions(val groups: List<MessageReaction>, val viewer: Long, val enabled: Boolean,
    val onChoose: (ReactionEmoji, Boolean) -> Unit)

/**
 * The message actions (modals-restyle.md "Message actions sheet"): which message, the reactions, then what can be done
 * with it. Presentation only: every row calls the caller's own guarded callback.
 */
@Composable
internal fun MessageActions(available: Boolean, canReply: Boolean, canCopy: Boolean,
    onReply: () -> Unit, onCopy: () -> Unit, onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null, canEdit: Boolean = false,
    onDelete: (() -> Unit)? = null, canDelete: Boolean = false,
    /** Someone else's message, as a moderator. */
    onRemove: (() -> Unit)? = null, canRemove: Boolean = false,
    onReactions: (() -> Unit)? = null, canReact: Boolean = false, quickReactions: QuickReactions? = null,
    links: List<MessageInline.Link> = emptyList(), onOpenLink: ((String) -> Unit)? = null,
    /** F5b: the message's file, for Save and Share (no Share for an APK-like file, TL). */
    attachment: io.github.thiesi.chitchat.core.media.AttachmentRef? = null,
    /** Reporting R2: Report…, last, only where the server allows a report (canReportMessage). */
    onReport: (() -> Unit)? = null,
    /** Who sent the message and the full date and time; a bubble shows only the clock. */
    about: String? = null, edited: Boolean = false,
    /** The message's own text, shown as one line, so it's clear which message this is about. */
    excerpt: String? = null,
    /** Every message reaches these here, as only a run's first and last messages show the name and the pebble (P-82). */
    onProfile: (() -> Unit)? = null, canProfile: Boolean = false,
    onAuthor: (() -> Unit)? = null, authorLabel: String = "", canAuthor: Boolean = false) {
    val transfers = LocalFileTransfers.current
    ChoiceSheet(about ?: stringResource(R.string.message_actions), "message_actions", onDismiss,
        // Gone with the message itself: deleted, hidden by an ignore, or another account's.
        subtitle = excerpt?.takeIf { available }?.let { messageExcerpt(it).replace('\n', ' ') }, titleTag = "message_about".takeIf { about != null }) {
        if (edited) SheetNote(stringResource(R.string.message_edited_note))
        if (!available) SheetNote(stringResource(R.string.message_actions_unavailable))
        if (available) quickReactions?.let { QuickReactionRow(it) }
        if (available && !canReply) SheetNote(stringResource(R.string.message_reply_disabled))
        SheetRow(R.drawable.ic_reply, stringResource(R.string.message_reply_action), onReply, "message_reply_action", enabled = available && canReply)
        SheetRow(R.drawable.ic_copy, stringResource(R.string.message_copy_action), onCopy, "message_copy_action", enabled = available && canCopy)
        if (attachment != null && transfers != null) {
            val apk = io.github.thiesi.chitchat.core.media.FileNames.isApkLike(attachment.attachment)
            val photo = attachment.attachment.previewable && !apk
            val usable = available && rememberTransfersUsable(transfers)
            SheetRow(R.drawable.ic_save, stringResource(if (photo) R.string.action_save_photo else R.string.action_save_file),
                { onDismiss(); transfers.save(attachment) }, "message_save_action", enabled = usable)
            if (!apk) SheetRow(R.drawable.ic_share, stringResource(if (photo) R.string.action_share_photo else R.string.action_share_file),
                { onDismiss(); transfers.hand(attachment, io.github.thiesi.chitchat.core.media.TransferPurpose.SHARE) },
                "message_share_action", enabled = usable)
        }
        if (available && links.isNotEmpty() && onOpenLink != null) {
            SheetNote(stringResource(R.string.message_links_disclosure))
            links.forEachIndexed { index, link ->
                // A changed destination retires its pointer/semantics node, rather than
                // updating the handler underneath a press on the previous address.
                key(link.target) {
                    SheetRow(R.drawable.ic_open_external, stringResource(R.string.message_open_link, link.target),
                        { onOpenLink(link.target) }, "message_link:$index")
                }
            }
        }
        onReactions?.let { SheetRow(R.drawable.ic_emoji, stringResource(R.string.room_reactions), it, "message_reactions_action", enabled = available && canReact) }
        onProfile?.let { SheetRow(R.drawable.ic_nav_you, stringResource(R.string.profile_open), it, "message_profile_action", enabled = available && canProfile) }
        onAuthor?.let { SheetRow(R.drawable.ic_mute, authorLabel, it, "message_author_action", enabled = available && canAuthor) }
        onEdit?.let { SheetRow(R.drawable.ic_edit, stringResource(R.string.message_edit_action), it, "message_edit_action", enabled = available && canEdit) }
        onDelete?.let { SheetRow(R.drawable.ic_delete, stringResource(R.string.message_delete_action), it, "message_delete_action",
            enabled = available && canDelete, destructive = true) }
        onRemove?.let { SheetRow(R.drawable.ic_delete, stringResource(R.string.remove_message_action), it, "message_remove_action",
            enabled = available && canRemove, destructive = true) }
        // Enabled even while another report is sending: a tap then explains why, a disabled row wouldn't (PL).
        onReport?.let { SheetRow(R.drawable.ic_report, stringResource(R.string.report_action), it, "message_report_action", enabled = available) }
    }
}

/** Six 48dp targets. The emoji keep one size at every font scale; each one's action is in its description. */
@Composable
private fun QuickReactionRow(quick: QuickReactions) {
    val colors = ChitChatTheme.colors
    val size = with(LocalDensity.current) { 24.dp.toSp() }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("quick_reactions"), horizontalArrangement = Arrangement.SpaceBetween) {
        ReactionEmoji.entries.forEach { emoji ->
            val mine = quick.groups.firstOrNull { it.emoji == emoji.value }?.selectedBy(quick.viewer) == true
            val description = stringResource(if (mine) R.string.reaction_quick_remove else R.string.reaction_quick_add, reactionLabel(emoji))
            Box(Modifier.size(Lantern.target).clip(Lantern.pill)
                .background(if (mine) colors.signature.copy(alpha = 0.12f) else colors.raised)
                .then(if (mine) Modifier.border(1.5.dp, colors.signature, Lantern.pill) else Modifier)
                .selectable(selected = mine, enabled = quick.enabled, role = Role.Button) { quick.onChoose(emoji, !mine) }
                .testTag("quick_reaction:${emoji.name}").alpha(if (quick.enabled) 1f else 0.38f), contentAlignment = Alignment.Center) {
                Text(emoji.value, Modifier.semantics { contentDescription = description }, fontSize = size)
            }
        }
    }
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
