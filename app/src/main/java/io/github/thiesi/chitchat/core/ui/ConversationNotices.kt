package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
