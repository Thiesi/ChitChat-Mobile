package io.github.thiesi.chitchat.feature.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RoomsJourneyTest {
    @get:Rule val compose = createComposeRule()
    private val fake = TestRooms()
    private val model = RoomsViewModel(fake)
    @After fun tearDown() { model.cancel(); fake.gate?.complete(Unit) }
    private val opened = mutableListOf<Long>()
    private fun content(onRefresh: () -> Unit = {}) {
        compose.setContent { MaterialTheme { Box(Modifier.size(320.dp, 480.dp)) { RoomsScreen(model, onRefresh, { opened += it }) } } }
        compose.waitUntil(5_000) { model.state.value.loaded && !model.state.value.busy }
    }
    private fun detail() {
        compose.onNodeWithTag("rooms_directory").performScrollToNode(hasText("Lounge"))
        // A joined room opens its conversation on a tap, so its details are on the long press.
        if (fake.room.isMember) compose.onNodeWithTag("room_row:42").performSemanticsAction(SemanticsActions.OnLongClick)
        else compose.onNodeWithTag("room_row:42").performClick()
        compose.waitUntil(5_000) { model.state.value.selected != null && !model.state.value.busy }
    }

    private fun spoken() = compose.onNodeWithTag("room_row:42").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    @Test fun aJoinedRoomOpensOnOneTapAndAnotherRoomShowsItsDetailsFirst() {
        fake.room = room(role = "member")
        content()
        compose.onNodeWithTag("room_row:42").performClick()
        compose.runOnIdle { assertEquals(listOf(42L), opened); assertFalse(model.state.value.detailOpen); fake.room = room(); model.refresh() }
        compose.waitUntil(5_000) { model.state.value.rooms.none { it.isMember } && !model.state.value.busy }
        compose.onNodeWithText("Open rooms").assertIsDisplayed()
        compose.onNodeWithTag("room_row:42").performClick()
        compose.waitUntil(5_000) { model.state.value.selected != null && !model.state.value.busy }
        compose.runOnIdle { assertEquals(listOf(42L), opened); assertEquals(0, fake.joins) }
    }

    @Test fun aRowSaysWhoIsHereAndWhatWasMissedButNeverShowsPresenceThatMayBeOld() {
        fake.room = room(role = "member", unread = 3, here = 2, mentions = 1, at = java.time.Instant.now().minusSeconds(86_400).toString())
        content()
        compose.onNodeWithText("2 here now · Information").assertIsDisplayed()
        compose.onNodeWithText("Yesterday").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithTag("room_mention:42", useUnmergedTree = true).assertIsDisplayed()
        assertEquals("Lounge, 2 people here now, Information, Last message Yesterday, 3 unread, You were mentioned", spoken())
        compose.runOnIdle { model.connectionLost() }
        compose.onNodeWithText("Information").assertIsDisplayed()
        assertEquals("Lounge, Information, Last message Yesterday, 3 unread, You were mentioned", spoken())
    }

    @Test fun nobodyHereAndUnknownPresenceSayNothing() {
        fake.room = room(role = "member", here = 0, mentions = 0)
        content()
        assertEquals("Lounge, Information", spoken())
        compose.runOnIdle { fake.room = room(role = "member"); model.refresh() }
        compose.waitUntil(5_000) { model.state.value.rooms.single().activeCount == null && !model.state.value.busy }
        assertEquals("Lounge, Information", spoken())
    }

    @Test fun pullingRefreshesButNeverChecksAnUnconfirmedChange() {
        content()
        val lists = fake.lists
        compose.onNodeWithTag("rooms_directory").performTouchInput { swipeDown(top + 20f, bottom - 20f, 400) }
        compose.waitUntil(5_000) { fake.lists == lists + 1 && !model.state.value.busy }
        compose.runOnIdle { fake.failure = ApiFailure(FailureKind.TIMEOUT); model.joinListed(42) }
        compose.waitUntil(5_000) { model.state.value.mutationUncertain && !model.state.value.busy }
        compose.onNodeWithTag("rooms_unconfirmed").assertIsDisplayed()
        val before = fake.lists
        compose.onNodeWithTag("rooms_directory").performTouchInput { swipeDown(top + 20f, bottom - 20f, 400) }
        compose.runOnIdle { assertEquals(before, fake.lists); assertTrue(model.state.value.mutationUncertain) }
        compose.onNodeWithText("Check room list").performClick()
        compose.waitUntil(5_000) { !model.state.value.mutationUncertain && !model.state.value.busy }
        compose.onNodeWithTag("rooms_unconfirmed").assertDoesNotExist()
        compose.runOnIdle { assertEquals(before + 1, fake.lists); assertEquals(1, fake.joins) }
    }

    @Test fun compactDirectoryShowsMembershipCappedUnreadAndRealMetadata() {
        fake.room = room(role = "member", unread = 100)
        content()
        compose.onNodeWithText("Lounge").assertIsDisplayed()
        compose.onNodeWithText("Your rooms").assertIsDisplayed()
        compose.onNodeWithText("99+").assertIsDisplayed()
        detail()
        compose.onNodeWithText("Room #42 · lounge").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your role: Member").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Leave room").performScrollTo().performClick()
        compose.onNodeWithText("Leave this room?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, fake.leaves) }
    }

    @Test fun privateInvitationExplainsHistoryAndJoinsOnlyOnExplicitAction() {
        fake.room = room(visibility = "private", invited = true)
        content()
        compose.onNodeWithText("Invitations").assertIsDisplayed()
        detail()
        compose.onNodeWithText("You can see this room’s details, but not its messages until you join.").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, fake.joins) }
        compose.onNodeWithText("Join room").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.selected?.isMember == true && !model.state.value.busy }
        compose.onNodeWithText("You joined the room.").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, fake.joins) }
    }

    @Test fun ownerCannotLeaveAndOrdinaryMemberCannotCreate() {
        fake.room = room(role = "owner")
        content()
        compose.onNodeWithTag("rooms_new").assertDoesNotExist()
        detail()
        // P-217: the owner explanation replaces Leave (no ownership capability here, so no transfer row).
        compose.onNodeWithTag("rooms_owner_explanation").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Owners can’t leave their room. Hand it to someone else first.").assertIsDisplayed()
        compose.onNodeWithText("Leave room").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, fake.leaves); assertEquals(0, fake.creates) }
    }

    @Test fun creationUsesTheRoomFormAndShowsWhatCannotBeSentUnderItsField() {
        fake.session.value = fake.session.value.copy(user = SessionUser(7, "Alice", listOf("chat_admin"), 1, false))
        content()
        compose.onNodeWithTag("rooms_new").performClick()
        compose.onNodeWithTag("room_name").performScrollTo().performTextReplacement("Native room")
        compose.onNodeWithTag("room_key").performScrollTo().assertTextContains("native-room")
        compose.onNodeWithTag("room_guests:write").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("room_key").performScrollTo().performTextReplacement("no")
        compose.onNodeWithTag("create_room_submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.validation == "invalid_room_key" }
        compose.runOnIdle { assertEquals(0, fake.creates) }
        compose.onNodeWithTag("room_key").performScrollTo().performTextReplacement("native_room")
        // A private room has no guest choice, and says why.
        compose.onNodeWithTag("room_visibility:private").performScrollTo().performClick()
        compose.onNodeWithTag("room_guests:write").assertDoesNotExist()
        compose.onNodeWithTag("room_guests_unavailable").assertExists()
        compose.onNodeWithTag("create_room_submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.selected?.memberRole == "owner" && !model.state.value.busy }
        compose.onNodeWithText("Room created.").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, fake.creates); assertEquals("private", fake.created?.visibility); assertEquals("none", fake.created?.guestAccess); assertEquals("native_room", fake.created?.key) }
    }

    @Test fun policyErrorIsReadableAndAmbiguousFailureRequiresReconciliation() {
        content(); detail()
        fake.failure = ApiFailure(FailureKind.HTTP, 403, "minimum_age_not_met")
        compose.onNodeWithText("Join room").performScrollTo().performClick()
        compose.onNodeWithText("Your account does not meet this room’s minimum age.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Join room").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { fake.failure = null }
        compose.onNodeWithText("Check room list").performScrollTo().performClick()
        compose.waitUntil(5_000) { !model.state.value.stale && !model.state.value.busy }
        compose.runOnIdle { fake.failure = ApiFailure(FailureKind.TIMEOUT) }
        compose.onNodeWithText("Join room").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.mutationUncertain }
        compose.onNodeWithText("Join room").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(2, fake.joins) }
    }

    @Test fun cancelledMutationCannotPublishLateCompletion() {
        content(); detail()
        compose.runOnIdle { fake.gate = CompletableDeferred() }
        compose.onNodeWithText("Join room").performScrollTo().performClick()
        compose.waitUntil(5_000) { fake.joins == 1 }
        compose.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        compose.runOnIdle { fake.gate!!.complete(Unit) }
        compose.waitUntil(5_000) { !model.state.value.busy }
        compose.onNodeWithText("Join room").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertTrue(model.state.value.mutationUncertain); assertNull(model.state.value.selected?.memberRole) }
    }

    @Test fun restoredCompositionUsesVmDraftButLogoutScrubsIt() {
        fake.session.value = fake.session.value.copy(user = SessionUser(7, "Alice", listOf("admin"), 1, false))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MaterialTheme { Box(Modifier.size(320.dp, 480.dp)) { RoomsScreen(model, {}, {}) } } }
        compose.waitUntil(5_000) { model.state.value.loaded && !model.state.value.busy }
        compose.onNodeWithTag("rooms_new").performClick()
        compose.onNodeWithTag("room_name").performScrollTo().performTextReplacement("Account-scoped draft")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Account-scoped draft").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { fake.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT) }
        compose.onNodeWithText("Account-scoped draft").assertDoesNotExist()
        compose.runOnIdle { assertNull(model.state.value.draft); assertTrue(model.state.value.rooms.isEmpty()) }
    }

    @Test fun createDialogOffersSessionRefreshWithoutDiscardingDraftOrReplayingPost() {
        fake.session.value = fake.session.value.copy(user = SessionUser(7, "Alice", listOf("admin"), 1, false))
        var refreshes = 0
        content { refreshes++; fake.session.value = fake.session.value.copy(refreshRequired = false) }
        compose.onNodeWithTag("rooms_new").performClick()
        compose.onNodeWithTag("room_name").performScrollTo().performTextReplacement("Retained draft")
        compose.runOnIdle { fake.session.value = fake.session.value.copy(refreshRequired = true) }
        compose.onNodeWithTag("create_room_submit").performScrollTo().assertIsNotEnabled()
        compose.onNode(hasText("Refresh session") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, refreshes); assertEquals("Retained draft", model.state.value.draft?.name); assertEquals(0, fake.creates) }
    }

    private class TestRooms : RoomOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 1, false)))
        var room = room(); var lists = 0; var joins = 0; var leaves = 0; var creates = 0
        var failure: ApiFailure? = null; var gate: CompletableDeferred<Unit>? = null; var created: CreateRoom? = null
        override suspend fun list(): List<RoomInfo> { lists++; return listOf(room) }
        override suspend fun detail(roomId: Long): RoomInfo = room
        override suspend fun join(roomId: Long): RoomInfo {
            joins++; gate?.let { withContext(NonCancellable) { it.await() } }
            failure?.let { throw it }; room = room("member"); return room
        }
        override suspend fun leave(roomId: Long) { leaves++; room = room() }
        override suspend fun create(input: CreateRoom): RoomInfo { creates++; created = input; room = room("owner"); return room }
    }

    companion object {
        private fun room(role: String? = null, unread: Int = 0, visibility: String = "public", invited: Boolean = false,
            here: Int? = null, mentions: Int? = null, at: String? = null) =
            RoomInfo(42, "lounge", "Lounge", "Information", visibility, 0, 0, 7, role, invited, "none", unread,
                activeCount = here, unreadMentionCount = mentions, lastActivityAt = at)
    }
}
