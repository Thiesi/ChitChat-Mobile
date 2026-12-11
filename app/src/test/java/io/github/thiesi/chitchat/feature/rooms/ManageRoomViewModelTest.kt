package io.github.thiesi.chitchat.feature.rooms

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.RoomCandidate
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomInvitation
import io.github.thiesi.chitchat.core.rooms.RoomManagementOperations
import io.github.thiesi.chitchat.core.rooms.RoomMember
import io.github.thiesi.chitchat.core.rooms.RoomSettings
import io.github.thiesi.chitchat.core.rooms.RoomSnapshot
import io.github.thiesi.chitchat.core.rooms.canManageRoom
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Manage room (docs/milestones/room-management.md): one request per choice, and a lost answer is read, never resent. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManageRoomViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Room()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun kotlinx.coroutines.test.TestScope.opened(): ManageRoomViewModel {
        val model = ManageRoomViewModel(fake); advanceUntilIdle()
        model.open(42); advanceUntilIdle()
        assertNotNull(model.state.value.snapshot)
        return model
    }
    private fun ManageRoomViewModel.member(id: Long) = state.value.snapshot!!.members.single { it.id == id }

    @Test fun aConfirmedChangeIsShownWithoutAnotherRead() = runTest(dispatcher) {
        val model = opened(); val reads = fake.reads
        model.setModerator(model.member(9), true); model.setModerator(model.member(9), true); advanceUntilIdle()
        assertEquals("moderator", model.member(9).role)
        assertEquals(listOf(7L, 8L, 9L), model.state.value.snapshot!!.members.map { it.id })
        model.remove(model.member(8), announce = true); advanceUntilIdle()
        assertEquals(listOf(7L, 9L), model.state.value.snapshot!!.members.map { it.id })
        model.withdraw(model.state.value.snapshot!!.invitations.single()); advanceUntilIdle()
        assertTrue(model.state.value.snapshot!!.invitations.isEmpty())
        assertEquals(ChangeResult.DONE, model.state.value.outcome!!.result)
        assertEquals("One request per choice, however often it's tapped", listOf("role 9 true", "remove 8 true", "withdraw 20"), fake.sent)
        assertEquals(reads, fake.reads)
    }

    /** `/topic` (room-commands.md): fills in the form, keeps the rest of it, and leaves saving to the person. */
    @Test fun aSuggestedInfoLineWaitsInTheFormUntilItIsSaved() = runTest(dispatcher) {
        val model = ManageRoomViewModel(fake); advanceUntilIdle()
        model.suggestInfo(42, "Tea at five"); model.open(42); advanceUntilIdle()
        assertEquals("Tea at five", model.state.value.form!!.info); assertTrue(fake.sent.isEmpty())
        // Reading the room again doesn't bring back a suggestion that was already edited away.
        model.discardEdits(); model.load(); advanceUntilIdle(); assertNull(model.state.value.form)
        // Already open, with something else changed: both stay.
        model.edit(RoomForm.of(model.state.value.snapshot!!.room).copy(name = "Kitchen")); model.suggestInfo(42, "Tea at six")
        assertEquals("Kitchen", model.state.value.form!!.name); assertEquals("Tea at six", model.state.value.form!!.info)
        model.suggestInfo(42, "Never shown"); model.leave(); model.open(42); advanceUntilIdle()
        assertNull("Leaving forgets it", model.state.value.form); assertTrue(fake.sent.isEmpty())
    }

    @Test fun aLostAnswerIsReadOnceAndNeverSentAgain() = runTest(dispatcher) {
        val model = opened()
        // It went through after all.
        fake.after = { fake.members = fake.members.filterNot { it.id == 8L }; throw ApiFailure(FailureKind.TIMEOUT) }
        var reads = fake.reads
        model.remove(model.member(8), announce = false); advanceUntilIdle()
        assertEquals(ChangeResult.DONE, model.state.value.outcome!!.result)
        assertEquals(reads + 1, fake.reads)
        // It didn't.
        fake.after = { throw ApiFailure(FailureKind.HTTP, 500) }
        model.setModerator(model.member(9), true); advanceUntilIdle()
        assertEquals(ChangeResult.NOT_THERE, model.state.value.outcome!!.result)
        assertEquals("member", model.member(9).role)
        // Nobody can tell: nothing more goes out until Check has read the room.
        fake.after = { fake.readFailure = ApiFailure(FailureKind.NETWORK); throw ApiFailure(FailureKind.NETWORK) }
        model.setModerator(model.member(9), true); advanceUntilIdle()
        assertEquals(ChangeResult.UNSURE, model.state.value.outcome!!.result)
        assertFalse(model.state.value.canChange)
        val sent = fake.sent.size
        model.remove(model.member(9), announce = false); advanceUntilIdle()
        assertEquals(sent, fake.sent.size)
        reads = fake.reads; fake.readFailure = null; fake.after = null
        model.load(); advanceUntilIdle()
        assertEquals(reads + 1, fake.reads)
        assertEquals(ChangeResult.NOT_THERE, model.state.value.outcome!!.result)
        assertTrue(model.state.value.canChange)
        assertEquals("Check sends nothing", sent, fake.sent.size)
    }

    @Test fun aRefusalThatMeansTheListIsOldReadsItAgainAndKeepsItsReason() = runTest(dispatcher) {
        val model = opened(); val reads = fake.reads
        fake.after = { fake.members = fake.members.filterNot { it.id == 9L }; throw ApiFailure(FailureKind.HTTP, 404, "membership_not_found") }
        model.setModerator(model.member(9), true); advanceUntilIdle()
        assertEquals(ChangeResult.REFUSED, model.state.value.outcome!!.result)
        assertEquals("membership_not_found", model.state.value.outcome!!.failure!!.code)
        assertEquals(reads + 1, fake.reads)
        assertTrue(model.state.value.snapshot!!.members.none { it.id == 9L })
        fake.after = { throw ApiFailure(FailureKind.HTTP, 429) }
        model.setModerator(model.member(8), false); advanceUntilIdle()
        assertEquals("Nothing to read again", reads + 1, fake.reads)
        // The room was handed on meanwhile.
        fake.readFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden")
        fake.after = { throw ApiFailure(FailureKind.HTTP, 403, "forbidden") }
        model.setModerator(model.member(8), false); advanceUntilIdle()
        assertNotNull(model.state.value.lost); assertNull(model.state.value.snapshot)
        assertFalse(model.state.value.canChange)
    }

    @Test fun theFormKeepsWhatWasTypedAndSendsTheWholeRoom() = runTest(dispatcher) {
        val model = opened()
        val form = RoomForm.of(model.state.value.snapshot!!.room)
        model.edit(form); assertNull("Nothing changed", model.state.value.form)
        model.save(); advanceUntilIdle(); assertTrue(fake.sent.isEmpty())
        model.edit(form.copy(name = " ")); model.save(); advanceUntilIdle()
        assertEquals("invalid_room_name", model.state.value.problem)
        model.edit(form.copy(minimumAge = "old")); assertNull(model.state.value.problem); model.save()
        assertEquals("invalid_minimum_age", model.state.value.problem)
        assertTrue("Nothing wrong is sent", fake.sent.isEmpty())
        // A minimum age closes the room to guests, whatever was chosen before.
        model.edit(form.copy(name = " Lounge ", minimumAge = "16", guests = "write"))
        fake.after = { throw ApiFailure(FailureKind.HTTP, 429) }
        model.open(42); advanceUntilIdle()
        assertEquals("Reading the room again keeps the form", " Lounge ", model.state.value.form!!.name)
        model.save(); advanceUntilIdle()
        assertEquals("A refusal keeps the form", " Lounge ", model.state.value.form!!.name)
        fake.after = null
        model.save(); advanceUntilIdle()
        assertNull(model.state.value.form)
        assertEquals("Lounge", model.state.value.snapshot!!.room.name)
        assertEquals(RoomSettings(" Lounge ", "Fixture", "public", 16, 900, "none"), fake.saved)
        assertFalse("No room text in any string", model.state.value.toString().contains("Lounge"))
    }

    @Test fun oneLookupPerTapAndTheInvitedPersonLeavesTheResults() = runTest(dispatcher) {
        val model = opened()
        model.updateQuery("a"); model.search(); advanceUntilIdle()
        assertTrue(model.state.value.invalidQuery); assertEquals(0, fake.lookups)
        model.updateQuery(" ann "); assertEquals("Typing asks nothing", 0, fake.lookups)
        model.search(); model.search(); advanceUntilIdle()
        assertEquals(1, fake.lookups); assertEquals("ann", fake.looked)
        assertEquals(listOf(30L, 31L), model.state.value.results!!.map { it.id })
        model.invite(model.state.value.results!!.first()); advanceUntilIdle()
        assertEquals(listOf(31L), model.state.value.results!!.map { it.id })
        assertEquals(listOf(30L, 20L), model.state.value.snapshot!!.invitations.map { it.id })
        assertEquals("Viewer", model.state.value.snapshot!!.invitations.first().invitedBy)
        fake.after = { throw ApiFailure(FailureKind.HTTP, 409, "already_a_member") }
        model.invite(model.state.value.results!!.first()); advanceUntilIdle()
        assertEquals(ChangeResult.REFUSED, model.state.value.outcome!!.result)
        model.updateQuery("bob"); assertNull(model.state.value.results); assertNull(model.state.value.outcome)
    }

    @Test fun leavingForgetsTheRoomButLetsASentChangeFinish() = runTest(dispatcher) {
        val model = opened(); fake.hold = CompletableDeferred()
        model.remove(model.member(8), announce = false); advanceUntilIdle()
        assertTrue(model.state.value.working is RoomChange.Remove)
        model.leave()
        assertEquals(ManageRoomUi(), model.state.value)
        fake.hold!!.complete(Unit); advanceUntilIdle()
        assertEquals(listOf("remove 8 false"), fake.sent); assertTrue("It wasn't cut off", fake.finished)
        assertEquals("And its answer reaches nobody", ManageRoomUi(), model.state.value)
        model.open(42); advanceUntilIdle()
        fake.session.value = fake.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals("Another session starts with nothing", ManageRoomUi(), model.state.value)
    }

    @Test fun aSessionUpdateIsWaitedForAndOnlyManagersAreOffered() = runTest(dispatcher) {
        val model = ManageRoomViewModel(fake); advanceUntilIdle()
        fake.session.value = fake.session.value.copy(busy = true)
        model.open(42); dispatcher.scheduler.runCurrent()
        assertEquals(0, fake.reads); assertTrue(model.state.value.loading)
        fake.session.value = fake.session.value.copy(busy = false); advanceUntilIdle()
        assertEquals(1, fake.reads)
        fun user(vararg roles: String, guest: Boolean = false) = SessionUser(7, "Viewer", roles.toList(), 1, guest)
        assertTrue(canManageRoom(user("member"), room("owner")))
        assertTrue(canManageRoom(user("chat_admin"), room(null)))
        assertFalse("A room moderator doesn't", canManageRoom(user("member"), room("moderator")))
        assertFalse(canManageRoom(user("global_moderator"), room("member")))
        assertFalse(canManageRoom(user("member", guest = true), room("owner")))
        assertFalse(canManageRoom(null, room("owner")))
    }

    private fun room(role: String?, settings: RoomSettings = RoomSettings("General", "Fixture", "public", 0, 900, "read")) = RoomInfo(42, "general",
        settings.name, settings.infoLine, settings.visibility, settings.minimumAge, settings.inactivityTimeoutSeconds, 7, role, false, settings.guestAccess)

    private inner class Room : RoomManagementOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        var members = listOf(RoomMember(7, "Viewer", "owner", null, true), RoomMember(8, "Mara", "moderator", null, false), RoomMember(9, "Otis", "member", null, false))
        var reads = 0; var lookups = 0; var looked: String? = null
        var saved: RoomSettings? = null
        val sent = mutableListOf<String>()
        var finished = false
        var readFailure: ApiFailure? = null
        /** What the server does once it has a change, before any answer. */
        var after: (() -> Unit)? = null
        var hold: CompletableDeferred<Unit>? = null
        private suspend fun send(what: String) { sent += what; hold?.await(); after?.invoke(); finished = true }
        override suspend fun snapshot(roomId: Long): RoomSnapshot {
            reads++; readFailure?.let { throw it }
            return RoomSnapshot(room("owner"), members, listOf(RoomInvitation(20, "Pia", "Viewer", null)))
        }
        override suspend fun update(roomId: Long, settings: RoomSettings): RoomInfo { send("update"); saved = settings; return room("owner", settings.normalized()) }
        override suspend fun setModerator(roomId: Long, userId: Long, moderator: Boolean) = send("role $userId $moderator")
        override suspend fun remove(roomId: Long, userId: Long, announce: Boolean) = send("remove $userId $announce")
        override suspend fun invite(roomId: Long, userId: Long) = send("invite $userId")
        override suspend fun withdraw(roomId: Long, userId: Long) = send("withdraw $userId")
        override suspend fun candidates(roomId: Long, name: String): List<RoomCandidate> { lookups++; looked = name; return listOf(RoomCandidate(30, "Anna"), RoomCandidate(31, "Anneke")) }
    }
}
