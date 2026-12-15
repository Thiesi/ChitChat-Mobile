package io.github.thiesi.chitchat.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.conversation.MessageReaction
import io.github.thiesi.chitchat.core.formatting.MessageInline
import io.github.thiesi.chitchat.core.media.AttachmentPickFilters
import io.github.thiesi.chitchat.core.media.PhotoPickerFilter
import io.github.thiesi.chitchat.core.media.UploadRateLimit
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.ReceivedFiles.dm
import io.github.thiesi.chitchat.core.ui.ReceivedFiles.roomMessage
import io.github.thiesi.chitchat.feature.conversation.ConversationScreen
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadScreen
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import io.github.thiesi.chitchat.feature.profile.ProfileDialog
import io.github.thiesi.chitchat.feature.profile.ProfileState
import io.github.thiesi.chitchat.feature.rooms.RoomsScreen
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The bottom sheets (docs/milestones/choice-sheets.md): one way in and the same ways out everywhere, a busy sheet stays,
 * a refused dismissal never leaves an invisible sheet over the screen, and the reaction row says Add or Remove. Captures
 * go to `you-presentation`.
 */
class ChoiceSheetPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun aBusySheetStaysAndAnIdleOneClosesOnBack() {
        var busy by mutableStateOf(true)
        var open by mutableStateOf(true)
        var dismissed = 0
        show(1f, false) { if (open) ChoiceSheet("Fixture", "fixture_sheet", { dismissed++; open = false }, busy = busy) { SheetNote("Body") } }
        compose.onNodeWithTag("sheet_close").assertIsNotEnabled()
        Espresso.pressBack(); compose.waitForIdle()
        compose.onNodeWithText("Body").assertIsDisplayed()
        compose.runOnIdle { assertEquals("Not while it's busy", 0, dismissed); busy = false }
        Espresso.pressBack()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("fixture_sheet").fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test fun aDismissalTheScreenRefusesBringsTheSheetBack() {
        var dismissed = 0
        show(1f, false) { ChoiceSheet("Fixture", "fixture_sheet", { dismissed++ }) { SheetNote("Body") } }
        Espresso.pressBack(); compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, dismissed) }
        compose.onNodeWithText("Body").assertIsDisplayed()
        compose.onNodeWithTag("sheet_close").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, dismissed) }
    }

    @Test fun aReactionInTheRowIsOneExplicitAddOrRemove() {
        val chosen = mutableListOf<Pair<ReactionEmoji, Boolean>>()
        var available by mutableStateOf(true)
        show(1f, false) { Actions(available) { emoji, add -> chosen += emoji to add } }
        compose.onNodeWithTag("quick_reaction:HEART").assertIsSelected().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("quick_reaction:LAUGH").performClick()
        compose.runOnIdle { assertEquals(listOf(ReactionEmoji.HEART to false, ReactionEmoji.LAUGH to true), chosen) }
        compose.onNodeWithText(BODY).assertIsDisplayed()
        compose.runOnIdle { available = false }
        compose.onNodeWithText(BODY).assertDoesNotExist()
        compose.onNodeWithTag("quick_reactions").assertDoesNotExist()
        compose.onNodeWithTag("message_reply_action").assertIsNotEnabled()
    }

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "sheet-${if (dark) "dark" else "light"}-$scaleName"
            show(scale, dark) { Actions(true) { _, _ -> } }
            capture("$prefix-actions")
            for (tag in listOf("message_reply_action", "message_link:0", "message_delete_action", "message_report_action"))
                compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(52.dp)

            show(scale, dark) { MessageReactionPicker("request", 5, groups, deleted = false, viewer = 7, busy = false, checked = false, changed = false,
                unknownMessageId = null, dialogTag = "picker", choicesTag = "choices", canCheck = false, canReview = false, error = null,
                canChoose = { _, _ -> true }, onChoose = { _, _ -> }, onCheck = {}, onReview = {}, onDismiss = {}) }
            capture("$prefix-reactions")
            compose.onNodeWithTag("choices").performScrollToNode(hasTestTag("reaction_people"))
            compose.onNodeWithTag("reaction_people").assertIsDisplayed().performClick()
            compose.onNodeWithTag("choices").performScrollToIndex(0)
            capture("$prefix-people")
            compose.onNodeWithTag("reaction_close").performClick()
            compose.onNodeWithTag("choices").performScrollToNode(hasTestTag("reaction_choice:CELEBRATE"))

            show(scale, dark) { AttachChoiceSheet(AttachmentPickFilters(listOf("*/*"), PhotoPickerFilter.Images), UploadRateLimit(20, 3600), {}, {}, {}) }
            capture("$prefix-attach")
            show(scale, dark) { ComposerReplyOptions("Replying to Maya", "Are you coming to the kitchen later?", true, {}, {}, {}) }
            capture("$prefix-reply")
            show(scale, dark) { ProfileDialog(ProfileState(snapshot = ProfileSnapshot(BasicProfile(8, "Maya", "2025-03-14T10:00:00+00:00", "Moderator",
                false, false, null, false), 42, false)), canRefresh = true, onRefresh = {}, onClose = {}, onReport = {}, onMessage = {}) }
            capture("$prefix-profile")

            val rooms = RoomsViewModel(Rooms())
            show(scale, dark) { RoomsScreen(rooms, {}, {}) }
            compose.waitUntil(5_000) { rooms.state.value.loaded && !rooms.state.value.busy }
            compose.onNodeWithTag("rooms_directory").performScrollToNode(hasTestTag("room_row:42"))
            compose.onNodeWithTag("room_row:42").performClick()
            compose.waitUntil(5_000) { rooms.state.value.selected != null && !rooms.state.value.busy }
            capture("$prefix-room")
            compose.runOnIdle { rooms.cancel() }

            // The real screens: a room's and a direct conversation's Details, each opened by its own button.
            val room = ConversationViewModel(ReceivedRooms(ReceivedFiles.session()).apply { messages = listOf(roomMessage(3, BODY)) })
            show(scale, dark) { ConversationScreen(room, 42, {}) }
            compose.waitUntil(5_000) { room.state.value.loaded && !room.state.value.busy }
            details(R.string.conversation_details, "conversation_details_sheet"); capture("$prefix-details-room")
            for (tag in listOf("conversation_details_refresh", "conversation_details_pings"))
                compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(52.dp)
            compose.onNodeWithTag("conversation_details_help").performScrollTo().assertHeightIsAtLeast(52.dp).performClick()
            compose.onNodeWithTag("conversation_details_sheet").assertDoesNotExist()
            capture("$prefix-help")
            compose.onNodeWithText(text(R.string.format_links)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("sheet_close").performClick()
            // The list stands above the field; with large text there's no room for it, and Details has the same help.
            compose.runOnIdle { room.updateDraft("/") }
            if (scale == 1f) {
                compose.waitUntil(5_000) { compose.onAllNodesWithTag("command:me").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("command:me").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                capture("$prefix-commands", compose.onRoot())
            } else compose.onNodeWithTag("command_choices").assertDoesNotExist()
            compose.runOnIdle { room.cancel() }
            val direct = DirectThreadViewModel(ReceivedDirects(ReceivedFiles.session()).apply { rows = listOf(dm(3, BODY, null)) })
            show(scale, dark) { DirectThreadScreen(direct, 8, {}) }
            compose.waitUntil(5_000) { direct.state.value.loaded && !direct.state.value.busy }
            details(R.string.dm_details, "dm_details_sheet"); capture("$prefix-details-dm")
            compose.onNodeWithText(text(R.string.dm_retained_edits)).performScrollTo().assertIsDisplayed()
            compose.runOnIdle { direct.background() }
        }
    }

    @Composable
    private fun Actions(available: Boolean, onChoose: (ReactionEmoji, Boolean) -> Unit) = MessageActions(available, canReply = true, canCopy = true,
        onReply = {}, onCopy = {}, onDismiss = {}, onEdit = {}, canEdit = true, onDelete = {}, canDelete = true, onReactions = {}, canReact = true,
        quickReactions = QuickReactions(groups, 7, true, onChoose), links = listOf(MessageInline.Link("https://example.test/menu", "https://example.test/menu")),
        onOpenLink = {}, onReport = {}, about = "Maya, 11 December 2026, 18:42", edited = true, excerpt = BODY, onProfile = {}, canProfile = true)

    private val groups = listOf(
        MessageReaction(ReactionEmoji.HEART.value, listOf(MessagePerson(7, "Viewer"), MessagePerson(8, "Maya"), MessagePerson(9, "Oskar")), true),
        MessageReaction(ReactionEmoji.LAUGH.value, listOf(MessagePerson(9, "Oskar")), false))

    private class Rooms : RoomOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        private val room = RoomInfo(42, "kitchen", "The Kitchen", "Recipes, leftovers and what's in the oven", "public", 16, 900, 8, null, false,
            "read", 0, activeCount = 3, unreadMentionCount = null, lastActivityAt = null)
        override suspend fun list() = listOf(room)
        override suspend fun detail(roomId: Long) = room
        override suspend fun join(roomId: Long) = room
        override suspend fun leave(roomId: Long) = Unit
        override suspend fun create(input: CreateRoom) = room
    }

    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box { content() } }
                } }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun details(label: Int, sheet: String) {
        compose.onNodeWithContentDescription(text(label)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(sheet).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun capture(name: String, node: SemanticsNodeInteraction = compose.onNode(isDialog())) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-you-presentation")
        assertTrue(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private companion object { const val BODY = "Are you coming to the kitchen later? There's soup." }
}
