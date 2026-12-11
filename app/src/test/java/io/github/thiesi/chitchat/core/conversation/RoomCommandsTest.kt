package io.github.thiesi.chitchat.core.conversation

import io.github.thiesi.chitchat.core.formatting.MessageFormatting
import io.github.thiesi.chitchat.core.formatting.MessageBlock
import io.github.thiesi.chitchat.core.formatting.MessageInline
import org.junit.Assert.*
import org.junit.Test

/** Room commands (docs/milestones/room-commands.md): the same ones as the website's, and only a message ever goes out. */
class RoomCommandsTest {
    private val all = RoomCommand.entries.toList()
    private fun sent(draft: String, commands: List<RoomCommand> = all) = (composerIntent(draft, commands) as ComposerIntent.Message).body
    private fun refused(draft: String, commands: List<RoomCommand> = all) = (composerIntent(draft, commands) as ComposerIntent.Refused).code

    @Test fun ordinaryTextIsSentExactlyAsTyped() {
        for (text in listOf("Hello", "  Hello \n", "and/or", "/", "/etc/passwd", "/2 of them", "//", "¯\\_(ツ)_/¯", " /me waves ", "/ping Ann  hi  there"))
            assertEquals(text, sent(text))
    }

    /** The server knows its two commands only in lower case and with a space; anything else would go to the whole room. */
    @Test fun theServersCommandsAreSentTheWayItReadsThem() {
        assertEquals("/ping Ann just us", sent("/Ping Ann just us")); assertEquals("/ping Ann", sent("/PING\tAnn"))
        assertEquals("/me waves", sent("/Me waves")); assertEquals("/ping", sent("/Ping"))
        assertTrue(isPrivatePingCommand(sent("/Ping Ann just us")))
        assertEquals("invalid_ping_command", validateMessageBody(sent("/Ping")))
    }

    @Test fun theShrugIsAddedAndSurvivesFormatting() {
        assertEquals("¯\\_(ツ)_/¯", sent("/shrug")); assertEquals("oh well ¯\\_(ツ)_/¯", sent("/Shrug  oh well "))
        assertNull(validateMessageBody(sent("/shrug")))
        val parts = (MessageFormatting.parseMessage(sent("/shrug oh well")).blocks.single() as MessageBlock.Paragraph).children
        assertEquals("oh well ¯\\_(ツ)_/¯", (parts.single() as MessageInline.Text).text)
    }

    @Test fun theOthersAreNeverMessages() {
        assertSame(ComposerIntent.Help, composerIntent("/help", all)); assertSame(ComposerIntent.Help, composerIntent("/HELP me", all))
        assertEquals("Books and tea", (composerIntent("/topic  Books and tea ", all) as ComposerIntent.Topic).text)
        assertEquals("topic_empty", refused("/topic  "))
        (composerIntent("/dm @Ann  see you\nat eight", all) as ComposerIntent.Direct).let {
            assertEquals("Ann", it.name); assertEquals("see you\nat eight", it.message) }
        (composerIntent("/DM Ann", all) as ComposerIntent.Direct).let { assertEquals("Ann", it.name); assertEquals("", it.message) }
        assertEquals("direct_empty", refused("/dm"))
        assertEquals("unknown_command", refused("/dance wildly"))
    }

    @Test fun whatSomeoneCannotUseIsNeitherOfferedNorSent() {
        val guest = roomCommands(guest = true, topic = true, direct = true)
        assertEquals(listOf(RoomCommand.ME, RoomCommand.SHRUG, RoomCommand.HELP), guest)
        for (text in listOf("/ping Ann hi", "/dm Ann hi", "/topic New")) assertEquals(text, "unknown_command", refused(text, guest))
        val member = roomCommands(guest = false, topic = false, direct = true)
        assertFalse(RoomCommand.TOPIC in member); assertEquals("unknown_command", refused("/topic New", member))
        assertEquals(all, roomCommands(guest = false, topic = true, direct = true))
    }

    @Test fun theListFitsWhatIsTypedSoFarAndNothingElse() {
        assertEquals(all, matchingCommands("/", all)); assertEquals(listOf(RoomCommand.SHRUG), matchingCommands("/SH", all))
        for (text in listOf("", "Hi /", "/sh ", "/sh\n", "/shrugs", "/2", " /")) assertTrue(text, matchingCommands(text, all).isEmpty())
    }
}
