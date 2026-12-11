package io.github.thiesi.chitchat.core.conversation

/** What a room's message field understands (room-commands.md), in the order the list and the help show them. */
enum class RoomCommand(val word: String) { ME("me"), PING("ping"), DM("dm"), TOPIC("topic"), SHRUG("shrug"), HELP("help") }

const val SHRUG = "\u00AF\\_(\u30C4)_/\u00AF"

/** Guests may act, shrug and ask for help. [topic] and [direct]: whether this person can do that from this room. */
fun roomCommands(guest: Boolean, topic: Boolean, direct: Boolean): List<RoomCommand> = RoomCommand.entries.filter {
    when (it) {
        RoomCommand.ME, RoomCommand.SHRUG, RoomCommand.HELP -> true
        RoomCommand.PING -> !guest
        RoomCommand.DM -> !guest && direct
        RoomCommand.TOPIC -> !guest && topic
    }
}

/** What Send does with a draft. Only a [Message] goes to the room. */
sealed interface ComposerIntent {
    class Message(val body: String) : ComposerIntent
    data object Help : ComposerIntent
    class Topic(val text: String) : ComposerIntent
    /** [message] may be empty: just open the conversation. */
    class Direct(val name: String, val message: String) : ComposerIntent
    class Refused(val code: String) : ComposerIntent
}

private val COMMAND = Regex("^/([A-Za-z]+)(?:[ \\t\\r\\n]+([\\s\\S]*))?$")
private val TARGET = Regex("^@?([^ \\t\\r\\n]+)(?:[ \\t\\r\\n]+([\\s\\S]*))?$")

/**
 * Commands are read in any case. `/me` and `/ping` are the server's own, which only knows them in lower case and with a
 * space, so they're sent that way. Anything that isn't a command is sent exactly as it was typed.
 */
fun composerIntent(draft: String, commands: List<RoomCommand>): ComposerIntent {
    val found = COMMAND.find(draft.phpTrim()) ?: return ComposerIntent.Message(draft)
    val word = found.groupValues[1].lowercase(java.util.Locale.ROOT)
    val rest = found.groupValues[2].phpTrim()
    val command = commands.firstOrNull { it.word == word } ?: return ComposerIntent.Refused("unknown_command")
    return when (command) {
        RoomCommand.ME, RoomCommand.PING -> ("/$word" + if (rest.isEmpty()) "" else " $rest").let {
            ComposerIntent.Message(if (it == draft.phpTrim()) draft else it) }
        RoomCommand.SHRUG -> ComposerIntent.Message(if (rest.isEmpty()) SHRUG else "$rest $SHRUG")
        RoomCommand.HELP -> ComposerIntent.Help
        RoomCommand.TOPIC -> if (rest.isEmpty()) ComposerIntent.Refused("topic_empty") else ComposerIntent.Topic(rest)
        RoomCommand.DM -> TARGET.find(rest)?.let { ComposerIntent.Direct(it.groupValues[1], it.groupValues[2].phpTrim()) }
            ?: ComposerIntent.Refused("direct_empty")
    }
}

private val COMMAND_START = Regex("^/([A-Za-z]*)\\z")

/** The commands that fit while the field holds only `/` and the start of a word; none otherwise. */
fun matchingCommands(text: String, commands: List<RoomCommand>): List<RoomCommand> =
    COMMAND_START.find(text)?.groupValues?.get(1)?.let { start -> commands.filter { it.word.startsWith(start, ignoreCase = true) } }.orEmpty()
