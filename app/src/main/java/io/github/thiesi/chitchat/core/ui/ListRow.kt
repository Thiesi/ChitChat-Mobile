package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.identityHue
import io.github.thiesi.chitchat.feature.profile.profileInitial

/*
 * The one row that the room, direct message and activity lists share (lists-restyle.md): an identity, a name with a muted
 * line under it, and a time above the badges. Presentation only; the screen keeps every guard.
 */

/** A list section's label. */
@Composable
internal fun ListSection(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge, color = ChitChatTheme.colors.textMuted)
}

/**
 * [description] is what TalkBack reads for the whole row, because the visible order (name, line, time, badge) isn't the
 * order it makes sense in. At large text the two lines may each take a second line, since less of them fits,
 * and the time and badges stand under them: beside them, a long date would leave the name a few letters.
 * [wholeLine] gives the line one more, where its end matters (until when someone is muted, since when they've been here).
 */
@Composable
internal fun ListRow(name: String, secondary: AnnotatedString?, description: String, tag: String, modifier: Modifier = Modifier,
    time: String? = null, wholeLine: Boolean = false, enabled: Boolean = true, onLongClickLabel: String? = null, onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit, badges: (@Composable () -> Unit)? = null, identity: @Composable () -> Unit) {
    val colors = ChitChatTheme.colors
    val large = LocalDensity.current.fontScale > 1.3f
    val lines = if (large) 2 else 1
    val timeText: @Composable () -> Unit = {
        if (time != null) Text(time, style = MaterialTheme.typography.labelMedium, color = colors.textMuted, maxLines = 1)
    }
    Row(modifier.fillMaxWidth().combinedClickable(enabled = enabled, role = Role.Button, onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick, onClick = onClick)
        .testTag(tag).semantics(mergeDescendants = true) { contentDescription = description }
        .heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        identity()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = lines,
                overflow = TextOverflow.Ellipsis)
            if (!secondary.isNullOrEmpty()) Text(secondary, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted,
                maxLines = if (wholeLine) lines + 1 else lines, overflow = TextOverflow.Ellipsis)
            if (large && (time != null || badges != null)) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                timeText()
                if (badges != null) Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) { badges() }
            }
        }
        if (!large && (time != null || badges != null)) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            timeText()
            if (badges != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { badges() }
        }
    }
}

/** A mention that hasn't been seen: a marker beside the unread count, never a count of its own. */
@Composable
internal fun MentionMark(tag: String) = CountBadge(Modifier.testTag(tag), mention = true) { Text("@") }

/**
 * A room's tile: its first letter on its identity color. [lively] adds the honey glow (visual-vocabulary.md) and is only
 * ever used beside the words "here now"; [locked] marks a private room.
 */
@Composable
internal fun RoomLantern(name: String, roomId: Long, modifier: Modifier = Modifier, size: Dp = 48.dp, lively: Boolean = false, locked: Boolean = false) {
    val colors = ChitChatTheme.colors
    Box(modifier.size(size).clearAndSetSemantics { }) {
        Box(Modifier.matchParentSize()
            .then(if (lively) Modifier.drawBehind {
                ring(7.dp, colors.presence.copy(alpha = 0.24f))
                ring(4.dp, colors.presence)
                ring(2.dp, colors.ground)
            } else Modifier)
            .background(identityHue(roomId), Lantern.room), contentAlignment = Alignment.Center) {
            Text(profileInitial(name), style = MaterialTheme.typography.titleMedium, color = Lantern.ink)
        }
        if (locked) Box(Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp).size(20.dp).background(colors.ground, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, Modifier.size(14.dp), tint = colors.text)
        }
    }
}

/** The tile's own shape, [spread] larger on every side. */
private fun DrawScope.ring(spread: Dp, color: Color) {
    val by = spread.toPx()
    val outline = Lantern.room.createOutline(Size(size.width + 2 * by, size.height + 2 * by), layoutDirection, this)
    translate(-by, -by) { drawOutline(outline, color) }
}

/** The unread count's text, capped as the server caps it. */
internal fun unreadText(count: Int): String = if (count >= 100) "99+" else count.toString()
