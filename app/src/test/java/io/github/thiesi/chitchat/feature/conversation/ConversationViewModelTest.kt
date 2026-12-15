package io.github.thiesi.chitchat.feature.conversation

import io.github.thiesi.chitchat.core.conversation.ChatPolicy
import io.github.thiesi.chitchat.core.conversation.ConversationContext
import io.github.thiesi.chitchat.core.conversation.ConversationOperations
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.conversation.MessagePage
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.conversation.RoomMessage
import io.github.thiesi.chitchat.core.conversation.RoomMute
import io.github.thiesi.chitchat.core.conversation.RoomPing
import io.github.thiesi.chitchat.core.conversation.SendResult
import io.github.thiesi.chitchat.core.conversation.SHRUG
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Conversations()
    private lateinit var model: ConversationViewModel
    @Before fun setUp() { Dispatchers.setMain(dispatcher); model = ConversationViewModel(fake) }
    @After fun tearDown() { model.cancel(); fake.gate?.complete(Unit); Dispatchers.resetMain() }
    private fun TestScope.open() { model.foreground(); model.open(42); runCurrent() }

    @Test fun loadingNeverAcknowledgesWithoutActualLiveEdgeVisibility() = runTest(dispatcher) {
        model.open(42); advanceUntilIdle()
        model.viewport(null, 3, true); runCurrent(); assertEquals(0, fake.reads)
        model.foreground(); advanceUntilIdle()
        model.viewport(null, null, true); model.viewport(null, 2, true); model.viewport(null, 3, false)
        runCurrent(); assertEquals(0, fake.reads)
        model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(1, fake.reads)
        model.background(); model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(1, fake.reads)
    }

    /** room-commands.md: whatever the screen does with a command, the model itself never posts one as a message. */
    @Test fun onlyACommandThatIsAMessageIsEverPosted() = runTest(dispatcher) {
        open()
        for (text in listOf("/dm Bob just for you", "/topic New", "/help", "/dance")) {
            model.updateDraft(text); model.send(); advanceUntilIdle()
            assertEquals(text, 0, fake.sends); assertEquals("unknown_command", model.state.value.validation); assertEquals(text, model.state.value.draft)
        }
        model.refuseCommand(fake.session.value, 42, "topic_empty"); assertEquals("topic_empty", model.state.value.validation)
        model.refuseCommand(fake.session.value, 43, "direct_empty"); assertEquals("topic_empty", model.state.value.validation)
        model.updateDraft("/shrug oh well"); assertNull(model.state.value.validation)
        model.send(); advanceUntilIdle()
        assertEquals(1, fake.sends); assertEquals("oh well $SHRUG", fake.lastBody); assertEquals("", model.state.value.draft)
        // A phone's keyboard may start with a capital: this must not reach the whole room.
        model.updateDraft("/Ping Bob just for you"); model.send(); advanceUntilIdle()
        assertEquals("/ping Bob just for you", fake.lastBody)
    }

    /** An answer that was lost keeps what was typed, not what was sent. */
    @Test fun aLostShrugKeepsTheTypedCommand() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        model.updateDraft("/shrug"); model.send(); advanceUntilIdle()
        assertEquals(1, fake.sends); assertTrue(model.state.value.uncertainSend); assertEquals("/shrug", model.state.value.draft)
    }

    @Test fun actualReadCursorIsMonotonicAndInitialUnreadDividerDoesNotMove() = runTest(dispatcher) {
        open(); val divider = model.state.value.unreadDividerId
        fake.readResult = 10
        model.viewport(null, 3, true); advanceUntilIdle()
        assertEquals(10L, model.state.value.readCursor); assertEquals(2L, divider)
        model.refresh(); advanceUntilIdle()
        assertEquals(divider, model.state.value.unreadDividerId)
        model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(1, fake.reads)
    }

    @Test fun prependPreservesVisibleIdAndPixelOffset() = runTest(dispatcher) {
        fake.latest = listOf(message(50), message(51)); fake.older = listOf(message(48), message(49))
        open(); model.viewport(TimelineAnchor(50, 17), null, false)
        model.older(); advanceUntilIdle()
        assertEquals(listOf(48L, 49L, 50L, 51L), model.state.value.messages.map { it.id })
        assertEquals(50L, model.state.value.anchor?.id); assertEquals(17, model.state.value.anchor?.offset)
        assertEquals(listOf<Long?>(null, 50), fake.before)
    }

    @Test fun ordinaryRefreshPreservesAvailableAnchorButExplicitLatestScrolls() = runTest(dispatcher) {
        open(); model.viewport(TimelineAnchor(2, 12), null, false)
        val scroll = model.state.value.scrollRequest
        model.refresh(); advanceUntilIdle()
        assertEquals(scroll, model.state.value.scrollRequest); assertEquals(2L, model.state.value.anchor?.id)
        assertEquals(12, model.state.value.anchor?.offset)
        model.latest(); advanceUntilIdle(); assertTrue(model.state.value.scrollRequest > scroll)
        model.viewport(TimelineAnchor(1, 5), null, false); model.refresh(); advanceUntilIdle()
        assertEquals("latest_reset", model.state.value.notice)
    }

    @Test fun aReloadBeforeAnyPositionWasReportedClaimsNoLostSpot() = runTest(dispatcher) {
        open(); model.refresh(); advanceUntilIdle()
        assertTrue(model.state.value.loaded); assertNull(model.state.value.notice)
    }

    @Test fun readFailureDoesNotLoopAndHasAnExplicitRetry() = runTest(dispatcher) {
        open(); fake.readFailure = ApiFailure(FailureKind.NETWORK)
        model.viewport(null, 3, true); advanceUntilIdle()
        assertNotNull(model.state.value.readError)
        model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(1, fake.reads)
        fake.readFailure = null; model.retryRead(); advanceUntilIdle()
        assertEquals(2, fake.reads); assertNull(model.state.value.readError)
    }

    @Test fun readCsrfFailurePreservesPrivateHistoryAndRetriesOnlyExplicitlyAfterSessionRefresh() = runTest(dispatcher) {
        fake.visibility = "private"; fake.pingList = listOf(ping(500)); open()
        model.updateDraft("Private unsent fixture")
        val context = model.state.value.context
        fake.readFailure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed")
        model.viewport(null, 3, true); advanceUntilIdle()
        assertTrue(fake.session.value.refreshRequired)
        assertSame(context, model.state.value.context); assertTrue(model.state.value.loaded)
        assertEquals(listOf(2L, 3L), model.state.value.messages.map { it.id })
        assertEquals(500L, model.state.value.pings.single().id)
        assertEquals("Private unsent fixture", model.state.value.draft)
        assertEquals("csrf_failed", model.state.value.readError?.code); assertNull(model.state.value.error)
        model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(1, fake.reads)
        fake.readFailure = null
        fake.session.value = fake.session.value.copy(busy = true); runCurrent()
        fake.session.value = fake.session.value.copy(busy = false, refreshRequired = false); advanceUntilIdle()
        assertEquals(1, fake.reads)
        model.retryRead(); advanceUntilIdle()
        assertEquals(2, fake.reads); assertEquals(3L, model.state.value.readCursor)
        assertNull(model.state.value.readError); assertEquals("Private unsent fixture", model.state.value.draft)
    }

    @Test fun genuineReadPermissionLossStillClearsRoomContent() = runTest(dispatcher) {
        fake.visibility = "private"; fake.pingList = listOf(ping(500))
        for (status in listOf(403, 404)) {
            fake.readFailure = null; open()
            fake.readFailure = ApiFailure(FailureKind.HTTP, status, "room_forbidden")
            model.viewport(null, 3, true); advanceUntilIdle()
            assertNull(model.state.value.context); assertTrue(model.state.value.messages.isEmpty())
            assertTrue(model.state.value.pings.isEmpty()); assertFalse(model.state.value.loaded)
            assertEquals(status, model.state.value.error?.status)
        }
    }

    @Test fun boundedOldWindowPrunesNewestAndSendReloadsRatherThanStitching() = runTest(dispatcher) {
        fake.latest = (101L..600).map(::message); fake.older = (1L..100).map(::message)
        open(); model.older(); advanceUntilIdle()
        assertEquals(500, model.state.value.messages.size); assertEquals(500L, model.state.value.messages.last().id)
        assertFalse(model.state.value.latestWindow)
        model.viewport(null, 500, true); runCurrent(); assertEquals(0, fake.reads)
        fake.result = SendResult.Message(message(601)); model.updateDraft("New fixture"); model.send(); advanceUntilIdle()
        assertTrue(model.state.value.latestWindow); assertEquals(601L, model.state.value.messages.last().id)
        assertEquals(3, fake.before.size)
    }

    /** #447: entry, Refresh and Latest read a fresh policy; the reload after a confirmed send doesn't. */
    @Test fun entryAndExplicitReadsAreFreshAndTheReloadAfterAConfirmedSendIsNot() = runTest(dispatcher) {
        fake.latest = (101L..600).map(::message); fake.older = (1L..100).map(::message)
        open()
        assertEquals("Entry", listOf(true), fake.fresh)
        model.refresh(); advanceUntilIdle(); assertEquals("Refresh", listOf(true, true), fake.fresh)
        model.older(); advanceUntilIdle(); assertFalse(model.state.value.latestWindow)
        val before = fake.fresh.size
        fake.result = SendResult.Message(message(601)); model.updateDraft("New fixture"); model.send(); advanceUntilIdle()
        assertTrue(model.state.value.latestWindow)
        assertEquals("The reload after a send off the latest window", listOf(false), fake.fresh.drop(before))
        model.latest(); advanceUntilIdle(); assertEquals("Latest", true, fake.fresh.last())
    }

    @Test fun successfulSendClearsOnlyAcknowledgedDraftAndScrollsToOwnMessage() = runTest(dispatcher) {
        open(); val scroll = model.state.value.scrollRequest
        model.updateDraft("Multiline\nfixture"); model.send(); advanceUntilIdle()
        assertEquals("Multiline\nfixture", fake.lastBody); assertEquals("", model.state.value.draft)
        assertEquals(1, fake.sends); assertEquals(4L, model.state.value.messages.last().id)
        assertTrue(model.state.value.scrollRequest > scroll)
    }

    @Test fun pingIsPrivateAndNeverInsertedAsMessageOrReadId() = runTest(dispatcher) {
        fake.pingList = listOf(ping(499)); open(); fake.result = SendResult.Ping(ping(500))
        model.updateDraft("/ping Bob private"); model.send(); advanceUntilIdle()
        assertEquals(listOf(2L, 3L), model.state.value.messages.map { it.id })
        assertEquals(listOf(499L, 500L), model.state.value.pings.map { it.id }); assertEquals("ping_sent", model.state.value.notice)
        model.viewport(null, 3, true); advanceUntilIdle(); assertEquals(3L, fake.lastRead)
    }

    @Test fun ambiguitySurvivesRefreshUntilExplicitDuplicateRiskChoice() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        model.updateDraft("Possibly sent"); model.send(); advanceUntilIdle()
        assertTrue(model.state.value.uncertainSend); assertEquals("Possibly sent", model.state.value.draft)
        model.acknowledgeDuplicateRisk(); model.send(); advanceUntilIdle(); assertEquals(1, fake.sends)
        fake.sendFailure = null; model.refresh(); advanceUntilIdle()
        assertTrue(model.state.value.uncertainSend); assertTrue(model.state.value.reconciledAfterUncertain)
        model.send(); advanceUntilIdle(); assertEquals(1, fake.sends)
        model.acknowledgeDuplicateRisk(); assertEquals(1, fake.sends)
        model.send(); advanceUntilIdle(); assertEquals(2, fake.sends)
    }

    @Test fun malformedOrServerFailureSendDoesNotReplay() = runTest(dispatcher) {
        open()
        for (failure in listOf(ApiFailure(FailureKind.INCOMPATIBLE), ApiFailure(FailureKind.HTTP, 503))) {
            fake.sendFailure = failure; model.updateDraft("Fixture"); model.send(); advanceUntilIdle()
            assertTrue(model.state.value.uncertainSend)
            fake.sendFailure = null; model.refresh(); advanceUntilIdle(); model.acknowledgeDuplicateRisk()
        }
        assertEquals(2, fake.sends)
    }

    @Test fun cancelledSendPreservesDraftAndIgnoresLateSuccess() = runTest(dispatcher) {
        open(); fake.gate = CompletableDeferred()
        model.updateDraft("Keep fixture"); model.send(); runCurrent(); model.background()
        fake.gate!!.complete(Unit); advanceUntilIdle()
        assertEquals("Keep fixture", model.state.value.draft); assertTrue(model.state.value.uncertainSend)
        assertEquals(listOf(2L, 3L), model.state.value.messages.map { it.id })
    }

    @Test fun roomChangeRejectsLateResponseAndDoesNotCarryDraft() = runTest(dispatcher) {
        open(); fake.gate = CompletableDeferred(); val pending = fake.gate!!
        model.updateDraft("Old room"); model.send(); runCurrent()
        fake.gate = null; model.open(43); runCurrent(); pending.complete(Unit); advanceUntilIdle()
        assertEquals(43L, model.state.value.roomId); assertEquals("", model.state.value.draft)
        assertEquals(listOf(2L, 3L), model.state.value.messages.map { it.id })
    }

    @Test fun logoutScrubsContentPingsDraftAndRejectsLateErrors() = runTest(dispatcher) {
        open(); fake.gate = CompletableDeferred(); model.updateDraft("Private draft"); model.send(); runCurrent()
        fake.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT)
        runCurrent(); fake.sendFailure = ApiFailure(FailureKind.NETWORK); fake.gate!!.complete(Unit); advanceUntilIdle()
        assertEquals("", model.state.value.draft); assertTrue(model.state.value.messages.isEmpty())
        assertTrue(model.state.value.pings.isEmpty()); assertNull(model.state.value.error)
    }

    @Test fun authoritativeHistoryDenialClearsContentButKeepsUnsentDraft() = runTest(dispatcher) {
        for (status in listOf(403, 404)) {
            fake.historyFailure = null; open(); model.updateDraft("Keep draft")
            fake.historyFailure = ApiFailure(FailureKind.HTTP, status, "room_forbidden")
            model.refresh(); advanceUntilIdle()
            assertTrue(model.state.value.messages.isEmpty()); assertNull(model.state.value.context)
            assertEquals("Keep draft", model.state.value.draft); assertEquals(status, model.state.value.error?.status)
        }
    }

    @Test fun rateLimitAndRefreshRequirementsPreventPosts() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture")
        fake.session.value = fake.session.value.copy(retryAtMillis = System.currentTimeMillis() + 60_000)
        model.send(); advanceUntilIdle(); assertEquals(0, fake.sends)
        fake.session.value = fake.session.value.copy(retryAtMillis = 0, refreshRequired = true)
        model.send(); advanceUntilIdle(); assertEquals(0, fake.sends)
    }

    /** #426: the app's own refusal says why, by the reason at throw time; never the server's csrf_failed, nothing sent. */
    @Test fun issue426ALocalRefusalSaysWhyAndNeverClaimsCsrfFailed() = runTest(dispatcher) {
        // Send is offered only while the session is ready; these refusals come from a session that stopped being ready
        // between the tap and the request (the launched request hasn't run yet under the test dispatcher).
        open(); model.updateDraft("Fixture")
        val ready = fake.session.value
        model.send(); fake.session.value = ready.copy(busy = true); advanceTimeBy(30_001); runCurrent()
        assertEquals("Still connecting after the wait", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY,
            model.state.value.error?.code)
        // #439: nothing went out, so history isn't marked stale and Send is offered again once the session is ready.
        assertFalse(model.state.value.stale)
        fake.session.value = ready; advanceUntilIdle(); assertTrue("Send is offered again", model.canSend())
        model.send(); fake.session.value = ready.copy(refreshRequired = true); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED, model.state.value.error?.code)
        assertFalse(model.state.value.stale)
        fake.session.value = ready; advanceUntilIdle(); assertTrue(model.canSend())
        model.send(); fake.session.value = ready.copy(storageWarning = true); advanceUntilIdle()
        assertEquals(FailureKind.STORAGE, model.state.value.error?.kind)
        assertFalse(model.state.value.stale)
        assertEquals(0, fake.sends)
        assertFalse("Nothing was sent: never an unknown delivery", model.state.value.uncertainSend)
        assertEquals("The draft stays", "Fixture", model.state.value.draft)
        fake.session.value = ready; advanceUntilIdle()
        model.send(); advanceUntilIdle()
        assertEquals("It goes out once the session is ready, with no history refresh", 1, fake.sends)
    }

    /** #439 (TL): the server's CSRF refusal is checked before any work: history stays current, Send works after Refresh session. */
    @Test fun issue439ACsrfRefusedSendLeavesHistoryCurrentAndSendsAfterRefreshSession() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture"); val ready = fake.session.value
        fake.sendFailure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed"); model.send(); advanceUntilIdle()
        assertEquals("csrf_failed", model.state.value.error?.code)
        assertFalse(model.state.value.stale); assertFalse(model.state.value.uncertainSend)
        assertEquals("Fixture", model.state.value.draft)
        // The repository flags the session; Refresh session clears it.
        fake.sendFailure = null; fake.session.value = ready.copy(refreshRequired = true); runCurrent()
        fake.session.value = ready; advanceUntilIdle()
        assertTrue("Send is offered again", model.canSend())
        model.send(); advanceUntilIdle()
        assertEquals(2, fake.sends); assertEquals("", model.state.value.draft)
    }

    /**
     * #428: a send the server confirmed while another call flagged the session (a csrf_failed elsewhere) is adopted: the
     * repository returns it, and this actor's own fence is identity-only. Never a kept draft with no marker.
     */
    @Test fun issue428ASendConfirmedIntoAFlaggedSessionIsAdoptedNotLeftAsADraft() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture"); val ready = fake.session.value
        fake.onSent = { fake.session.value = ready.copy(refreshRequired = true) }
        model.send(); advanceUntilIdle()
        assertEquals(1, fake.sends)
        assertEquals("The confirmed send clears its draft", "", model.state.value.draft)
        assertFalse("Delivered, never uncertain", model.state.value.uncertainSend)
        assertTrue("The flag stays set", fake.session.value.refreshRequired)
        assertFalse("Nothing more until Refresh session", model.canSend())
    }

    /** #428 (TL): the app's own refusal of the send's own request (a flag set since the readiness check) is definite. */
    @Test fun issue428ALocallyRefusedSendKeepsTheDraftAndNothingIsUnknown() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture")
        fake.sendFailure = ApiFailure(FailureKind.HTTP, code = io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED); model.send(); advanceUntilIdle()
        assertEquals("Its line names why", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED, model.state.value.error?.code)
        assertNull("A local refusal, never a server status", model.state.value.error?.status)
        assertFalse("Definite, never unknown", model.state.value.uncertainSend)
        assertFalse("History as current as it was", model.state.value.stale)
        assertEquals("The draft stays", "Fixture", model.state.value.draft)
        assertEquals("Never resent", 1, fake.sends)
    }

    /** #442: the not-ready refusal (a bootstrap or policy write running) is the same definite local refusal. */
    @Test fun issue442ANotReadySendKeepsTheDraftAndNothingIsUnknown() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture")
        fake.sendFailure = io.github.thiesi.chitchat.core.session.busyRefusal(); model.send(); advanceUntilIdle()
        assertEquals("Still connecting", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY, model.state.value.error?.code)
        assertFalse("Definite, never unknown", model.state.value.uncertainSend)
        assertFalse("History as current as it was", model.state.value.stale)
        assertEquals("The draft stays", "Fixture", model.state.value.draft)
        assertEquals("Never resent", 1, fake.sends)
    }

    /** Guard (#442): a dropped connection on the send itself stays possibly delivered. */
    @Test fun issue442ANetworkFailureOnASendStaysUncertain() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture")
        fake.sendFailure = ApiFailure(FailureKind.NETWORK); model.send(); advanceUntilIdle()
        assertTrue("May have been delivered", model.state.value.uncertainSend)
        assertEquals(1, fake.sends)
    }

    /** Guard (#428): a cancelled caller job stays a cancellation, never a refusal line. */
    @Test fun issue428ACancelledSendJobStaysACancellation() = runTest(dispatcher) {
        open(); model.updateDraft("Fixture"); fake.cancelSend = true; model.send(); advanceUntilIdle()
        assertNull("No refusal line", model.state.value.error)
        assertEquals("The draft stays", "Fixture", model.state.value.draft)
        assertEquals(1, fake.sends)
    }

    @Test fun muteNonmemberAndReadonlyGuestCannotPost() = runTest(dispatcher) {
        fake.mute = RoomMute(1, "room", 42, null, "Fixture reason"); open()
        model.updateDraft("Fixture"); model.send(); advanceUntilIdle(); assertEquals(0, fake.sends)
        fake.mute = null; fake.role = null; model.refresh(); advanceUntilIdle(); model.send(); advanceUntilIdle()
        assertEquals(0, fake.sends)
        fake.role = "member"; fake.guestAccess = "read"
        fake.session.value = fake.session.value.copy(user = SessionUser(7, "Guest", listOf("member"), 1, true))
        model.refresh(); advanceUntilIdle(); model.send(); advanceUntilIdle(); assertEquals(0, fake.sends)
    }

    @Test fun ignoredSenderMessagesAreRetainedForExplicitRevealButPingsAreHidden() = runTest(dispatcher) {
        fake.ignored = setOf(8); fake.pingList = listOf(ping(500)); open()
        assertEquals(2, model.state.value.messages.size); assertTrue(model.state.value.pings.isEmpty())
        model.reveal(2); assertTrue(2L in model.state.value.revealed)
        model.background(); assertTrue(model.state.value.revealed.isEmpty())
    }

    @Test fun invalidCommandsAndLengthNeverPost() = runTest(dispatcher) {
        open()
        for (body in listOf("/me", "/ping", "/unknown fixture", "x".repeat(4001))) {
            model.updateDraft(body); model.send(); advanceUntilIdle(); assertNotNull(model.state.value.validation)
        }
        assertEquals(0, fake.sends)
    }

    @Test fun pingTarget404KeepsAuthorizedHistoryAndDraftWithoutAmbiguity() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.HTTP, 404, "ping_target_not_found")
        model.updateDraft("/ping Missing fixture"); model.send(); advanceUntilIdle()
        assertEquals(2, model.state.value.messages.size); assertNotNull(model.state.value.context)
        assertFalse(model.state.value.uncertainSend); assertEquals("/ping Missing fixture", model.state.value.draft)
        assertEquals(1, fake.sends)
    }

    @Test fun roomNotFoundOnSendIsADefiniteRefusalThatKeepsTheDraft() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.HTTP, 404, "room_not_found")
        model.updateDraft("Unsent fixture"); model.send(); advanceUntilIdle()
        assertEquals(ROOM_UNAVAILABLE_ON_SEND, model.state.value.error?.code)
        assertFalse("Definite, never unknown", model.state.value.uncertainSend)
        assertEquals("The draft stays", "Unsent fixture", model.state.value.draft)
        assertEquals("Never replayed", 1, fake.sends)
    }

    // O3b3b (play-readiness.md §1 "Write refusals"): 403 rules_acceptance_required is a definite refusal. The draft
    // stays, no unknown state is set, and accepting the rules afterwards (the session changes) resends nothing.
    private fun rulesRefusal() = ApiFailure(FailureKind.HTTP, 403, "rules_acceptance_required")
    private fun acceptRules() { fake.session.value = fake.session.value.copy(rulesRefused = false,
        rules = io.github.thiesi.chitchat.core.policies.RulesStatus(4, null, false)) }

    @Test fun aRulesRefusedSendKeepsTheDraftSetsNoUnknownAndNeverResends() = runTest(dispatcher) {
        open(); fake.sendFailure = rulesRefusal()
        model.updateDraft("Unsent fixture"); model.send(); advanceUntilIdle()
        assertFalse("Definite, never unknown", model.state.value.uncertainSend)
        assertEquals("The draft stays", "Unsent fixture", model.state.value.draft)
        assertNotNull("Reading continues", model.state.value.context); assertEquals(2, model.state.value.messages.size)
        fake.sendFailure = null; acceptRules(); advanceUntilIdle()
        assertEquals("Nothing resends after I agree", 1, fake.sends)
        assertEquals("Unsent fixture", model.state.value.draft)
    }

    /** #438: the same for 403 username_change_required; the screen words it from the code. */
    @Test fun aSendRefusedForTheUsernameKeepsTheDraftAndIsNotUnknown() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.HTTP, 403, "username_change_required")
        model.updateDraft("Unsent fixture"); model.send(); advanceUntilIdle()
        assertFalse(model.state.value.uncertainSend); assertEquals("Unsent fixture", model.state.value.draft)
        assertEquals("username_change_required", model.state.value.error?.code)
        assertNotNull("Reading continues", model.state.value.context); assertEquals(1, fake.sends)
    }

    @Test fun aRulesRefusedPingKeepsTheDraftSetsNoUnknownAndNeverResends() = runTest(dispatcher) {
        open(); fake.sendFailure = rulesRefusal()
        model.updateDraft("/ping Bob fixture"); model.send(); advanceUntilIdle()
        assertEquals("/ping Bob fixture", fake.lastBody)
        assertFalse(model.state.value.uncertainSend)
        assertEquals("/ping Bob fixture", model.state.value.draft)
        fake.sendFailure = null; acceptRules(); advanceUntilIdle()
        assertEquals(1, fake.sends)
    }

    // #323b1: the send's or ping's own `429 rate_limited` (server or local gate) is definite: the line, not the error; the
    // draft and reply stay, nothing is unknown, nothing resends. A proxy 429 keeps today's handling.
    private fun limited(seconds: Long?, local: Boolean = false) = ApiFailure(FailureKind.HTTP, 429, "rate_limited", seconds, localGate = local)

    @Test fun aRateLimitedSendShowsItsLineKeepsTheDraftAndNeverResends() = runTest(dispatcher) {
        open(); fake.sendFailure = limited(120)
        model.updateDraft("Unsent fixture"); model.send(); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_SEND, true),
            model.state.value.sendLimit)
        assertNull("The line, not the error", model.state.value.error)
        assertFalse("Definite, never unknown", model.state.value.uncertainSend)
        assertEquals("The draft stays", "Unsent fixture", model.state.value.draft)
        assertNotNull("Reading continues", model.state.value.context)
        // Nothing changed on the server: history isn't stale and Send stays enabled (PL, TL).
        assertFalse("Not stale", model.state.value.stale)
        assertTrue("Send stays enabled", model.canSend())
        assertEquals("The first refusal is the notice's appearance, not a repeat", 0, model.state.value.sendLimitRepeats)
        assertEquals("Every refusal is one keyboard-hide check, the first included", 1, model.state.value.sendLimitRefusals)
        // A tap during the wait: the local gate refuses, nothing is sent, and the line stays.
        fake.sendFailure = limited(119, local = true); model.send(); advanceUntilIdle()
        assertNotNull(model.state.value.sendLimit); assertEquals("Unsent fixture", model.state.value.draft)
        assertEquals("Each refused tap flips Send's spoken parity once", 1, model.state.value.sendLimitRepeats)
        model.send(); advanceUntilIdle()
        assertEquals(2, model.state.value.sendLimitRepeats)
        assertEquals(3, model.state.value.sendLimitRefusals)
        // A known wait isn't dropped by an edit; nothing resends by itself.
        model.updateDraft("Edited fixture"); advanceTimeBy(1_000_000); advanceUntilIdle()
        assertNotNull("A known wait stays until its deadline", model.state.value.sendLimit)
        assertEquals("Later content survives", "Edited fixture", model.state.value.draft)
        assertEquals("Each send was one explicit press", 3, fake.sends)
        fake.sendFailure = null; model.send(); advanceUntilIdle()
        assertNull("A confirmed send clears it", model.state.value.sendLimit)
    }

    /** #323b3 (PL): the @room/@here wait, its silent end once the draft has no counted mention, and send precedence. */
    @Test fun aBroadcastWaitShowsItsOwnLineAndEndsWhenTheMentionGoes() = runTest(dispatcher) {
        open(); fake.sendFailure = limited(120)
        model.updateDraft("Hello @room fixture"); model.send(); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION, true), model.state.value.sendLimit)
        assertFalse("Definite", model.state.value.uncertainSend); assertEquals("Hello @room fixture", model.state.value.draft)
        model.updateDraft("Hello @rooms fixture") // @rooms isn't counted by the server.
        assertNull("Removing the mention ends the line, silently", model.state.value.sendLimit)
        assertEquals("No parity flip: silent", 0, model.state.value.sendLimitRepeats)
        model.updateDraft("Hello @room fixture")
        assertNull("Typing it back doesn't bring the line back", model.state.value.sendLimit)
        // The next refused tap does (the local gate).
        fake.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 110, localGate = true, gatedBudget = io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION)
        model.send(); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION, model.state.value.sendLimit?.budget)
        // A known room_send wait refuses it under room_send: only the send line shows (PL precedence).
        fake.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 30, localGate = true, gatedBudget = io.github.thiesi.chitchat.core.session.RateBudget.ROOM_SEND)
        model.send(); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_SEND, model.state.value.sendLimit?.budget)
        assertEquals("Each send was one explicit press", 3, fake.sends)
    }

    @Test fun aRateLimitedPingUsesThePingBudgetAndAnUnknownWaitEndsAtTheNextEdit() = runTest(dispatcher) {
        open(); fake.sendFailure = limited(null)
        model.updateDraft("/ping Bob fixture"); model.send(); advanceUntilIdle()
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_PING, false),
            model.state.value.sendLimit)
        assertFalse(model.state.value.uncertainSend); assertEquals("/ping Bob fixture", model.state.value.draft)
        model.updateDraft("/ping Bob fixture!")
        assertNull("An unknown wait ends at the next interaction", model.state.value.sendLimit)
        assertEquals(1, fake.sends)
    }

    @Test fun aProxy429OnASendKeepsTodaysHandling() = runTest(dispatcher) {
        open(); fake.sendFailure = ApiFailure(FailureKind.HTTP, 429, null, 40)
        model.updateDraft("Unsent fixture"); model.send(); advanceUntilIdle()
        assertNull("No rate line for a proxy's 429", model.state.value.sendLimit)
        assertEquals(429, model.state.value.error?.status)
        assertFalse(model.state.value.uncertainSend); assertEquals("Unsent fixture", model.state.value.draft)
    }

    private class Conversations : ConversationOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 1, false)))
        var latest = listOf(message(2), message(3)); var older = listOf(message(1))
        var result: SendResult = SendResult.Message(message(4))
        var sendFailure: ApiFailure? = null; var historyFailure: ApiFailure? = null
        /** #428: runs once the server confirmed the send, before the result comes back (another call flags the session). */
        var onSent: (() -> Unit)? = null
        var cancelSend = false
        var readFailure: ApiFailure? = null
        var gate: CompletableDeferred<Unit>? = null
        var sends = 0; var reads = 0; var lastRead = 0L; var readResult: Long? = null; var lastBody = ""
        val before = mutableListOf<Long?>()
        var ignored = emptySet<Long>(); var mute: RoomMute? = null; var role: String? = "member"; var guestAccess = "none"
        var visibility = "public"
        var pingList = emptyList<RoomPing>()
        override suspend fun context(roomId: Long) = ConversationContext(RoomInfo(roomId, "lounge", "Lounge", "", visibility, 0, 0, 7,
            role, false, guestAccess, 2, 1, mute), ChatPolicy(ignored, null, DisplayPreferences()))
        /** #447: each context read's freshness (true = a bootstrap), in order. */
        val fresh = mutableListOf<Boolean>()
        override suspend fun context(roomId: Long, fresh: Boolean): ConversationContext { this.fresh += fresh; return context(roomId) }
        override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
            before += beforeId; historyFailure?.let { throw it }
            val messages = if (beforeId == null) latest else older
            return MessagePage(messages, messages.firstOrNull()?.id, beforeId == null)
        }
        override suspend fun pings(roomId: Long) = pingList
        override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult {
            sends++; lastBody = body; gate?.let { withContext(NonCancellable) { it.await() } }
            if (cancelSend) throw kotlinx.coroutines.CancellationException("Caller job cancelled") // #428 guard: what a cancelled caller job throws.
            sendFailure?.let { throw it }
            onSent?.invoke()
            // The server changes independently; a cancelled native response must still be rejected.
            (result as? SendResult.Message)?.let { latest = latest + it.message }
            return result
        }
        override suspend fun read(roomId: Long, messageId: Long): Long {
            reads++; lastRead = messageId; readFailure?.let {
                if (it.code == "csrf_failed") session.value = session.value.copy(refreshRequired = true)
                throw it
            }; return readResult ?: messageId
        }
    }
    companion object {
        private fun message(id: Long) = RoomMessage(id, 42, 8, "Bob", "text", "Fixture $id", false, "2026-10-20 12:00:00+00")
        private fun ping(id: Long) = RoomPing(id, 42, MessagePerson(8, "Bob"), MessagePerson(7, "Alice"), "Private fixture", "2026-10-20T12:00:00+00:00")
    }
}
