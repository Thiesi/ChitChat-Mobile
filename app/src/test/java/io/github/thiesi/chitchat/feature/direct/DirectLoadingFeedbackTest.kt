package io.github.thiesi.chitchat.feature.direct

import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.direct.DirectMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A busy conversation always shows something: placeholder bubbles on a first load with nothing kept, else the bar. */
class DirectLoadingFeedbackTest {
    private val kept = listOf(DirectMessage(2, MessagePerson(8, "Peer"), MessagePerson(7, "Viewer"),
        "Hello", null, "2026-12-11T10:00:00Z", false, false, null, true, true, null, emptyList(), emptyList(), null))

    @Test fun aFirstLoadWithNothingKeptShowsThePlaceholdersAndNoBar() {
        val state = DirectThreadState(busy = true, loaded = false)
        assertTrue(state.firstLoadPlaceholders)
        assertFalse(state.showsBusyBar(inDetails = false))
        assertTrue("Details has no transcript, so it keeps the bar", state.showsBusyBar(inDetails = true))
    }

    @Test fun aBusyReadWithMessagesKeptButNotYetLoadedShowsTheBar() {
        val state = DirectThreadState(busy = true, loaded = false, messages = kept)
        assertFalse(state.firstLoadPlaceholders)
        assertTrue(state.showsBusyBar(inDetails = false))
    }

    @Test fun aLoadedBusyConversationShowsTheBarAndIdleShowsNeither() {
        assertTrue(DirectThreadState(busy = true, loaded = true).showsBusyBar(inDetails = false))
        val idle = DirectThreadState(busy = false, loaded = false)
        assertFalse(idle.firstLoadPlaceholders)
        assertFalse(idle.showsBusyBar(inDetails = false))
        assertFalse(idle.showsBusyBar(inDetails = true))
    }
}
