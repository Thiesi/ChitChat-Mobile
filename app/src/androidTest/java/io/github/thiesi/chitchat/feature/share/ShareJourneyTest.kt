package io.github.thiesi.chitchat.feature.share

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.direct.DirectConversation
import io.github.thiesi.chitchat.core.direct.DirectInbox
import io.github.thiesi.chitchat.core.direct.DirectOperations
import io.github.thiesi.chitchat.core.direct.DirectPreview
import io.github.thiesi.chitchat.core.media.AttachmentMemoryBudget
import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.core.share.PendingShare
import io.github.thiesi.chitchat.core.share.SharedContent
import io.github.thiesi.chitchat.core.share.SharedFile
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.conversation.RoomAttachmentPhase
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.testing.NativeChatFixtures
import io.github.thiesi.chitchat.testing.openTab
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** From another app's share to a message field, through the real root (docs/milestones/share-in.md). Nothing is ever sent by itself. */
class ShareJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val sessions = TestSessions()
    private val api = NativeChatFixtures(sessions)
    private val auth = AuthViewModel(sessions)
    private val directs = object : DirectOperations by api.directs {
        override suspend fun inbox() = DirectInbox(listOf(DirectConversation(MessagePerson(8, "Peer 8"),
            DirectPreview(100, "Direct 8 message 100", "2026-10-21T10:00:00Z", false, false, null, null), 0)), api.privacy, api.policy.display)
        override suspend fun inbox(fresh: Boolean) = inbox()
    }
    private val directory = RoomsViewModel(object : RoomOperations {
        override val session = sessions.state
        private val rows = listOf(43L, 44L).map { RoomInfo(it, "room$it", "Room $it", "", "public", 0, 0, 9, "member", false, "none") } +
            RoomInfo(45, "room45", "Not joined", "", "public", 0, 0, 9, null, false, "none")
        override suspend fun list() = rows
        override suspend fun detail(roomId: Long) = rows.single { it.id == roomId }
        override suspend fun join(roomId: Long): RoomInfo = error("No membership mutation")
        override suspend fun leave(roomId: Long) { error("No membership mutation") }
        override suspend fun create(input: CreateRoom): RoomInfo = error("No room creation")
    })
    private val budget = AttachmentMemoryBudget(12L * 1024 * 1024)
    private val room = ConversationViewModel(api.rooms, attachmentBudget = budget)
    private val store = ViewModelStore().also { it.put("conversation", room) }
    private val inbox = DirectInboxViewModel(directs)
    private val thread = DirectThreadViewModel(directs)
    private val shares = PendingShare()
    private val settings = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })
    private val opened = AtomicInteger()
    private fun file(name: String) = SharedFile { PickedAttachmentRead(name, "application/pdf") {
        opened.incrementAndGet(); ByteArrayInputStream("%PDF-1.4 fixture".toByteArray()) } }

    @After fun close() {
        Espresso.closeSoftKeyboard()
        compose.runOnIdle {
            room.cancel(); directory.cancel(); inbox.background(); thread.background(); store.clear()
        }
        compose.waitUntil(5_000) { budget.reservedBytes == 0L }
    }
    private fun root() = compose.runOnUiThread { compose.activity.setContent {
        Box(Modifier.fillMaxSize()) { TestChitChatApp(settings, auth, roomModel = directory, conversationModel = room,
            directInbox = inbox, directThread = thread, shares = shares) }
    } }
    private fun signIn() {
        compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.ANONYMOUS }
        compose.runOnIdle { runBlocking { sessions.signIn("Viewer", "fixture-password") }
            sessions.state.value = sessions.state.value.copy(chatPolicy = api.policy, privacy = api.privacy) }
    }
    private fun share(content: SharedContent) = compose.runOnIdle { shares.offer(content) }
    private fun choose(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun aTextWaitsForTheSignInAndThenGoesUnderWhatIsAlreadyWritten() {
        root()
        share(SharedContent("https://example.org/a-page", null))
        compose.waitForIdle()
        compose.onNodeWithTag("share_places").assertDoesNotExist()
        signIn()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("share_room:43").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("share_room:45").assertDoesNotExist() // Only where one is a member.
        compose.onNodeWithTag("share_preview").assertTextContains("https://example.org/a-page")
        choose("share_room:43")
        compose.waitUntil(5_000) { room.state.value.roomId == 43L && room.state.value.draft == "https://example.org/a-page" }
        compose.onNodeWithTag("share_places").assertDoesNotExist()
        compose.runOnIdle { assertNull(shares.state.value); assertNull(shares.placement.value); assertEquals(0, api.rooms.sends) }
        // A second one, over the room itself: back to the same room, and what's written stays.
        share(SharedContent("And this", null))
        choose("share_room:43")
        compose.waitUntil(5_000) { room.state.value.draft == "https://example.org/a-page\nAnd this" }
        Espresso.pressBack() // The room was there once, not twice.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("rooms_directory").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(0, api.rooms.sends) }
    }

    @Test fun aFileIsReadOnceIntoTheRoomsDraftAndASecondOneIsRefusedInWords() {
        root(); signIn()
        share(SharedContent("The minutes", file("minutes.pdf")))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("minutes.pdf", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals("Choosing a place reads no file", 0, opened.get()) }
        choose("share_room:43")
        compose.waitUntil(5_000) { room.drafts.value[43]?.attachment?.phase == RoomAttachmentPhase.READY }
        compose.onNodeWithTag("attachment_card_name", useUnmergedTree = true).assertTextEquals("minutes.pdf")
        compose.runOnIdle { assertEquals("The minutes", room.state.value.draft); assertEquals(1, opened.get()); assertNull(shares.placement.value) }
        share(SharedContent(null, file("second.pdf")))
        choose("share_room:43")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.share_occupied)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("attachment_card_name", useUnmergedTree = true).assertTextEquals("minutes.pdf")
        compose.runOnIdle { assertEquals(1, opened.get()); assertNull(shares.placement.value); assertEquals(0, api.rooms.sends) }
    }

    @Test fun aPersonGetsTheTextInTheirOwnMessageField() {
        root(); signIn()
        share(SharedContent("For you", null))
        choose("share_person:8")
        compose.waitUntil(5_000) { thread.state.value.peerId == 8L && thread.state.value.draft == "For you" }
        compose.runOnIdle { assertEquals(0, api.directs.sends); assertNull(shares.placement.value) }
    }

    @Test fun goingBackDropsTheShareAndNothingIsOfferedAgain() {
        root(); signIn()
        share(SharedContent("Never mind", null))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("share_room:43").fetchSemanticsNodes().isNotEmpty() }
        Espresso.pressBack()
        compose.waitUntil(5_000) { shares.state.value == null }
        compose.onNodeWithTag("share_places").assertDoesNotExist()
        compose.openTab("rooms").assertIsDisplayed()
        compose.runOnIdle { assertTrue(room.drafts.value.isEmpty()) }
    }

    @Test fun theShareOutlastsATurnOfThePhone() {
        root(); signIn()
        share(SharedContent("Still here", null))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("share_room:43").fetchSemanticsNodes().isNotEmpty() }
        compose.activityRule.scenario.recreate(); root()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("share_room:43").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertNotNull(shares.state.value) }
        choose("share_room:43")
        compose.waitUntil(5_000) { room.state.value.draft == "Still here" }
    }
}
