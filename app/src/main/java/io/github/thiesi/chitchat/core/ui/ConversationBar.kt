package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme

/**
 * What the top bar says about the conversation on show. [entryId] is the navigation entry it belongs to: the bar ignores
 * a report from any other entry, so a leaving screen never names the next one. [identity] is the room's or person's ID.
 */
internal data class ConversationBar(val entryId: String, val name: String, val subtitle: String?, val identity: Long,
    val room: Boolean, val lively: Boolean, val onDetails: () -> Unit) {
    override fun toString() = "ConversationBar"
}

/** Holds the current conversation's bar. Only the latest reporter counts, and a leaving screen clears only its own. */
internal class ConversationBarHolder {
    private var owner: Any? = null
    var current by mutableStateOf<ConversationBar?>(null)
        private set

    fun report(token: Any, bar: ConversationBar?) { owner = token; current = bar }
    fun clear(token: Any) { if (owner === token) { owner = null; current = null } }
}

internal val LocalConversationBar = compositionLocalOf<ConversationBarHolder?> { null }

/** A conversation names itself in the top bar. A null [name] (nothing loaded yet) keeps the bar's generic title. */
@Composable
internal fun ReportConversationBar(entryId: String, name: String?, subtitle: String?, identity: Long, room: Boolean,
    lively: Boolean = false, onDetails: () -> Unit) {
    val holder = LocalConversationBar.current ?: return
    val token = remember { Any() }
    val details by rememberUpdatedState(onDetails)
    val open = remember { { details() } } // Stable, so an unchanged report never redraws the bar.
    SideEffect { holder.report(token, name?.let { ConversationBar(entryId, it, subtitle, identity, room, lively, open) }) }
    DisposableEffect(holder) { onDispose { holder.clear(token) } }
}

/**
 * The bar's title for a conversation: the room's tile or the person's, the name and one line about it. A tap opens its
 * details. A name is somebody's own text of any length, so it ends in an ellipsis after two lines; TalkBack reads it whole.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationBarTitle(bar: ConversationBar) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .clickable(role = Role.Button, onClickLabel = stringResource(if (bar.room) R.string.conversation_details else R.string.dm_details),
            onClick = bar.onDetails)
        .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight).padding(horizontal = 8.dp).testTag("conversation_header"),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (bar.room) RoomLantern(bar.name, bar.identity, size = 36.dp, lively = bar.lively)
        else Pebble(bar.name, bar.identity, size = 36.dp)
        Column(Modifier.weight(1f)) {
            Text(bar.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            bar.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ChitChatTheme.colors.textMuted,
                maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}
