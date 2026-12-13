package io.github.thiesi.chitchat.feature.picture

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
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

/** Your own picture: one request per tap, never resent, and a lost answer is checked by reading the profile. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = Server()
    private val codec = Codec()
    private lateinit var model: PictureViewModel<String>
    private val state get() = model.state.value
    @Before fun setUp() { Dispatchers.setMain(dispatcher); model = PictureViewModel(server, codec, null) }
    @After fun tearDown() { model.leave(); Dispatchers.resetMain() }

    @Test fun aChosenSquareIsUploadedOnceAndShown() = runTest(dispatcher) {
        model.load(); advanceUntilIdle()
        assertEquals(OwnPicture(true, null), state.own)
        model.picked("photo"); advanceUntilIdle()
        assertNotNull(state.crop); assertEquals("Nothing is sent by choosing", 0, server.uploads)
        model.crop { it.zoomed(2f) }
        val chosen = state.crop
        model.save(); model.save(); advanceUntilIdle()
        assertEquals(1, server.uploads); assertEquals(chosen, codec.rendered)
        assertEquals(PictureNotice.SAVED, state.notice); assertEquals(5L, state.own?.version)
        assertNull("The photo is gone from memory", state.picked)
    }

    @Test fun aRefusalKeepsThePhotoAndAnUnusableOneDoesNot() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        model.save(); advanceUntilIdle()
        assertEquals(429, state.error?.status); assertNotNull(state.crop); assertNull(state.unknown)
        server.failure = ApiFailure(FailureKind.HTTP, 415, "avatar_type_not_allowed")
        model.save(); advanceUntilIdle()
        assertEquals(PictureNotice.REFUSED, state.notice); assertNull(state.crop)
        assertEquals(2, server.uploads)
    }

    @Test fun aLostAnswerIsCheckedNeverResent() = runTest(dispatcher) {
        server.version = 3
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.failure = ApiFailure(FailureKind.TIMEOUT)
        model.save(); advanceUntilIdle()
        assertEquals(PictureUnknown.SAVE, state.unknown); assertNull(state.crop)
        model.picked("other"); model.remove(); model.load(); advanceUntilIdle()
        assertEquals("Only Check works now", PictureUnknown.SAVE, state.unknown); assertEquals(1, server.reads)
        server.failure = null; server.version = 4 // It had arrived.
        model.check(); advanceUntilIdle()
        assertEquals(PictureNotice.SAVED, state.notice); assertEquals(4L, state.own?.version); assertNull(state.unknown)
        assertEquals(1, server.uploads)
    }

    @Test fun aCheckThatFindsNothingChangedSaysSo() = runTest(dispatcher) {
        server.version = 3
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.failure = ApiFailure(FailureKind.NETWORK)
        model.save(); advanceUntilIdle()
        model.check(); advanceUntilIdle()
        assertEquals("A failed check leaves the question open", PictureUnknown.SAVE, state.unknown); assertNotNull(state.error)
        server.failure = null
        model.check(); advanceUntilIdle()
        assertEquals(PictureNotice.NOT_SAVED, state.notice)
    }

    @Test fun removingIsOnePostAndAlreadyGoneCounts() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.remove(); advanceUntilIdle()
        assertEquals("Nothing to remove", 0, server.removals)
        server.version = 3; model.load(); advanceUntilIdle()
        server.failure = ApiFailure(FailureKind.HTTP, 404, "avatar_not_found")
        model.remove(); advanceUntilIdle()
        assertEquals(PictureNotice.REMOVED, state.notice); assertNull(state.own?.version); assertEquals(1, server.removals)
    }

    @Test fun picturesTurnedOffOnTheServerIsNotAnError() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.failure = ApiFailure(FailureKind.HTTP, 503, "avatars_unavailable")
        model.save(); advanceUntilIdle()
        assertEquals(false, state.own?.supported); assertNull(state.error); assertNull(state.unknown)
    }

    @Test fun leavingLetsASentChangeFinishAndDropsThePhoto() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        model.leave()
        assertNull(state.picked); assertEquals(0, server.uploads)
        model.picked("photo"); advanceUntilIdle()
        server.hold = CompletableDeferred()
        model.save(); advanceUntilIdle()
        model.leave(); server.hold!!.complete(Unit); advanceUntilIdle()
        assertEquals(1, server.uploads); assertEquals(5L, state.own?.version); assertNull(state.work)
    }

    @Test fun aRefusalAfterLeavingDoesNotBringThePhotoBack() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.hold = CompletableDeferred(); server.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        model.save(); advanceUntilIdle()
        model.leave()
        assertNull("Gone at once", state.picked); assertNull(state.crop); assertEquals(PictureWork.SAVING, state.work)
        server.hold!!.complete(Unit); advanceUntilIdle()
        assertNull(state.picked); assertNull(state.crop); assertNull(state.work); assertEquals(429, state.error?.status)
        assertEquals(1, server.uploads)
    }

    @Test fun aChangedSessionDropsEverything() = runTest(dispatcher) {
        model.load(); advanceUntilIdle(); model.picked("photo"); advanceUntilIdle()
        server.hold = CompletableDeferred()
        model.save(); advanceUntilIdle()
        server.session.value = server.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals(PictureUiState(), state)
        server.hold!!.complete(Unit); advanceUntilIdle()
        assertEquals("The old answer changes nothing", PictureUiState(), state)
    }

    @Test fun anUnreadablePhotoSaysSo() = runTest(dispatcher) {
        model.load(); advanceUntilIdle()
        model.picked("broken"); advanceUntilIdle()
        assertEquals(PictureNotice.UNREADABLE, state.notice); assertNull(state.crop); assertNotNull(state.own)
    }

    private class Codec : PictureCodec<String> {
        var rendered: PictureCrop? = null
        override suspend fun open(source: String) = if (source == "broken") null else PickedPicture(1200, 900, null)
        override suspend fun render(picture: PickedPicture, crop: PictureCrop): ByteArray { rendered = crop; return byteArrayOf(1) }
    }

    private class Server : OwnPictureOperations {
        override val session = MutableStateFlow(SessionState(phase = SessionPhase.AUTHENTICATED, generation = 1,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        var version: Long? = null
        var failure: ApiFailure? = null
        var hold: CompletableDeferred<Unit>? = null
        var reads = 0; var uploads = 0; var removals = 0
        override suspend fun read(expected: SessionState): OwnPicture { reads++; failure?.let { throw it }; return OwnPicture(true, version) }
        override suspend fun upload(expected: SessionState, jpeg: ByteArray): Long {
            uploads++; hold?.await(); failure?.let { throw it }; version = 5; return 5
        }
        override suspend fun remove(expected: SessionState) { removals++; failure?.let { throw it }; version = null }
    }
}
