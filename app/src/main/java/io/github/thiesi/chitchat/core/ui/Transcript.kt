package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.conversation.MessageReaction
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import io.github.thiesi.chitchat.core.reactions.selectedBy
import io.github.thiesi.chitchat.core.theme.BubbleShape
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.identityHue
import java.time.LocalDate

/*
 * The room and DM transcript's shared look (transcript-restyle.md). Presentation only: every callback keeps the guards of
 * the screen that passes it, and one message stays one list item, so read proof measures the chit and reactions too.
 */

/** Space around a message: 12dp between runs and 3dp inside one. The lower part holds the chit. */
internal fun Modifier.transcriptSpacing(place: TranscriptPlace): Modifier =
    padding(top = if (place.first) 6.dp else 3.dp, bottom = if (place.last) 6.dp else 0.dp)

/** "Today", "Yesterday" or the date, above the first loaded message of each day. */
@Composable
internal fun DaySeparator(day: LocalDate, preferences: DisplayPreferences?) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> stringResource(R.string.transcript_today)
        today.minusDays(1) -> stringResource(R.string.transcript_yesterday)
        else -> noBreakDate(day, displayLocale(preferences))
    }
    Text(label, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp).semantics { heading() }, textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelMedium, color = ChitChatTheme.colors.textMuted)
}

/** Where the unread messages began when the conversation opened. Neither a read proof nor a cursor. */
@Composable
internal fun NewMessagesLine() {
    val colors = ChitChatTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.weight(1f), color = colors.signature)
        Text(stringResource(R.string.conversation_unread), style = MaterialTheme.typography.labelMedium, color = colors.signatureText)
        HorizontalDivider(Modifier.weight(1f), color = colors.signature)
    }
}

/**
 * The person's picture, or their first letter on their identity color. [muted] is for someone ignored: neither. A [guest]
 * has neither a picture nor a color, and a dashed edge (visual-vocabulary.md).
 */
