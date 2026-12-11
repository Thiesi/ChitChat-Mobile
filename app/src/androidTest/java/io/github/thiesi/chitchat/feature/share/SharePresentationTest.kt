package io.github.thiesi.chitchat.feature.share

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.direct.DirectConversation
import io.github.thiesi.chitchat.core.direct.DirectInbox
import io.github.thiesi.chitchat.core.direct.DirectOperations
import io.github.thiesi.chitchat.core.direct.DirectPreview
import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.share.SharedContent
import io.github.thiesi.chitchat.core.share.SharedFile
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.NativeChatFixtures
import io.github.thiesi.chitchat.testing.showContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Where a share can go, and what a guest can't share: light and dark, font scale 1 and 2. Captures go to `find-people-presentation`. */
class SharePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "share-in-${if (dark) "dark" else "light"}-$scaleName"
            places(prefix, scale, dark)
            guest(prefix, scale, dark)
        }
    }

    private val photo = SharedFile { PickedAttachmentRead("Saturday at the lake.jpg", "image/jpeg") { error("Choosing a place reads no file") } }

    private fun places(prefix: String, scale: Float, dark: Boolean) {
        var chosen = ""
        show(scale, dark, guest = false, SharedContent("This was fun! More photos are on the way.", photo)) { chosen += it }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Saturday at the lake.jpg", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("share_filter").assertExists() // Nine places: worth a search.
        captureScreen("$prefix-places")
        place("share_room:1").assertHeightIsAtLeast(48.dp).performClick()
        place("share_person:21").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("r1p21", chosen) }
        top(); compose.onNodeWithTag("share_filter").performTextReplacement("mar")
        compose.onNodeWithTag("share_room:1").assertDoesNotExist(); place("share_person:21").assertExists()
        top(); compose.onNodeWithTag("share_filter").performTextReplacement("zzz")
        compose.onNodeWithTag("share_places").performScrollToNode(hasText(text(R.string.share_no_match)))
    }

    private fun guest(prefix: String, scale: Float, dark: Boolean) {
        show(scale, dark, guest = true, SharedContent(null, photo)) { error("There's nowhere to go") }
        compose.onNodeWithTag("share_problem").assertTextEquals(text(R.string.share_guest_file))
        compose.onNodeWithTag("share_room:2").assertDoesNotExist()
        show(scale, dark, guest = true, SharedContent("This was fun!", photo)) {}
        compose.onNodeWithTag("share_guest_text_only").assertExists()
        place("share_room:2"); compose.onNodeWithTag("share_room:1").assertDoesNotExist() // Only where guests may write.
        top(); captureScreen("$prefix-guest")
        show(scale, dark, guest = false, SharedContent(null, null, SharedContent.Problem.TOO_LONG)) {}
        compose.onNodeWithTag("share_problem").assertTextEquals(text(R.string.share_too_long))
        show(scale, dark, guest = false, SharedContent(null, null, SharedContent.Problem.UNREADABLE)) {}
        compose.onNodeWithTag("share_problem").assertTextEquals(text(R.string.share_unreadable))
    }

    private fun top() = compose.onNodeWithTag("share_places").performScrollToIndex(0)
    private fun place(tag: String): SemanticsNodeInteraction {
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("share_places").performScrollToNode(hasTestTag(tag)) }.isSuccess }
        return compose.onNodeWithTag(tag)
    }

    private fun show(scale: Float, dark: Boolean, guest: Boolean, content: SharedContent, chosen: (String) -> Unit) {
        scenario?.close()
        val sessions = TestSessions()
        val session = SessionState(generation = 1, phase = if (guest) SessionPhase.GUEST else SessionPhase.AUTHENTICATED,
            server = (ServerAddress.parse("https://chat.example.org/") as AddressResult.Valid).address,
            user = SessionUser(7, "Viewer", listOf(if (guest) "guest" else "member"), 1, guest))
        sessions.state.value = session
        val api = NativeChatFixtures(sessions)
        val rooms = RoomsViewModel(Places(sessions))
        val inbox = DirectInboxViewModel(object : DirectOperations by api.directs {
            override suspend fun inbox() = DirectInbox(listOf("Marlene", "Otis", "Pia").mapIndexed { index, name ->
                DirectConversation(MessagePerson(21L + index, name), DirectPreview(1, "Hello", "2026-10-21T10:00:00Z", false, false, null, null), 0)
            }, api.privacy, api.policy.display)
            override suspend fun inbox(fresh: Boolean) = inbox()
        })
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ShareScreen(content, session, rooms, inbox, isCurrentEntry = { true }, onRoom = { chosen("r$it") }, onPerson = { chosen("p$it") })
                } } }
            }
        }
        compose.waitForIdle()
    }

    private class Places(sessions: TestSessions) : RoomOperations {
        override val session = sessions.state
        private val rows = listOf("The Common Room", "Guests welcome", "Photography", "Reading corner", "Board games", "Garden").mapIndexed { index, name ->
            RoomInfo(index + 1L, "room${index + 1}", name, "", if (index == 3) "private" else "public", 0, 0, 9, "member", false, if (index == 1) "write" else "none") }
        override suspend fun list() = rows
        override suspend fun detail(roomId: Long) = rows.single { it.id == roomId }
        override suspend fun join(roomId: Long): RoomInfo = error("No membership mutation")
        override suspend fun leave(roomId: Long) { error("No membership mutation") }
        override suspend fun create(input: CreateRoom): RoomInfo = error("No room creation")
    }

    private fun captureScreen(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-find-people-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
