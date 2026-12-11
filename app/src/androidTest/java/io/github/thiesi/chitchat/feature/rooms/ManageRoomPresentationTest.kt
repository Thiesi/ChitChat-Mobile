package io.github.thiesi.chitchat.feature.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomCandidate
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomInvitation
import io.github.thiesi.chitchat.core.rooms.RoomManagementOperations
import io.github.thiesi.chitchat.core.rooms.RoomMember
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.rooms.RoomSettings
import io.github.thiesi.chitchat.core.rooms.RoomSnapshot
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * Manage room, its settings and Invite someone, light and dark at a real font scale of 1 and 2: every choice is reachable,
 * removing someone asks first, and a lost answer offers only Check. Captures go to `find-people-presentation`.
 */
class ManageRoomPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "manage-room-${if (dark) "dark" else "light"}-$scaleName"
            people(prefix, scale, dark); settings(prefix, scale, dark); invite(prefix, scale, dark); create(prefix, scale, dark)
        }
    }

    private fun people(prefix: String, scale: Float, dark: Boolean) {
        val room = Room(); val model = ManageRoomViewModel(room); val session = room.session.value
        val opened = mutableListOf<String>()
        show(scale, dark) { ManageRoomScreen(model, session, 42, { opened += "settings" }, { opened += "invite" }) }
        compose.waitUntil(5_000) { model.state.value.snapshot != null }
        for (tag in listOf("manage_settings", "manage_invite")) row(tag).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf("settings", "invite"), opened) }
        compose.onNodeWithTag("manage_room").performScrollToIndex(0)
        capture("$prefix-list")
        // The owner has no choices, only the reason why.
        row("manage_member:7").performClick()
        compose.onNodeWithText(text(R.string.room_owner_note_self)).assertExists()
        compose.onNodeWithTag("member_remove").assertDoesNotExist()
        compose.onNodeWithTag("sheet_close").performClick()
        row("manage_member:9").performClick()
        compose.onNodeWithTag("member_moderator").assertHeightIsAtLeast(48.dp).assertTextContains(text(R.string.room_moderator_make))
        captureScreen("$prefix-member")
        compose.onNodeWithTag("member_remove").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.room_member_remove_private)).assertExists()
        compose.onNodeWithTag("remove_announce").performScrollTo().assertIsOff().performClick().assertIsOn()
        assertEquals("Asked first", emptyList<String>(), room.sent)
        captureScreen("$prefix-remove")
        room.lost = true
        compose.onNodeWithTag("remove_confirm").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ChangeResult.UNSURE && !model.state.value.loading }
        compose.onNodeWithTag("manage_room").performScrollToIndex(0)
        capture("$prefix-unsure")
        room.lost = false
        compose.onNodeWithTag("manage_check").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ChangeResult.NOT_THERE }
        compose.onNodeWithTag("manage_unsure").assertDoesNotExist()
        assertEquals("Never sent twice", listOf("remove 9 true"), room.sent)
    }

    private fun settings(prefix: String, scale: Float, dark: Boolean) {
        val room = Room(RoomSettings("Evening reading", "Books, tea and no spoilers", "public", 0, 900, "read")); val model = ManageRoomViewModel(room); val session = room.session.value
        show(scale, dark) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { RoomSettingsScreen(model, session, 42) } }
        compose.waitUntil(5_000) { model.state.value.snapshot != null }
        compose.onNodeWithTag("room_settings_save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("room_name").performScrollTo()
        capture("$prefix-settings")
        // Making it private shuts guests out, and says so before it's saved.
        compose.onNodeWithTag("room_visibility:private").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("room_guests_unavailable").assertExists()
        compose.onNodeWithTag("room_guests:read").assertDoesNotExist()
        compose.onNodeWithTag("room_quiet").performScrollTo().performClick()
        compose.onNodeWithTag("room_quiet:3600").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("room_quiet_sheet").assertDoesNotExist()
        compose.onNodeWithTag("room_guests_leave").performScrollTo()
        capture("$prefix-settings-guests")
        compose.onNodeWithTag("room_settings_save").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ChangeResult.DONE }
        compose.runOnIdle {
            assertEquals(RoomSettings("Evening reading", "Books, tea and no spoilers", "private", 0, 3_600, "none"), room.settings)
            assertNull(model.state.value.form)
        }
    }

    private fun invite(prefix: String, scale: Float, dark: Boolean) {
        val room = Room(); val model = ManageRoomViewModel(room); val session = room.session.value
        show(scale, dark) { InviteToRoomScreen(model, session, 42) }
        compose.waitUntil(5_000) { model.state.value.snapshot != null }
        compose.onNodeWithTag("invite_query").performTextReplacement("ann")
        compose.onNodeWithTag("invite_query").performImeAction()
        compose.waitUntil(5_000) { model.state.value.results != null }
        compose.waitForIdle()
        capture("$prefix-invite")
        row("invite_person:30", "invite_to_room").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("Asked first", emptyList<String>(), room.sent)
        compose.onNodeWithTag("invite_send").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ChangeResult.DONE }
        compose.onNodeWithTag("invite_person:30").assertDoesNotExist()
        assertEquals(listOf("invite 30"), room.sent)
    }

    /** The short name follows the room's name, and one that's taken says so under its own field. */
    private fun create(prefix: String, scale: Float, dark: Boolean) {
        val rooms = Rooms(); val model = RoomsViewModel(rooms)
        show(scale, dark) {
            val state = model.state.collectAsStateWithLifecycle().value
            CreateRoomDialog(state, model, canMutate = !state.busy && !state.mutationUncertain, hasCreateRole = true) {}
        }
        compose.runOnIdle { model.refresh() }
        compose.waitUntil(5_000) { model.state.value.loaded && !model.state.value.busy }
        compose.runOnIdle { model.showCreate() }
        compose.onNodeWithTag("room_name").performTextReplacement("Evening reading")
        compose.onNodeWithTag("room_name").performImeAction()
        compose.onNodeWithTag("room_key").performScrollTo().assertTextContains("evening-reading")
        compose.onNodeWithTag("room_name").performScrollTo()
        captureScreen("$prefix-create")
        compose.onNodeWithTag("create_room_submit").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.error != null && !model.state.value.busy }
        compose.onNodeWithText(text(R.string.rooms_key_taken)).performScrollTo().assertIsDisplayed()
        captureScreen("$prefix-create-taken")
        compose.onNodeWithTag("create_room_cancel").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertNull(model.state.value.draft); assertEquals(1, rooms.creates) }
    }

    private fun row(tag: String, list: String = "manage_room"): SemanticsNodeInteraction {
        compose.onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().testTag("manage_host")) { content() }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) = save(name) { compose.onNodeWithTag("manage_host").captureToImage().asAndroidBitmap() }
    /** Sheets and dialogs are windows of their own, so the whole screen is taken. */
    private fun captureScreen(name: String) = save(name) { checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) }

    private fun save(name: String, take: () -> android.graphics.Bitmap) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-find-people-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = take()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private class Rooms : RoomOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("chat_admin"), 1, false)))
        var creates = 0
        override suspend fun list() = emptyList<RoomInfo>()
        override suspend fun detail(roomId: Long): RoomInfo = error("unused")
        override suspend fun join(roomId: Long): RoomInfo = error("unused")
        override suspend fun leave(roomId: Long) = error("unused")
        override suspend fun create(input: CreateRoom): RoomInfo { creates++; throw ApiFailure(FailureKind.HTTP, 409, "room_key_taken") }
    }

    private class Room(var settings: RoomSettings = RoomSettings("Evening reading", "Books, tea and no spoilers", "private", 0, 900, "none")) : RoomManagementOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room"))
        val sent = mutableListOf<String>()
        /** No answer arrives, and the room can't be read either. */
        @Volatile var lost = false
        private val joined = Instant.parse("2026-11-02T10:00:00Z")
        private fun room() = RoomInfo(42, "reading", settings.name, settings.infoLine, settings.visibility, settings.minimumAge,
            settings.inactivityTimeoutSeconds, 7, "owner", false, settings.guestAccess)
        private fun answer() { if (lost) throw ApiFailure(FailureKind.NETWORK) }
        private fun send(what: String) { sent += what; answer() }
        override suspend fun snapshot(roomId: Long): RoomSnapshot {
            answer()
            return RoomSnapshot(room(), listOf(RoomMember(7, "Viewer", "owner", joined, true), RoomMember(8, "Mara", "moderator", joined, true),
                RoomMember(9, "Otis", "member", joined, false), RoomMember(10, "a-rather-long-username-32-chars", "member", joined, false)),
                listOf(RoomInvitation(20, "Pia", "Viewer", joined)))
        }
        override suspend fun update(roomId: Long, settings: RoomSettings): RoomInfo { send("update"); this.settings = settings; return room() }
        override suspend fun setModerator(roomId: Long, userId: Long, moderator: Boolean) = send("role $userId $moderator")
        override suspend fun remove(roomId: Long, userId: Long, announce: Boolean) = send("remove $userId $announce")
        override suspend fun invite(roomId: Long, userId: Long) = send("invite $userId")
        override suspend fun withdraw(roomId: Long, userId: Long) = send("withdraw $userId")
        override suspend fun candidates(roomId: Long, name: String) = listOf(RoomCandidate(30, "Anna"), RoomCandidate(31, "Anneke"))
    }
}
