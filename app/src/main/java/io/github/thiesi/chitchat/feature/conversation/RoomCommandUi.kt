package io.github.thiesi.chitchat.feature.conversation

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.RoomCommand
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.SheetEdge

@StringRes
internal fun RoomCommand.usage(): Int = when (this) {
    RoomCommand.ME -> R.string.command_me
    RoomCommand.PING -> R.string.command_ping
    RoomCommand.DM -> R.string.command_dm
    RoomCommand.TOPIC -> R.string.command_topic
    RoomCommand.SHRUG -> R.string.command_shrug
    RoomCommand.HELP -> R.string.command_help
}

@StringRes
internal fun RoomCommand.meaning(): Int = when (this) {
    RoomCommand.ME -> R.string.command_me_meaning
    RoomCommand.PING -> R.string.command_ping_meaning
    RoomCommand.DM -> R.string.command_dm_meaning
    RoomCommand.TOPIC -> R.string.command_topic_meaning
    RoomCommand.SHRUG -> R.string.command_shrug_meaning
    RoomCommand.HELP -> R.string.command_help_meaning
}

/** Above the message field while it holds only `/` and the start of a command. A tap writes the command; it never sends. */
@Composable
internal fun CommandSuggestions(commands: List<RoomCommand>, onPick: (RoomCommand) -> Unit) {
    val colors = ChitChatTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        .testTag("command_choices"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        commands.forEach { command ->
            val usage = stringResource(command.usage())
            val spoken = stringResource(R.string.command_spoken, usage, stringResource(command.meaning()))
            LanternTextButton(onClick = { onPick(command) }, Modifier.heightIn(min = 48.dp).testTag("command:${command.word}")
                .semantics { contentDescription = spoken }, shape = Lantern.pill, border = BorderStroke(1.dp, colors.boundary),
                colors = ButtonDefaults.textButtonColors(containerColor = colors.raised, contentColor = colors.text),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                Text(usage, Modifier.clearAndSetSemantics {}, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Commands and formatting: what this person can use in this room, and how messages are formatted. */
@Composable
internal fun RoomHelpSheet(commands: List<RoomCommand>, onClose: () -> Unit) {
    ChoiceSheet(stringResource(R.string.command_help_title), "command_help", onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = SheetEdge, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            commands.forEach { Explained(stringResource(it.usage()), stringResource(it.meaning())) }
            Text(stringResource(R.string.command_help_formatting), Modifier.padding(top = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            Explained("*" + stringResource(R.string.format_bold) + "*", stringResource(R.string.format_bold))
            Explained("_" + stringResource(R.string.format_italic) + "_", stringResource(R.string.format_italic))
            Explained("`" + stringResource(R.string.format_code) + "`", stringResource(R.string.format_code))
            Explained("```", stringResource(R.string.format_block))
            Explained("> " + stringResource(R.string.format_quote), stringResource(R.string.format_quote_meaning))
            Text(stringResource(R.string.format_links), style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
        }
    }
}

/** What's typed, and what it does, read as one. */
@Composable
private fun Explained(typed: String, meaning: String) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    Text(typed, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace))
    Text(meaning, style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
}
