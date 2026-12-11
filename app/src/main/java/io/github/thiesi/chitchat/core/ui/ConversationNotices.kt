package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import kotlinx.coroutines.delay

/** Something the app can't be sure of, with the person's way to find out: a warning block, or [plain] lines in Details. */
@Composable
internal fun UnsureNotice(lead: String, body: String, plain: Boolean, actions: @Composable () -> Unit) {
    if (plain) {
        Text(lead, fontWeight = FontWeight.SemiBold)
        Text(body)
        actions()
    } else WarningNotice(lead, body, Modifier.padding(vertical = 4.dp).clip(MaterialTheme.shapes.medium), actions = actions)
}

/** Whether any of the message with [key] is in view. Someone reading the newest message needs no way to it, however long it is. */
@Composable
internal fun rememberInView(timeline: LazyListState, key: Any): Boolean {
    val inView by remember(timeline, key) { derivedStateOf { timeline.layoutInfo.visibleItemsInfo.any { it.key == key } } }
    return inView
}

/**
 * The keyboard, a reply or a notice takes its space from the messages' lower end. A list that was at its very end stays
 * there; anywhere else, what's being read keeps its place. Never against a scroll that's under way.
 */
@Composable
internal fun StayAtEnd(timeline: LazyListState) = LaunchedEffect(timeline) {
    var height = 0
    var atEnd = false
    snapshotFlow { timeline.layoutInfo.viewportSize.height to timeline.canScrollForward }.collect { (now, more) ->
        // At the start of the next frame: a change can be collected while the list is being measured, where scrolling it fails.
        if (atEnd && more && now < height) withFrameNanos {
            val lost = height - timeline.layoutInfo.viewportSize.height
            if (lost > 0 && timeline.canScrollForward && !timeline.isScrollInProgress) timeline.dispatchRawDelta(lost.toFloat())
        }
        height = timeline.layoutInfo.viewportSize.height
        atEnd = !timeline.canScrollForward
    }
}

/**
 * The room a list keeps after its last message while that isn't the newest one: the pill stays there at the very end too,
 * and without this it would cover the message and take its taps.
 */
@Composable
internal fun jumpPillSpace(): Dp = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() + 16.dp }
    .coerceAtLeast(40.dp) + 16.dp

/** How long the newest message must be out of view before the pill shows, so following a new message never flashes it. */
private const val JUMP_PILL_DELAY_MS = 300L

/**
 * The way back to the newest message, over the messages' lower end. It's the same explicit action as in Details and never
 * proof of reading: it shows only while the newest message's end isn't in view.
 */
@Composable
internal fun JumpToLatestPill(away: Boolean, newMessages: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(away) { if (away) delay(JUMP_PILL_DELAY_MS); shown = away }
    if (!shown || !away) return
    val colors = ChitChatTheme.colors
    Surface(onClick, modifier.testTag("jump_to_latest"), enabled = enabled, shape = Lantern.pill, color = colors.surface,
        contentColor = colors.signatureText, shadowElevation = 2.dp, border = BorderStroke(1.dp, colors.line)) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(if (newMessages) R.string.jump_pill_new else R.string.jump_pill_latest), style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = null, Modifier.size(20.dp))
        }
    }
}
