package io.github.thiesi.chitchat.core.ui

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.targets.ReplyPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * A-06: a bubble reads as its sender, text and time. A content description merged into it would replace all of that, so a
 * quote without a way to open it and a file card stay TalkBack nodes of their own.
 */
class BubbleSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aQuoteOrAFileCardNeverReplacesTheMessage() {
        compose.setContent {
            ChitChatTheme(dark = false) {
                MessageBubble("Bob", BubbleKind.INCOMING, last = true, maxWidth = 300.dp, modifier = Modifier.testTag("bubble"), onActions = {}) {
                    ReplyPreview(null, "The original message isn't available.", onOpen = null, modifier = Modifier.testTag("quote"))
                    ReceivedAttachment(ReceivedFiles.file(71, "notes.pdf"), direct = false, messageId = 3, sender = "Bob",
                        time = "12:00 PM", caption = null, images = null)
                    Text("Here it is.")
                    Text("12:00 PM")
                }
            }
        }
        val bubble = compose.onNodeWithTag("bubble").fetchSemanticsNode().config
        assertNull(bubble.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(listOf("Bob", "Here it is.", "12:00 PM"), bubble[SemanticsProperties.Text].map { it.text })
        for (tag in listOf("quote", "attachment_card:71"))
            assertEquals(tag, 1, compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].size)
    }
}
