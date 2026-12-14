package io.github.thiesi.chitchat.feature.moderation

import io.github.thiesi.chitchat.core.moderation.GuestPowers
import io.github.thiesi.chitchat.core.moderation.ModerationAction
import io.github.thiesi.chitchat.core.moderation.ModerationKind
import io.github.thiesi.chitchat.core.moderation.ModerationOperations
import io.github.thiesi.chitchat.core.moderation.ModerationSpan
import io.github.thiesi.chitchat.core.moderation.PersonModeration
import io.github.thiesi.chitchat.core.moderation.Restriction
import io.github.thiesi.chitchat.core.moderation.RoomPowers
import io.github.thiesi.chitchat.core.moderation.ServerPowers
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Moderating in place: one request per decision, and a lost answer is settled by reading the person, never by resending. */
@OptIn(ExperimentalCoroutinesApi::class)
class ModerationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = Server()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.opened(): ModerationViewModel {
        val model = ModerationViewModel(server, server); advanceUntilIdle()
        assertTrue(model.open(server.session.value, server.person(), "room"))
        return model
    }
    private val ModerationViewModel.result get() = state.value.outcome?.result

    @Test fun whatIsOfferedFollowsTheProfileAlone() {
        assertEquals(listOf(ModerationKind.MAKE_MODERATOR, ModerationKind.MUTE_IN_ROOM, ModerationKind.REMOVE_FROM_ROOM,
            ModerationKind.MUTE_EVERYWHERE, ModerationKind.REQUIRE_NAME, ModerationKind.REMOVE_PICTURE, ModerationKind.SIGN_OUT, ModerationKind.BAN),
            server.person().kinds())
        server.role = "moderator"; server.roomMute = MUTE; server.mute = MUTE; server.ban = MUTE; server.nameRequired = true; server.picture = false
        assertEquals(listOf(ModerationKind.REMOVE_MODERATOR, ModerationKind.UNMUTE_IN_ROOM, ModerationKind.REMOVE_FROM_ROOM,
            ModerationKind.UNMUTE_EVERYWHERE, ModerationKind.SIGN_OUT, ModerationKind.UNBAN), server.person().kinds())
        server.guest = true
        assertEquals(listOf(ModerationKind.END_VISIT, ModerationKind.BLOCK_CONNECTION), server.person().kinds())
        assertFalse(ProfileSnapshot(server.person().profile, 43, true).offersModeration())
    }

    @Test fun nothingOpensForYourselfAnotherSessionOrWithoutRights() = runTest(dispatcher) {
        val model = ModerationViewModel(server, server); advanceUntilIdle()
        val session = server.session.value
        assertFalse(model.open(session, server.person(id = 7), "room"))
        assertFalse(model.open(session.copy(generation = 2), server.person(), "room"))
        server.picture = false
        assertFalse(model.open(session, ProfileSnapshot(server.person().profile, 43, true), "room"))
        assertFalse(model.state.value.open)
    }

    @Test fun aDecisionIsAskedFirstAndSentOnce() = runTest(dispatcher) {
        val model = opened()
        model.choose(ModerationKind.MUTE_IN_ROOM)
        assertFalse("A length comes first", model.state.value.form!!.complete)
        model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty())
        // Two changes in one frame both count.
        model.edit { it.copy(span = ModerationSpan.DAY) }; model.edit { it.copy(reason = "Private reason") }; model.edit { it.copy(announce = true) }
        model.confirm(); model.confirm(); advanceUntilIdle()
        val action = server.sent.single()
        assertEquals(ModerationKind.MUTE_IN_ROOM, action.kind); assertEquals(8L, action.userId); assertEquals(43L, action.roomId)
        assertEquals(ModerationSpan.DAY, action.span); assertEquals("Private reason", action.reason); assertTrue(action.announce)
        assertEquals(ModerationResult.DONE, model.result); assertNull(model.state.value.form)
        assertEquals("What's offered is read again", 1, server.reads)
        assertTrue(ModerationKind.UNMUTE_IN_ROOM in model.state.value.snapshot!!.kinds())
        assertFalse(model.state.value.toString().contains("Private")); assertFalse(action.toString().contains("Private"))
        // Lifting it needs no question, and names the mute it was shown.
        model.choose(ModerationKind.UNMUTE_IN_ROOM); advanceUntilIdle()
        assertEquals(MUTE.id, server.sent.last().restriction); assertEquals(2, server.sent.size)
    }

    @Test fun aNewUsernameNeedsAReasonAndALongOneIsNeverCut() = runTest(dispatcher) {
        val model = opened()
        model.choose(ModerationKind.REQUIRE_NAME); assertFalse(model.state.value.form!!.complete)
        model.edit { it.copy(reason = "  ") }; assertFalse(model.state.value.form!!.complete)
        model.edit { it.copy(reason = "a".repeat(501)) }
        assertTrue(model.state.value.form!!.tooLong); assertFalse(model.state.value.form!!.complete)
        model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty())
        assertEquals(501, model.state.value.form!!.reason.length)
        model.edit { it.copy(reason = "a".repeat(500)) }; assertTrue(model.state.value.form!!.complete)
        model.cancelForm(); assertNull(model.state.value.form); assertTrue(server.sent.isEmpty())
    }

    /** A length the kind doesn't offer is never sent, and never reaches the request (#530 review). */
    @Test fun onlyALengthTheKindOffersCanBeSent() = runTest(dispatcher) {
        server.guest = true
        val model = opened()
        model.choose(ModerationKind.BLOCK_CONNECTION)
        model.edit { it.copy(span = ModerationSpan.OPEN) }; assertFalse(model.state.value.form!!.complete)
        model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty()); assertNull(model.result)
        model.edit { it.copy(span = ModerationSpan.MONTH) }; model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty())
        model.edit { it.copy(span = ModerationSpan.WEEK) }; assertTrue(model.state.value.form!!.complete)
        model.confirm(); advanceUntilIdle()
        assertEquals(listOf(ModerationSpan.WEEK), server.sent.map { it.span })
    }

    @Test fun aLengthOutsideTheKindsListOrOnAKindWithoutOneIsNeverSent() = runTest(dispatcher) {
        val model = opened()
        model.choose(ModerationKind.BAN); model.edit { it.copy(span = ModerationSpan.HOUR) }
        assertFalse(model.state.value.form!!.complete); model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty())
        model.cancelForm()
        model.choose(ModerationKind.SIGN_OUT); model.edit { it.copy(span = ModerationSpan.DAY) }
        assertFalse(model.state.value.form!!.complete); model.confirm(); advanceUntilIdle(); assertTrue(server.sent.isEmpty())
    }

    @Test fun aLostAnswerIsSettledByReadingThePerson() = runTest(dispatcher) {
        val model = opened()
        // It happened.
        server.after = { throw ApiFailure(FailureKind.TIMEOUT) }
        model.choose(ModerationKind.BAN); model.edit { it.copy(span = ModerationSpan.OPEN) }; model.confirm(); advanceUntilIdle()
        assertEquals(ModerationResult.DONE, model.result); assertEquals(1, server.sent.size); assertEquals(1, server.reads)
        // It didn't.
        server.works = false
        model.choose(ModerationKind.UNBAN); advanceUntilIdle()
        assertEquals(ModerationResult.NOT_THERE, model.result); assertTrue(model.state.value.canAct)
        // A profile doesn't say who is signed in.
        model.choose(ModerationKind.SIGN_OUT); model.confirm(); advanceUntilIdle()
        assertEquals(ModerationResult.UNKNOWABLE, model.result); assertEquals(3, server.sent.size)
    }

    @Test fun whileNobodyKnowsOnlyCheckIsLeft() = runTest(dispatcher) {
        val model = opened()
        server.after = { server.readFailure = ApiFailure(FailureKind.NETWORK); throw ApiFailure(FailureKind.NETWORK) }
        model.choose(ModerationKind.MAKE_MODERATOR); advanceUntilIdle()
        assertEquals(ModerationResult.UNSURE, model.result); assertFalse(model.state.value.canAct)
        model.choose(ModerationKind.MAKE_MODERATOR); model.choose(ModerationKind.BAN); advanceUntilIdle()
        assertNull(model.state.value.form); assertEquals(1, server.sent.size)
        server.readFailure = null; server.after = null
        model.check(); model.check(); advanceUntilIdle()
        assertEquals(ModerationResult.DONE, model.result); assertTrue(model.state.value.canAct)
        assertEquals("Check sends nothing", 1, server.sent.size); assertEquals(2, server.reads)
    }

    @Test fun aRefusalKeepsItsReasonAndReadsOnlyWhatMayHaveChanged() = runTest(dispatcher) {
        val model = opened(); server.works = false
        server.after = { throw ApiFailure(FailureKind.HTTP, 403, "forbidden") }
        model.choose(ModerationKind.MAKE_MODERATOR); advanceUntilIdle()
        assertEquals(ModerationResult.REFUSED, model.result); assertEquals(403, model.state.value.outcome!!.failure!!.status)
        assertEquals(1, server.reads)
        server.after = { throw ApiFailure(FailureKind.HTTP, 400, "validation_error") }
        model.choose(ModerationKind.MAKE_MODERATOR); advanceUntilIdle()
        assertEquals(ModerationResult.REFUSED, model.result); assertEquals(1, server.reads)
    }

    @Test fun anEndedVisitLeavesNothingToDo() = runTest(dispatcher) {
        server.guest = true
        val model = opened()
        server.after = { server.readFailure = ApiFailure(FailureKind.HTTP, 404, "user_not_found"); throw ApiFailure(FailureKind.TIMEOUT) }
        model.choose(ModerationKind.END_VISIT); model.confirm(); advanceUntilIdle()
        assertEquals(ModerationResult.DONE, model.result); assertTrue(model.state.value.gone); assertFalse(model.state.value.canAct)
        assertNull(model.state.value.loadError)
    }

    /** Rights that went missing don't prove that a visit ended. */
    @Test fun aProfileWithoutRightsSettlesNothing() {
        val bare = ProfileSnapshot(server.person().profile, 43, true)
        for (kind in ModerationKind.entries.filter { it != ModerationKind.REMOVE_PICTURE })
            assertNull("$kind", bare.shows(ModerationAction(kind, 8, 43)))
    }

    @Test fun leavingStopsShowingItButASentDecisionFinishes() = runTest(dispatcher) {
        val model = opened(); server.hold = CompletableDeferred()
        model.choose(ModerationKind.MAKE_MODERATOR); advanceUntilIdle()
        model.close(); assertTrue("Not while it's being sent", model.state.value.open)
        model.leave("room"); assertTrue(model.state.value.open)
        model.leave("elsewhere"); assertEquals(ModerationUi(), model.state.value)
        server.hold!!.complete(Unit); advanceUntilIdle()
        assertTrue(server.finished); assertEquals(ModerationUi(), model.state.value); assertEquals(0, server.reads)
        assertTrue(model.open(server.session.value, server.person(), "room"))
        server.session.value = server.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals("Another session starts with nothing", ModerationUi(), model.state.value)
    }

    private companion object { val MUTE = Restriction(5, "Private reason", null) }

    private class Server : ModerationOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("global_moderator"), 1, false)))
        var role: String? = "member"; var roomMute: Restriction? = null; var mute: Restriction? = null; var ban: Restriction? = null
        var nameRequired = false; var picture = true; var guest = false
        /** Whether what's sent takes effect, whatever the answer. */
        var works = true
        var reads = 0; var finished = false
        val sent = mutableListOf<ModerationAction>()
        var after: (() -> Unit)? = null
        var readFailure: ApiFailure? = null
        var hold: CompletableDeferred<Unit>? = null

        fun person(id: Long = 8) = ProfileSnapshot(BasicProfile(id, "Private name", "2026-10-19 10:00:00+00", null, guest, picture && !guest,
            if (picture && !guest) 1 else null, picture && !guest), 43, true, null,
            if (guest) PersonModeration(null, null, GuestPowers(canEnd = true, canBlock = true))
            else PersonModeration(RoomPowers(43, "Lounge", role, true, true, true, roomMute),
                ServerPowers(true, true, true, true, nameRequired, ban, mute), null))

        override suspend fun act(expected: SessionState, action: ModerationAction) {
            sent += action; hold?.await()
            if (works) when (action.kind) {
                ModerationKind.MAKE_MODERATOR -> role = "moderator"
                ModerationKind.MUTE_IN_ROOM -> roomMute = MUTE
                ModerationKind.UNMUTE_IN_ROOM -> roomMute = null
                ModerationKind.BAN -> ban = MUTE
                else -> Unit
            }
            after?.invoke(); finished = true
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot {
            reads++; readFailure?.let { throw it }; return person()
        }
    }
}