@Composable
internal fun Pebble(name: String, userId: Long?, modifier: Modifier = Modifier, size: Dp = 32.dp, muted: Boolean = false, guest: Boolean = false) {
    val colors = ChitChatTheme.colors
    val plain = muted || guest || userId == null
    val picture = if (plain) null else profilePicture(userId)
    Box(modifier.size(size).clip(Lantern.person).background(if (plain) colors.raised else identityHue(userId))
        .then(if (guest) Modifier.drawBehind {
            val width = 1.5.dp.toPx()
            drawCircle(colors.fieldLine, (this.size.minDimension - width) / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(width,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
        } else Modifier)
        .clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        if (picture != null) androidx.compose.foundation.Image(picture, contentDescription = null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text(io.github.thiesi.chitchat.feature.profile.profileInitial(name), color = if (plain) colors.textMuted else Lantern.ink,
            style = if (size >= 72.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.labelLarge)
    }
}

/**
 * The gutter beside incoming room messages. The last message of a run shows the pebble, bottom-aligned, inside a 48dp
 * target that reaches 8dp into the screen's side padding; the messages above it keep the space free.
 */
@Composable
internal fun PebbleGutter(name: String, userId: Long?, shown: Boolean, muted: Boolean = false, tag: String = "",
    enabled: Boolean = true, onProfile: (() -> Unit)? = null) {
    Box(Modifier.width(TRANSCRIPT_GUTTER_DP.dp)) {
        if (!shown) return@Box
        if (onProfile == null || userId == null) Pebble(name, userId, muted = muted) else {
            val label = stringResource(R.string.profile_open_person, name)
            Box(Modifier.offset(x = (-8).dp).wrapContentWidth(Alignment.Start, unbounded = true).size(Lantern.target)
                .clip(MaterialTheme.shapes.medium)
                .clickable(enabled = enabled, onClickLabel = stringResource(R.string.profile_open), role = Role.Button, onClick = onProfile)
                .semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.BottomCenter) {
                Pebble(name, userId, muted = muted)
            }
        }
    }
}

/** The sender above a run. It opens the ignore choice where the server and the session allow one. */
@Composable
internal fun SenderName(name: String, tag: String, modifier: Modifier = Modifier, enabled: Boolean = true, onAuthor: (() -> Unit)? = null) {
    val style = MaterialTheme.typography.labelLarge
    if (onAuthor == null) Text(name, modifier.padding(bottom = 4.dp), style = style, fontWeight = FontWeight.SemiBold)
    else {
        val label = stringResource(R.string.ignore_author_actions, name)
        Box(modifier.heightIn(min = 32.dp).clip(MaterialTheme.shapes.extraSmall)
            .clickable(enabled = enabled, role = Role.Button, onClick = onAuthor)
            .testTag(tag).semantics { contentDescription = label }, contentAlignment = Alignment.CenterStart) {
            Text(name, style = style, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** What a bubble looks like: someone else's, your own, or the outline a deleted message leaves. */
internal enum class BubbleKind { INCOMING, OWN, DELETED }

/** Extra choices TalkBack offers on a message, beside the tap that opens its actions. */
internal class MessageShortcut(val label: String, val run: () -> Unit)

/**
 * One message. No tail: the last bubble of a run carries the chit, a 9dp dot in the bubble's color at the speaker's corner.
 * The whole bubble is the 48dp message-actions target; buttons inside it keep their own taps. It's one TalkBack node that
 * reads [sender], the text, the time and the state (A-06), so nothing merged into it may set a content description: that
 * would replace the message.
 */
@Composable
internal fun MessageBubble(sender: String, kind: BubbleKind, last: Boolean, maxWidth: Dp, modifier: Modifier = Modifier, marked: Boolean = false,
    onActions: (() -> Unit)? = null, shortcuts: List<MessageShortcut> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
    val colors = ChitChatTheme.colors
    val fill = if (kind == BubbleKind.OWN) colors.outgoing else colors.raised
    val ink = when (kind) { BubbleKind.OWN -> colors.onOutgoing; BubbleKind.INCOMING -> colors.text; BubbleKind.DELETED -> colors.textMuted }
    val outline = colors.fieldLine
    val actionsLabel = stringResource(R.string.message_actions)
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(modifier.widthIn(max = maxWidth).heightIn(min = Lantern.target)
            .then(when {
                kind == BubbleKind.DELETED -> Modifier.drawBehind {
                    drawRoundRect(outline, cornerRadius = CornerRadius(minOf(20.dp.toPx(), size.height / 2)),
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
                }
                last -> Modifier.drawBehind {
                    val atEnd = (kind == BubbleKind.OWN) == (layoutDirection == LayoutDirection.Ltr)
                    drawCircle(fill, radius = 4.5.dp.toPx(), center = Offset(
                        if (atEnd) size.width - 1.dp.toPx() else 1.dp.toPx(), size.height - 1.dp.toPx()))
                }
                else -> Modifier
            })
            .clip(BubbleShape)
            .then(if (kind == BubbleKind.DELETED) Modifier else Modifier.background(fill))
            .then(if (marked) Modifier.border(Lantern.selectedEdge, colors.unsureLine, BubbleShape) else Modifier)
            .then(if (onActions != null) Modifier.combinedClickable(onClickLabel = actionsLabel, onLongClickLabel = actionsLabel,
                onClick = onActions, onLongClick = onActions) else Modifier)
            .then(if (shortcuts.isNotEmpty()) Modifier.semantics {
                customActions = shortcuts.map { CustomAccessibilityAction(it.label) { it.run(); true } }
            } else Modifier)
            .semantics(mergeDescendants = true) { text = AnnotatedString(sender) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), content = content)
    }
}

/** The line under a message's text: the time, then "edited" and "read" where they apply. */
@Composable
internal fun ColumnScope.BubbleCaption(createdAt: String, preferences: DisplayPreferences?, edited: Boolean,
    own: Boolean, read: Boolean = false, alignment: Alignment.Horizontal = Alignment.End) {
    val parts = listOfNotNull(messageClock(createdAt, preferences), stringResource(R.string.conversation_edited).takeIf { edited },
        stringResource(R.string.dm_read).takeIf { read })
    Text(parts.joinToString(" · "), Modifier.align(alignment),
        style = MaterialTheme.typography.bodySmall, color = if (own) ChitChatTheme.colors.onOutgoing else ChitChatTheme.colors.textMuted)
}

/** A `/me` line or a server notice: no bubble, but the same actions as any message. */
@Composable
internal fun MessageLine(modifier: Modifier = Modifier, centered: Boolean = false, marked: Boolean = false,
    onActions: (() -> Unit)? = null, shortcuts: List<MessageShortcut> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
    val colors = ChitChatTheme.colors
    val actionsLabel = stringResource(R.string.message_actions)
    Box(modifier.heightIn(min = Lantern.target).clip(BubbleShape)
        .then(if (marked) Modifier.border(Lantern.selectedEdge, colors.unsureLine, BubbleShape) else Modifier)
        .then(if (onActions != null) Modifier.combinedClickable(onClickLabel = actionsLabel, onLongClickLabel = actionsLabel,
            onClick = onActions, onLongClick = onActions) else Modifier)
        .then(if (shortcuts.isNotEmpty()) Modifier.semantics {
            customActions = shortcuts.map { CustomAccessibilityAction(it.label) { it.run(); true } }
        } else Modifier)
        .padding(horizontal = if (marked || centered) 14.dp else 0.dp, vertical = 8.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        CompositionLocalProvider(LocalContentColor provides colors.textMuted) {
            androidx.compose.material3.ProvideTextStyle(if (centered) MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center)
                else MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
            }
        }
    }
}

/** Reactions under a message: 32dp pills in 48dp targets. A tap opens the explicit Add/Remove choice and sends nothing. */
@Composable
internal fun ReactionChips(reactions: List<MessageReaction>, viewer: Long, tag: String, enabled: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier) {
    if (reactions.isEmpty()) return
    val colors = ChitChatTheme.colors
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        reactions.forEachIndexed { index, group ->
            val emoji = ReactionEmoji.fromValue(group.emoji)
            val label = if (emoji != null) reactionLabel(emoji) else group.emoji
            val description = pluralStringResource(R.plurals.reaction_chip_description, group.users.size, label, group.users.size)
            val mine = group.selectedBy(viewer)
            Box(Modifier.heightIn(min = Lantern.target).widthIn(min = Lantern.target).clip(Lantern.pill)
                .selectable(selected = mine, enabled = enabled, role = Role.Button, onClick = onClick)
                .testTag("$tag:$index").semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                Row(Modifier.heightIn(min = 32.dp)
                    .background(if (mine) colors.signature.copy(alpha = 0.12f).compositeOver(colors.surface) else colors.surface, Lantern.pill)
                    .border(if (mine) 1.5.dp else Lantern.quietEdge, if (mine) colors.signature else colors.line, Lantern.pill)
                    .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${group.emoji} ${group.users.size}", style = MaterialTheme.typography.labelLarge, color = colors.text, maxLines = 1,
                        overflow = TextOverflow.Visible)
                }
            }
        }
    }
}
