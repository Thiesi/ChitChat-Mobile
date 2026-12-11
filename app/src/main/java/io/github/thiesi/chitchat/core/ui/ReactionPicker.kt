package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.MessageReaction
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import io.github.thiesi.chitchat.core.reactions.selectedBy
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton

@Composable
internal fun reactionLabel(emoji: ReactionEmoji): String = stringResource(when (emoji) {
    ReactionEmoji.THUMBS_UP -> R.string.reaction_thumbs_up
    ReactionEmoji.HEART -> R.string.reaction_heart
    ReactionEmoji.LAUGH -> R.string.reaction_laugh
    ReactionEmoji.SURPRISED -> R.string.reaction_surprised
    ReactionEmoji.SAD -> R.string.reaction_sad
    ReactionEmoji.CELEBRATE -> R.string.reaction_celebrate
})

/** Presentation only: the original feature request and ViewModel own all authorization and work. */
@Composable
internal fun MessageReactionPicker(requestKey: Any, messageId: Long, groups: List<MessageReaction>?,
    deleted: Boolean, viewer: Long, busy: Boolean, checked: Boolean, changed: Boolean,
    unknownMessageId: Long?, dialogTag: String, choicesTag: String,
    canCheck: Boolean, canReview: Boolean, error: String?,
    canChoose: (ReactionEmoji, Boolean) -> Boolean, onChoose: (ReactionEmoji, Boolean) -> Unit,
    onCheck: () -> Unit, onReview: () -> Unit, onDismiss: () -> Unit, rateLine: (@Composable (RateLineSlot) -> Unit)? = null) {
    var people by remember(requestKey) { mutableStateOf(false) }
    ChoiceSheet(stringResource(R.string.room_reactions), dialogTag, onDismiss, busy = busy, closeTag = "reaction_close",
        onBack = if (people) ({ people = false }) else null, backLabel = stringResource(R.string.reaction_back), scrolls = false) {
        LazyColumn(Modifier.fillMaxWidth().testTag(choicesTag)) {
            item(key = "status") { Column(Modifier.padding(start = SheetEdge, end = SheetEdge, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // #323b2 (review of a942d9a): the wait line follows the status texts in an unspaced column, its gap
                // above drawn as padding only while it's drawn, so with no notice the picker is identical to main.
                Column { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val quiet = ChitChatTheme.colors.textMuted
                when {
                    unknownMessageId != null -> Text(stringResource(R.string.reaction_unconfirmed) + " " + stringResource(R.string.unsure_check_first))
                    groups == null -> Text(stringResource(R.string.message_actions_unavailable))
                    checked || changed -> Text(stringResource(R.string.reaction_review_needed))
                    // The rows say what they do, and the numbers stand beside them.
                }
                if (deleted) Text(stringResource(R.string.reaction_deleted_removal), color = quiet, style = MaterialTheme.typography.bodyMedium)
                if (busy) Text(stringResource(R.string.reaction_changing))
                }
                // #323b2: the shared mutation wait above the emoji rows (PL); a choice isn't sent or kept.
                rateLine?.invoke(RateLineSlot(PickerLinePadding))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (unknownMessageId != null) LanternOutlinedButton(onClick = onCheck, enabled = canCheck && !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reaction_check_history")) {
                    Text(stringResource(R.string.reaction_check_history))
                }
                else if (checked || changed) LanternOutlinedButton(onClick = onReview, enabled = canReview && !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reaction_review")) {
                    Text(stringResource(R.string.reaction_review))
                }
            } }
            if (people) {
                groups?.forEachIndexed { index, group ->
                    item(key = "group:$index") {
                        val known = ReactionEmoji.entries.firstOrNull { it.value == group.emoji }?.let { reactionLabel(it) }
                        Text(listOfNotNull(group.emoji, known, "· ${group.users.size}").joinToString(" "),
                            Modifier.padding(horizontal = SheetEdge, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    }
                    items(group.users, key = { "person:$index:${it.id}" }) { person ->
                        val name = person.username ?: stringResource(R.string.conversation_unknown_user)
                        Row(Modifier.fillMaxWidth().padding(horizontal = SheetEdge, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pebble(name, person.id, size = 32.dp)
                            Text(name)
                        }
                    }
                }
            } else {
                items(ReactionEmoji.entries, key = { it.name }) { emoji ->
                    val group = groups?.firstOrNull { it.emoji == emoji.value }
                    val mine = group?.selectedBy(viewer) == true
                    val enabled = groups != null && !busy && unknownMessageId == null && !checked && !changed && canChoose(emoji, !mine)
                    val colors = ChitChatTheme.colors
                    Row(Modifier.fillMaxWidth().background(if (mine) colors.signature.copy(alpha = 0.12f) else Color.Transparent)
                        .testTag("reaction_choice:${emoji.name}")
                        .selectable(selected = mine, enabled = enabled, role = Role.Button) { onChoose(emoji, !mine) }
                        .heightIn(min = 52.dp).padding(horizontal = SheetEdge, vertical = 8.dp).alpha(if (enabled) 1f else 0.38f),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (mine) R.string.reaction_remove else R.string.reaction_add,
                            emoji.value, reactionLabel(emoji)), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        val count = group?.users?.size ?: 0
                        if (count > 0) {
                            val spoken = pluralStringResource(R.plurals.reaction_people_count, count, count)
                            Text(count.toString(), Modifier.padding(start = 12.dp).semantics { contentDescription = spoken },
                                color = colors.textMuted, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                if (!groups.isNullOrEmpty()) item(key = "people") {
                    SheetRow(R.drawable.ic_people, stringResource(R.string.reaction_people), { people = true }, "reaction_people", enabled = !busy)
                }
            }
        }
    }
}

private val PickerLinePadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp)
