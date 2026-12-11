package io.github.thiesi.chitchat.feature.direct

import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.network.*
import io.github.thiesi.chitchat.core.realtime.*
import io.github.thiesi.chitchat.core.session.*
import io.github.thiesi.chitchat.core.targets.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DirectStateTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = Directs()
    private lateinit var thread: DirectThreadViewModel
    private lateinit var inbox: DirectInboxViewModel
    @Before fun start() { Dispatchers.setMain(dispatcher); thread = DirectThreadViewModel(api); inbox = DirectInboxViewModel(api) }
    @After fun stop() {
        thread.background(); inbox.background(); api.gate?.complete(Unit); api.searchGate?.complete(Unit)
        Dispatchers.resetMain()
    }
    private fun TestScope.open() { thread.open(8); thread.foreground(); runCurrent(); assertTrue(thread.state.value.loaded) }

    private suspend fun target(id: Long = 18, peer: Long = 8): TargetSnapshot.DirectMessage {
        api.session.value = api.session.value.copy(privacy = api.privacy,
            chatPolicy = ChatPolicy(emptySet(), null, DisplayPreferences()))
        return TargetSnapshot.DirectMessage(TargetRequest(api.session.value, MessageTarget.DirectMessage(peer, id)),
            api.context(peer), api.history(peer, beforeTarget(id)))
    }
    @Test fun replyAdoptionPreservesTheDraftAndCannotReadNewerIncomingMessages() = runTest(dispatcher) {
        open(); thread.updateDraft("Keep DM reply draft"); assertTrue(thread.adoptTarget(target()))
        assertEquals("Keep DM reply draft", thread.state.value.draft)
        assertEquals(18L, thread.state.value.fixedUpper); assertEquals(18L, thread.state.value.highlightedMessageId)
        assertEquals(18L, thread.state.value.anchor?.id); assertFalse(thread.state.value.latestWindow)
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent(); assertEquals(0, api.reads)
        api.rows = listOf(row(80)); thread.invalidate(); runCurrent(); thread.refresh(); runCurrent()
        assertTrue(thread.state.value.messages.isEmpty()); assertEquals(18L, thread.state.value.fixedUpper)
        assertNull(thread.state.value.highlightedMessageId); assertTrue(thread.state.value.anchorLost)
        thread.background(); thread.foreground(); runCurrent(); assertTrue(thread.state.value.messages.isEmpty())
        thread.latest(); runCurrent(); assertEquals(80L, thread.state.value.messages.single().id)
        assertNull(thread.state.value.fixedUpper); assertNull(thread.state.value.highlightedMessageId)
    }
    @Test fun notificationPreparationInstallsAnotherPeersExactWindowWithoutEntryGetOrRead() = runTest(dispatcher) {
        open(); thread.updateDraft("Old peer draft"); api.rows = listOf(row(18, 9), row(80, 9))
        val snapshot = target(18, 9); val contexts = api.contexts
        assertTrue(thread.prepareTarget(snapshot)); runCurrent()
        assertEquals(contexts, api.contexts); assertEquals(9L, thread.state.value.peerId)
        assertEquals(listOf(18L), thread.state.value.messages.map { it.id }); assertEquals(18L, thread.state.value.fixedUpper)
        assertEquals(18L, thread.state.value.highlightedMessageId); assertFalse(thread.state.value.latestWindow)
        assertFalse(thread.state.value.atLatest); assertFalse(thread.state.value.checkedUnknown)
        assertEquals("Old peer draft", thread.drafts.value[8]?.body)
        thread.foreground(); runCurrent(); thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent()
        assertEquals(0, api.reads); assertEquals(0, api.sends)
        assertEquals(listOf(18L), thread.state.value.messages.map { it.id })
    }
    @Test fun notificationPreparationRetainsUnknownDeliveryAcrossPeersWithoutGrantingResendConsent() = runTest(dispatcher) {
        open(); thread.updateDraft("Unknown old peer draft"); api.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.send(); runCurrent(); assertTrue(thread.state.value.uncertainSend)
        api.rows = listOf(row(18, 9)); assertTrue(thread.prepareTarget(target(18, 9))); thread.updateDraft("Other peer draft")
        api.rows = listOf(row(18)); assertTrue(thread.prepareTarget(target()))
        assertEquals("Unknown old peer draft", thread.state.value.draft); assertTrue(thread.state.value.uncertainSend)
        assertFalse(thread.state.value.checkedUnknown); assertEquals("Other peer draft", thread.drafts.value[9]?.body)
        thread.allowDuplicateRisk(); assertTrue(thread.state.value.uncertainSend); assertEquals(1, api.sends)
    }
    /** `/dm` (room-commands.md): one lookup, the exact name in any case, and never a message. */
    @Test fun aDirectCommandFindsExactlyThatPersonAndSendsNothing() = runTest(dispatcher) {
        val command = DirectCommandViewModel(api); runCurrent()
        command.run(api.session.value, 42, "/dm peer hi", "peer", "hi"); runCurrent()
        val found = command.state.value!!
        assertEquals(DirectCommandStep.FOUND, found.step); assertEquals(8L, found.person!!.id); assertEquals("hi", found.message)
        assertEquals(42L, found.roomId); assertEquals("/dm peer hi", found.draft); assertEquals(0, api.sends)
        command.unsent(found); assertEquals(DirectCommandStep.UNSENT, command.state.value!!.step)
        command.run(api.session.value, 42, "/dm Pe", "Pe", ""); runCurrent()
        assertEquals("The start of a name isn't that person", DirectCommandStep.NOBODY, command.state.value!!.step)
        command.run(api.session.value, 42, "/dm <x>", "<x>", ""); assertEquals(DirectCommandStep.NOBODY, command.state.value!!.step)
        api.searchFailure = ApiFailure(FailureKind.NETWORK)
        command.run(api.session.value, 42, "/dm Peer", "Peer", ""); runCurrent()
        assertEquals(FailureKind.NETWORK, command.state.value!!.failure!!.kind); assertEquals(0, api.sends)
    }
    @Test fun aDirectCommandThatWasLeftOrBelongsToAnotherAccountOpensNothing() = runTest(dispatcher) {
        val command = DirectCommandViewModel(api); runCurrent()
        api.searchGate = CompletableDeferred(); api.ignoreCancellation = true
        command.run(api.session.value, 42, "/dm Peer", "Peer", ""); runCurrent()
        assertEquals(DirectCommandStep.LOOKING, command.state.value!!.step)
        command.clear(); api.searchGate!!.complete(Unit); runCurrent(); assertNull(command.state.value)
        api.searchGate = CompletableDeferred()
        command.run(api.session.value, 42, "/dm Peer", "Peer", ""); runCurrent()
        api.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        api.searchGate!!.complete(Unit); runCurrent(); assertNull(command.state.value)
    }
    @Test fun anEditDropsTheLookupEvenWhenTheSameTextIsTypedAgain() = runTest(dispatcher) {
        val command = DirectCommandViewModel(api); runCurrent()
        api.searchGate = CompletableDeferred(); api.ignoreCancellation = true
        command.run(api.session.value, 42, "/dm Peer", "Peer", ""); runCurrent()
        command.edited(42, "/dm Peer"); command.edited(43, "Another room's text")
        assertEquals(DirectCommandStep.LOOKING, command.state.value!!.step)
        command.edited(42, "/dm Pee"); assertNull(command.state.value)
        command.edited(42, "/dm Peer"); api.searchGate!!.complete(Unit); runCurrent()
        assertNull("Only Send looks somebody up", command.state.value)
        command.run(api.session.value, 42, "/dm Peer", "Peer", ""); runCurrent()
        assertEquals("And a new Send still does", DirectCommandStep.FOUND, command.state.value!!.step)
    }
    @Test fun aStartedDraftWaitsInItsConversationAndNeverReplacesOne() = runTest(dispatcher) {
        val session = api.session.value
        assertTrue(thread.startDraft(session, 8, "Peer", "From the room")); assertEquals(0, api.sends)
        assertEquals("Peer", thread.drafts.value[8]!!.name)
        assertFalse("Something unsent is there", thread.startDraft(session, 8, "Peer", "Another"))
        open(); assertEquals("From the room", thread.state.value.draft); assertEquals(0, api.sends)
        thread.updateDraft(""); assertTrue("Open and empty", thread.startDraft(session, 8, "Peer", "Again"))
        assertEquals("Again", thread.state.value.draft); assertEquals("Again", thread.drafts.value[8]!!.body)
        assertFalse(thread.startDraft(session, 9, "Other", "")); assertFalse(thread.startDraft(session, 7, "Me", "Hi"))
        api.session.value = session.copy(generation = 2); assertFalse(thread.startDraft(session, 9, "Other", "Hi"))
    }
    /** Defect in the existing DM navigation path: a navigated-away text send became unknown delivery. Navigation keeps it. */
    @Test fun navigationKeepsATextSendInFlightAndConfirmsIt() = runTest(dispatcher) {
        open(); thread.updateDraft("Sent while leaving"); api.gate = CompletableDeferred(); api.gated = "send"
        thread.send(); runCurrent(); assertTrue(thread.state.value.sending)
        thread.leavePane(); runCurrent()
        assertTrue("Still sending, not cancelled", thread.state.value.sending); assertFalse(thread.state.value.uncertainSend)
        api.gate!!.complete(Unit); runCurrent()
        assertFalse(thread.state.value.uncertainSend); assertFalse(thread.state.value.sending)
        assertEquals("", thread.state.value.draft); assertEquals(1, api.sends)
    }

    @Test fun navigationKeepsAnAuthorizedReadInFlight() = runTest(dispatcher) {
        open(); api.gate = CompletableDeferred(); api.gated = "read"
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent(); assertEquals(1, api.reads)
        thread.leavePane(); runCurrent()
        assertTrue(thread.state.value.busy); assertFalse(thread.state.value.uncertainRead)
        api.gate!!.complete(Unit); runCurrent()
        assertFalse(thread.state.value.uncertainRead); assertEquals(1, api.reads)
    }

    @Test fun navigationKeepsABlockInFlight() = runTest(dispatcher) {
        open(); api.gate = CompletableDeferred(); api.gated = "block"
        thread.setBlocked(true); runCurrent(); assertEquals(1, api.blocks)
        thread.leavePane(); runCurrent()
        assertFalse(thread.state.value.uncertainBlock)
        api.gate!!.complete(Unit); runCurrent()
        assertFalse(thread.state.value.uncertainBlock); assertTrue(api.relationship.blockedByMe); assertEquals(1, api.blocks)
    }

    /** A genuine app background still cancels a text send in flight and marks unknown delivery, never resent (unchanged). */
    @Test fun aGenuineBackgroundStillCancelsATextSendAsUnknownDelivery() = runTest(dispatcher) {
        open(); thread.updateDraft("Unknown on background"); api.gate = CompletableDeferred(); api.gated = "send"
        thread.send(); runCurrent()
        thread.background(); runCurrent()
        assertTrue(thread.state.value.uncertainSend)
        api.gate!!.complete(Unit); runCurrent()
        assertTrue(thread.state.value.uncertainSend); assertEquals(1, api.sends)
    }

    /**
     * The transition ordering CI hides: thread B's screen has started on the shared model, then thread A's late ON_STOP
     * (a departure) arrives. B keeps its load, draft and state; A's stop changes nothing.
     */
    @Test fun aLateDepartureFromAnOlderThreadLeavesTheNewerThreadAlone() = runTest(dispatcher) {
        val a = Any(); val b = Any()
        api.rows = listOf(row(18, 8), row(28, 9))
        thread.open(8); thread.foreground(a); runCurrent()
        thread.open(9); thread.foreground(b); runCurrent()
        thread.updateDraft("Newer thread draft")
        assertTrue(thread.state.value.loaded); val contexts = api.contexts
        thread.leavePane(a); runCurrent() // A's ON_STOP, after the transition.
        assertEquals(9L, thread.state.value.peerId); assertTrue(thread.state.value.loaded); assertFalse(thread.state.value.stale)
        assertEquals("Newer thread draft", thread.state.value.draft); assertEquals(contexts, api.contexts)
        thread.leavePane(b); runCurrent() // B's own departure still applies.
        assertEquals("Newer thread draft", thread.drafts.value[9]?.body ?: thread.state.value.draft)
    }

    @Test fun notificationPreparationRejectsAnActiveSendWithoutCancellingIt() = runTest(dispatcher) {
        open(); val snapshot = target(); thread.updateDraft("Pending send"); api.gate = CompletableDeferred(); api.gated = "send"
        thread.send(); runCurrent(); assertFalse(thread.canPrepareTarget(snapshot)); assertFalse(thread.prepareTarget(snapshot))
        assertTrue(thread.state.value.sending); assertEquals(1, api.sends)
        api.gate!!.complete(Unit); runCurrent(); assertTrue(thread.prepareTarget(snapshot)); assertEquals(1, api.sends)
    }
    @Test fun notificationPreparationRejectsAnActiveWholePeerRead() = runTest(dispatcher) {
        open(); val snapshot = target(); api.gate = CompletableDeferred(); api.gated = "read"
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent()
        assertEquals(1, api.reads); assertTrue(thread.state.value.busy); assertFalse(thread.prepareTarget(snapshot))
        assertEquals(8L, thread.state.value.peerId); api.gate!!.complete(Unit); runCurrent()
        assertTrue(thread.prepareTarget(snapshot)); assertEquals(1, api.reads)
    }
    @Test fun notificationPreparationRejectsStaleOwnerMissingTargetAndUnknownPolicy() = runTest(dispatcher) {
        open(); val snapshot = target(); assertFalse(thread.prepareTarget(target(99)))
        api.session.value = api.session.value.copy(chatPolicy = null)
        assertFalse(thread.prepareTarget(snapshot)); assertEquals(8L, thread.state.value.peerId)
        api.session.value = api.session.value.copy(generation = 2)
        assertFalse(thread.prepareTarget(snapshot)); runCurrent(); assertNull(thread.state.value.peerId)
    }
    @Test fun notificationPreparationUsesCurrentMuteButNeverTreatsRoomIgnoreAsADirectBlock() = runTest(dispatcher) {
        open(); api.rows = listOf(row(18, 9)); val snapshot = target(18, 9)
        val mute = RoomMute(1, "everywhere", null, null, "Fixture reason")
        api.session.value = api.session.value.copy(chatPolicy = ChatPolicy(setOf(9), mute, DisplayPreferences()))
        assertTrue(thread.prepareTarget(snapshot)); assertSame(mute, thread.state.value.context?.mutedEverywhere)
        assertEquals(listOf(18L), thread.state.value.messages.map { it.id })
    }
    @Test fun adoptionCannotCancelAnActiveWriteOrSupplyUnknownSendConsent() = runTest(dispatcher) {
        open(); val snapshot = target(); thread.updateDraft("Unknown DM reply")
        api.gate = CompletableDeferred(); api.gated = "send"; thread.send(); runCurrent()
        assertFalse(thread.adoptTarget(snapshot)); assertEquals(1, api.sends)
        api.sendFailure = ApiFailure(FailureKind.TIMEOUT); api.gate!!.complete(Unit); runCurrent()
        assertTrue(thread.adoptTarget(snapshot)); assertTrue(thread.state.value.uncertainSend)
        assertFalse(thread.state.value.checkedUnknown); assertEquals("Unknown DM reply", thread.state.value.draft)
        thread.allowDuplicateRisk(); assertTrue(thread.state.value.uncertainSend); assertEquals(1, api.sends)
    }
    @Test fun wrongPeerMissingTargetBackgroundAndOriginalAccountGuardsFailClosed() = runTest(dispatcher) {
        open(); val snapshot = target(); assertFalse(thread.adoptTarget(target(18, 9)))
        assertFalse(thread.adoptTarget(target(99))); thread.background(); assertFalse(thread.adoptTarget(snapshot))
        thread.foreground(); runCurrent(); val original = api.session.value
        api.session.value = api.session.value.copy(generation = 2)
        assertFalse(thread.adoptTarget(snapshot)); thread.open(9, original)
        assertEquals(8L, thread.state.value.peerId); runCurrent(); assertNull(thread.state.value.peerId)
    }
    @Test fun adoptionRebindsMuteAndRoomIgnoreNeverBlocksADirectTarget() = runTest(dispatcher) {
        open(); val snapshot = target(); val mute = RoomMute(3, "everywhere", null, null, "Fixture mute")
        api.session.value = api.session.value.copy(chatPolicy = ChatPolicy(setOf(8), mute, DisplayPreferences()))
        assertTrue(thread.adoptTarget(snapshot)); assertSame(mute, thread.state.value.context?.mutedEverywhere)
        assertEquals(18L, thread.state.value.messages.single().id); assertFalse(thread.canSend())
    }
    @Test fun explicitCurrentEntryCanReplaceTheOldScopeBeforeTheCollectorRuns() = runTest(dispatcher) {
        open(); val old = target(); thread.updateDraft("Old generation draft")
        val replacement = api.session.value.copy(generation = 2); api.session.value = replacement
        thread.open(8, replacement); runCurrent()
        assertTrue(thread.belongsTo(replacement)); assertFalse(thread.belongsTo(old.request.original))
        assertEquals("", thread.state.value.draft); assertTrue(thread.drafts.value.isEmpty())
        assertFalse(thread.adoptTarget(old)); assertEquals(8L, thread.state.value.peerId)
    }
    @Test fun oldRenderedInputSendAndBlockCannotActOnTheSuccessorPeerOrAccount() = runTest(dispatcher) {
        open(); val original = api.session.value
        thread.open(9); runCurrent(); thread.updateDraft("Current peer draft")
        assertFalse(thread.updateDraft(original, 8, "Queued old input"))
        thread.send(original, 8); thread.setBlocked(original, 8, true); runCurrent()
        assertEquals("Current peer draft", thread.state.value.draft); assertEquals(0, api.sends); assertEquals(0, api.blocks)
        api.session.value = api.session.value.copy(generation = 2)
        assertFalse(thread.updateDraft(original, 9, "Old account input"))
        thread.send(original, 9); thread.setBlocked(original, 9, true)
        assertEquals(0, api.sends); assertEquals(0, api.blocks); runCurrent(); assertTrue(thread.drafts.value.isEmpty())
    }
    @Test fun confirmedTargetAccessLossRetiresContentButKeepsAnInterruptedSendUnknown() = runTest(dispatcher) {
        open(); val snapshot = target(); val denied = ApiFailure(FailureKind.HTTP, 403, "forbidden")
        thread.targetDenied(target(18, 9).request, denied)
        thread.targetDenied(snapshot.request, ApiFailure(FailureKind.HTTP, 403, "csrf_failed"))
        assertTrue(thread.state.value.messages.isNotEmpty())
        thread.updateDraft("Draft survives peer access loss"); api.gate = CompletableDeferred(); api.gated = "send"
        thread.send(); runCurrent(); thread.targetDenied(snapshot.request, denied); runCurrent()
        assertTrue(thread.state.value.messages.isEmpty()); assertNull(thread.state.value.context)
        assertTrue(thread.state.value.uncertainSend); assertFalse(thread.state.value.checkedUnknown)
        assertEquals("Draft survives peer access loss", thread.state.value.draft); assertEquals(1, api.sends)
        api.gate!!.complete(Unit); runCurrent(); assertTrue(thread.state.value.messages.isEmpty()); assertEquals(1, api.sends)
    }

    @Test fun wholePeerReadRefetchesAndKeepsUnrenderedRacingArrivalSeparateFromServerUnread() = runTest(dispatcher) {
        open()
        api.onRead = {
            api.rows += row(19)
            thread.viewport(DirectAnchor(18, 0), setOf(18), null, false)
        }
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent()
        assertEquals(1, api.reads); assertEquals(listOf(18L, 19L), thread.state.value.messages.map { it.id })
        assertTrue(thread.state.value.messages.all { it.readAt != null })
        assertEquals(setOf(19L), thread.attention.value[8]?.ids)
        assertTrue(thread.attention.value[8]?.additionalMayBeRead == true)
        val stableAttention = thread.attention.value
        thread.viewport(DirectAnchor(18, 1), setOf(18), null, false)
        assertSame(stableAttention, thread.attention.value) // Scrolling pixels do not emit unchanged attention/UI state.
        thread.viewport(DirectAnchor(19, 0), setOf(19), 19, true); runCurrent()
        assertTrue(thread.attention.value[8]?.ids.isNullOrEmpty()); assertEquals(1, api.reads)
        thread.acknowledgeAdditionalRead(); assertNull(thread.attention.value[8])
    }

    @Test fun noReadBeforeActualViewportOrAtAnOlderWindow() = runTest(dispatcher) {
        api.rows = (1L..130L).map { row(it) }; open(); assertEquals(0, api.reads)
        thread.viewport(DirectAnchor(90, 0), setOf(90), null, false); runCurrent(); assertEquals(0, api.reads)
        repeat(10) { thread.older(); runCurrent() }
        thread.viewport(DirectAnchor(1, 0), setOf(1), null, false); runCurrent(); assertEquals(0, api.reads)
    }

    @Test fun confirmedSendClearsDraftEvenIfFollowingCanonicalGetFails() = runTest(dispatcher) {
        open(); thread.updateDraft("Known send fixture"); api.failAfterSend = true
        thread.send(); runCurrent()
        assertEquals(1, api.sends); assertEquals(99L, thread.state.value.confirmedSendId)
        assertEquals("", thread.state.value.draft); assertFalse(thread.state.value.uncertainSend)
        assertTrue(thread.state.value.stale); assertNotNull(thread.state.value.error)
        assertFalse(thread.state.value.messages.any { it.id == 99L }); assertNull(thread.drafts.value[8])
    }

    @Test fun automaticHintsNeverGrantUnknownDeliveryConsentOrReplayThePost() = runTest(dispatcher) {
        open(); thread.updateDraft("Unknown fixture"); api.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.send(); runCurrent(); assertTrue(thread.state.value.uncertainSend)
        thread.invalidate(); runCurrent(); assertFalse(thread.state.value.checkedUnknown); assertFalse(thread.canSend())
        assertEquals("Unknown fixture", thread.state.value.draft); assertEquals(1, api.sends)
        thread.refresh(); runCurrent(); assertTrue(thread.state.value.checkedUnknown)
        thread.allowDuplicateRisk(); assertFalse(thread.state.value.uncertainSend); assertEquals(1, api.sends)
    }

    @Test fun hintsQueueBehindReadWithoutCancellingOrReplayingIt() = runTest(dispatcher) {
        open(); api.gate = CompletableDeferred(); api.gated = "read"
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent()
        repeat(4) { thread.invalidate() }; runCurrent()
        assertEquals(1, api.contexts); assertEquals(1, api.reads)
        api.gate!!.complete(Unit); runCurrent()
        assertEquals(2, api.contexts); assertEquals(1, api.reads); assertFalse(thread.state.value.busy)
    }

    @Test fun peerSwitchAndBackgroundPreserveSeparateUnknownDraftsAndLogoutScrubsEverything() = runTest(dispatcher) {
        open(); thread.updateDraft("Peer eight"); api.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.send(); runCurrent(); thread.open(9); runCurrent(); thread.updateDraft("Peer nine")
        thread.open(8); runCurrent()
        assertEquals("Peer eight", thread.state.value.draft); assertTrue(thread.state.value.uncertainSend)
        assertFalse(thread.state.value.checkedUnknown); assertEquals("Peer nine", thread.drafts.value[9]?.body)
        api.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        assertNull(thread.state.value.peerId); assertTrue(thread.state.value.messages.isEmpty())
        assertEquals("", thread.state.value.draft); assertTrue(thread.drafts.value.isEmpty()); assertTrue(thread.attention.value.isEmpty())
    }

    @Test fun backgroundDuringSendRecordsUnknownOutcomeWithoutRetryOnReturn() = runTest(dispatcher) {
        open(); api.gate = CompletableDeferred(); api.gated = "send"
        thread.updateDraft("Pending fixture"); thread.send(); runCurrent(); thread.background(); runCurrent()
        assertTrue(thread.state.value.uncertainSend); assertEquals(1, api.sends)
        thread.foreground(); runCurrent(); assertFalse(thread.state.value.checkedUnknown); assertEquals(1, api.sends)
    }

    @Test fun lateUncancellableContextCannotRepopulateSignedOutIdentity() = runTest(dispatcher) {
        api.gate = CompletableDeferred(); api.gated = "context"; api.ignoreCancellation = true
        thread.open(8); thread.foreground(); runCurrent()
        api.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        api.gate!!.complete(Unit); runCurrent()
        assertNull(thread.state.value.context); assertNull(thread.state.value.peerId); assertTrue(thread.state.value.messages.isEmpty())
    }

    @Test fun genericMessagingUnavailabilityDoesNotHideHistoryOrPreventRead() = runTest(dispatcher) {
        api.relationship = DirectRelationship(false, false); open()
        assertFalse(thread.canSend()); assertFalse(thread.state.value.context!!.relationship.blockedByMe)
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent(); assertEquals(1, api.reads)
        thread.setBlocked(false); runCurrent(); assertEquals(1, api.blocks)
        assertFalse(thread.state.value.context!!.relationship.messagingAvailable)
    }

    @Test fun olderLoadingPreservesRawCursorAnchorAndBoundedWindow() = runTest(dispatcher) {
        api.rows = (1L..650L).map { row(it) }; open()
        thread.viewport(DirectAnchor(601, 17), emptySet(), null, false)
        thread.older(); runCurrent(); assertEquals(601L, thread.state.value.anchor?.id); assertEquals(17, thread.state.value.anchor?.offset)
        repeat(10) { thread.older(); runCurrent() }
        assertEquals(500, thread.state.value.messages.size); assertFalse(thread.state.value.latestWindow)
        assertTrue(thread.state.value.newerAvailable)
    }

    /** #323b3b (PL): direct_message_user_search's own refusal is its line, not the error; nothing is sent on its own. */
    @Test fun aRateLimitedPeopleSearchShowsItsLineNotTheError() = runTest(dispatcher) {
        inbox.foreground(); runCurrent()
        api.searchFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", null)
        inbox.updateQuery("Pe"); inbox.search(); runCurrent()
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_USER_SEARCH, false), inbox.state.value.searchLimit)
        assertNull("Its line, not the error", inbox.state.value.searchError)
        assertEquals("The query stays", "Pe", inbox.state.value.query)
        assertEquals(1, inbox.state.value.searchLimitRepeats)
        inbox.updateQuery("Pee"); assertNull("An unknown wait ends at the next edit", inbox.state.value.searchLimit)
        api.searchFailure = null; inbox.search(); runCurrent()
        assertNull(inbox.state.value.searchLimit); assertEquals(listOf(8L), inbox.state.value.results.map { it.id })
    }

    @Test fun inboxCoalescesHintsAndRejectsObsoleteUncancellableSearchResults() = runTest(dispatcher) {
        inbox.foreground(); runCurrent(); assertNotNull(inbox.state.value.inbox)
        api.gate = CompletableDeferred(); api.gated = "inbox"; inbox.invalidate(); runCurrent()
        repeat(4) { inbox.invalidate() }; runCurrent(); assertEquals(2, api.inboxes)
        api.gate!!.complete(Unit); runCurrent(); assertEquals(3, api.inboxes)
        api.searchGate = CompletableDeferred(); api.ignoreCancellation = true
        inbox.updateQuery("Pe"); inbox.search(); runCurrent(); inbox.updateQuery("Other")
        api.searchGate!!.complete(Unit); runCurrent()
        assertEquals("Other", inbox.state.value.query); assertTrue(inbox.state.value.results.isEmpty())
        api.session.value = SessionState(generation = 2, phase = SessionPhase.SIGNED_OUT); runCurrent()
        assertEquals("", inbox.state.value.query); assertNull(inbox.state.value.inbox)
    }

    @Test fun whitespaceDraftIsNotSilentlyLostByUsingDifferentTrimSemantics() = runTest(dispatcher) {
        open(); thread.updateDraft("\u00a0"); thread.open(9); runCurrent(); thread.open(8); runCurrent()
        assertEquals("\u00a0", thread.state.value.draft)
    }

    @Test fun emptyRetainedLatestWindowCanRecoverAfterALargeBurstWithoutDereferencingAMissingUpper() = runTest(dispatcher) {
        open(); api.rows = emptyList(); thread.invalidate(); runCurrent(); assertTrue(thread.state.value.messages.isEmpty())
        api.rows = (800L..1450L).map { row(it) }; thread.invalidate(); runCurrent()
        assertEquals(1450L, thread.state.value.messages.last().id); assertTrue(thread.state.value.latestWindow)
    }

    @Test fun disjointRetainedWindowStaysFixedEvenWhenEveryOldRowHasDisappeared() = runTest(dispatcher) {
        open(); thread.viewport(DirectAnchor(18, 9), emptySet(), null, false)
        api.rows = (800L..1450L).map { row(it) }; thread.invalidate(); runCurrent()
        assertTrue(thread.state.value.messages.isEmpty()); assertFalse(thread.state.value.latestWindow)
        assertEquals(18L, thread.state.value.fixedUpper); assertTrue(thread.state.value.newerAvailable)
        thread.invalidate(); runCurrent(); assertTrue(thread.state.value.messages.isEmpty())
        assertEquals(18L, thread.state.value.fixedUpper)
        thread.latest(); runCurrent(); assertEquals(1450L, thread.state.value.messages.last().id)
        assertNull(thread.state.value.fixedUpper)
    }

    @Test fun newOwnMessageFromAnotherDeviceOffersJumpWithoutForcingAnAwayViewport() = runTest(dispatcher) {
        open(); thread.viewport(DirectAnchor(18, 9), emptySet(), null, false)
        val scroll = thread.state.value.scrollRequest
        api.rows += row(19, outgoing = true); thread.invalidate(); runCurrent()
        assertTrue(thread.state.value.newerAvailable); assertEquals(scroll, thread.state.value.scrollRequest)
        assertTrue(thread.attention.value[8]?.ids.isNullOrEmpty()) // Own arrival is not an incoming unread count.
        thread.invalidate(); runCurrent(); assertTrue(thread.state.value.newerAvailable)
        thread.viewport(DirectAnchor(19, 0), emptySet(), 19, true); runCurrent()
        assertFalse(thread.state.value.newerAvailable); assertEquals(0, api.sends)
    }

    /** #447: entry, Refresh and Latest are fresh; events, a foreground return and the reloads after a send, read or block aren't. */
    @Test fun aThreadReadsAFreshPolicyOnlyAtEntryAndOnExplicitTaps() = runTest(dispatcher) {
        open(); assertEquals("Entry", listOf(true), api.fresh)
        thread.invalidate(); runCurrent(); assertEquals("An event or hint", false, api.fresh.last())
        thread.background(); thread.foreground(); runCurrent(); assertEquals("A foreground return (ON_START owns it)", false, api.fresh.last())
        thread.refresh(); runCurrent(); assertEquals("Refresh", true, api.fresh.last())
        thread.latest(); runCurrent(); assertEquals("Latest", true, api.fresh.last())
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent(); assertEquals(1, api.reads)
        assertEquals("After a confirmed whole-peer read", false, api.fresh.last())
        thread.updateDraft("Fixture"); thread.send(); runCurrent(); assertEquals(1, api.sends)
        assertEquals("After a confirmed send", false, api.fresh.last())
        thread.setBlocked(true); runCurrent(); assertEquals(1, api.blocks)
        assertEquals("After a confirmed block", false, api.fresh.last())
    }
    /** #447 (TL): entry is decided at open(); a loaded thread whose rows all vanish is no new entry. */
    @Test fun aLoadedThreadWhoseRowsAllVanishIsNoNewEntry() = runTest(dispatcher) {
        open(); api.rows = emptyList()
        thread.invalidate(); runCurrent()
        assertTrue(thread.state.value.messages.isEmpty()); assertTrue(thread.state.value.loaded)
        api.rows = listOf(row(19)); thread.invalidate(); runCurrent()
        assertEquals(listOf(true, false, false), api.fresh)
        thread.open(9); runCurrent()
        assertEquals("Another peer is an entry", true, api.fresh.last())
    }
    @Test fun retryReadIsAnExplicitTapAndReadsAFreshPolicy() = runTest(dispatcher) {
        open(); api.readFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent(); assertTrue(thread.state.value.uncertainRead)
        api.readFailure = null; val before = api.fresh.size
        thread.retryRead(); runCurrent()
        assertEquals(true, api.fresh.drop(before).first())
    }
    /** #447: the inbox's entry and Refresh are fresh; events and a foreground return of a loaded inbox aren't. */
    @Test fun theInboxReadsAFreshPolicyOnlyAtEntryAndOnRefresh() = runTest(dispatcher) {
        inbox.foreground(); runCurrent(); assertEquals("Entry", listOf(true), api.inboxFresh)
        inbox.invalidate(); runCurrent(); assertEquals("An event", false, api.inboxFresh.last())
        inbox.refresh(); runCurrent(); assertEquals("Refresh", true, api.inboxFresh.last())
        inbox.background(); inbox.foreground(); runCurrent(); assertEquals("A foreground return", false, api.inboxFresh.last())
        assertEquals(4, api.inboxFresh.size)
    }

    /** #449: the app's own refusal while the session is busy, as SessionRepository.openAccess raises it. */
    private fun refuseBusy(): Nothing {
        api.session.value = api.session.value.copy(busy = true)
        throw io.github.thiesi.chitchat.core.session.busyRefusal() // #442: openAccess's busy refusal
    }
    private fun endBusy(refreshRequired: Boolean = false) {
        api.session.value = api.session.value.copy(busy = false, refreshRequired = refreshRequired)
    }
    private fun refuseOnceWhenNotFresh(fresh: Boolean) { if (!fresh) { api.onContext = null; api.onInbox = null; refuseBusy() } }

    /** #449: a thread's background sync refused because the session is busy shows nothing and runs once after the update. */
    @Test fun aThreadSyncRefusedWhileTheSessionIsBusyWaitsSilentlyAndRunsOnce() = runTest(dispatcher) {
        open(); api.onContext = ::refuseOnceWhenNotFresh
        thread.invalidate(); runCurrent()
        assertEquals(listOf(true, false), api.fresh)
        assertFalse("No false stale line", thread.state.value.stale); assertNull(thread.state.value.error)
        endBusy(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("Exactly one re-run", listOf(true, false, false), api.fresh)
        assertFalse(thread.state.value.stale); assertNull(thread.state.value.error)
    }

    /** #449, TL condition 1: busy ends in a state equal to the start before the collector runs; the wait still re-runs once. */
    @Test fun aThreadBusySpellTheCollectorNeverSeesStillRunsTheSyncOnce() = runTest(dispatcher) {
        open(); val start = api.session.value
        api.onContext = { fresh -> if (!fresh) { api.onContext = null; launch { api.session.value = start }; refuseBusy() } }
        thread.invalidate(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals(start, api.session.value)
        assertEquals("Exactly one re-run", listOf(true, false, false), api.fresh)
        assertFalse(thread.state.value.stale); assertNull(thread.state.value.error)
    }

    /** #449 (PL): the marker hides only the busy refusal; a genuine failure of the re-run shows stale and the error. */
    @Test fun aThreadReRunThatGenuinelyFailsAfterABusyRefusalShowsStaleAndTheError() = runTest(dispatcher) {
        open(); api.onContext = ::refuseOnceWhenNotFresh
        thread.invalidate(); runCurrent(); assertNull(thread.state.value.error)
        api.historyFailure = ApiFailure(FailureKind.NETWORK)
        endBusy(); runCurrent()
        assertEquals(listOf(true, false, false), api.fresh)
        assertTrue(thread.state.value.stale); assertEquals(FailureKind.NETWORK, thread.state.value.error?.kind)
    }

    @Test fun aThreadBusyRefusalWhoseUpdateEndsFlaggedRunsNothing() = runTest(dispatcher) {
        open(); api.onContext = ::refuseOnceWhenNotFresh
        thread.invalidate(); runCurrent()
        endBusy(refreshRequired = true); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf(true, false), api.fresh); assertNull(thread.state.value.error)
    }

    /** #449 guard: a refusal without the marker (a flag, an ended session) still shows stale and the error. */
    @Test fun aThreadRefusalWithoutTheBusyMarkerStillShowsStaleAndTheError() = runTest(dispatcher) {
        open(); api.onContext = { fresh -> if (!fresh) { api.onContext = null; throw ApiFailure(FailureKind.EXPIRED) } }
        thread.invalidate(); runCurrent()
        assertTrue(thread.state.value.stale); assertEquals(FailureKind.EXPIRED, thread.state.value.error?.kind)
    }

    /** #449, TL condition 2: Refresh is explicit; its busy refusal shows as before and queues nothing. */
    @Test fun threadRefreshRefusedWhileTheSessionIsBusyStillShowsTheError() = runTest(dispatcher) {
        open(); api.onContext = { api.onContext = null; refuseBusy() }
        thread.refresh(); runCurrent()
        assertEquals(true, thread.state.value.error?.sessionBusy)
        endBusy(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("No re-queue for an explicit read", listOf(true, true), api.fresh)
    }

    /** #449 (TL and PL): a DM send off the latest window whose latest reload is refused as busy jumps once after it. */
    @Test fun aDirectSendOffLatestWhoseReloadIsRefusedAsBusyJumpsToLatestOnceAfterTheUpdate() = runTest(dispatcher) {
        open(); assertTrue(thread.adoptTarget(target())); assertFalse(thread.state.value.latestWindow)
        val stale = thread.state.value.stale; val reads = api.fresh.size
        api.onContext = ::refuseOnceWhenNotFresh
        thread.updateDraft("Private fixture send"); thread.send(); runCurrent()
        assertEquals(1, api.sends); assertEquals("", thread.state.value.draft); assertFalse(thread.state.value.uncertainSend)
        assertNull(thread.state.value.error); assertEquals(stale, thread.state.value.stale)
        assertEquals("The refused reload", listOf(false), api.fresh.drop(reads))
        assertFalse(thread.state.value.messages.any { it.id == 99L })
        endBusy(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("Exactly one latest reload", listOf(false, false), api.fresh.drop(reads))
        assertTrue(thread.state.value.latestWindow); assertNull(thread.state.value.fixedUpper)
        assertTrue("The sent message is in the window", thread.state.value.messages.any { it.id == 99L })
        assertNull(thread.state.value.error); assertEquals("Nothing resent", 1, api.sends)
    }

    /** #449: the inbox's background sync waits silently too and runs once; a genuine re-run failure shows (PL). */
    @Test fun anInboxSyncRefusedWhileBusyWaitsSilentlyRunsOnceAndAGenuineReRunFailureShows() = runTest(dispatcher) {
        inbox.foreground(); runCurrent(); assertEquals(listOf(true), api.inboxFresh)
        val stale = inbox.state.value.stale
        api.onInbox = ::refuseOnceWhenNotFresh
        inbox.invalidate(); runCurrent()
        assertEquals(stale, inbox.state.value.stale); assertNull(inbox.state.value.error)
        api.inboxFailure = ApiFailure(FailureKind.NETWORK)
        endBusy(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("Exactly one re-run", listOf(true, false, false), api.inboxFresh)
        assertTrue(inbox.state.value.stale); assertEquals(FailureKind.NETWORK, inbox.state.value.error?.kind)
    }

    /** #449, TL condition 1, inbox: no distinct emission for the collector; the wait still re-runs once. */
    @Test fun anInboxBusySpellTheCollectorNeverSeesStillRunsTheSyncOnce() = runTest(dispatcher) {
        inbox.foreground(); runCurrent(); val start = api.session.value
        api.onInbox = { fresh -> if (!fresh) { api.onInbox = null; launch { api.session.value = start }; refuseBusy() } }
        inbox.invalidate(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("Exactly one re-run", listOf(true, false, false), api.inboxFresh); assertNull(inbox.state.value.error)
    }

    /** #449, TL condition 2: the inbox's Refresh is explicit; its busy refusal shows as before. */
    @Test fun inboxRefreshRefusedWhileTheSessionIsBusyStillShowsTheError() = runTest(dispatcher) {
        inbox.foreground(); runCurrent()
        api.onInbox = { api.onInbox = null; refuseBusy() }
        inbox.refresh(); runCurrent()
        assertEquals(true, inbox.state.value.error?.sessionBusy)
        endBusy(); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertEquals("No re-queue for an explicit read", listOf(true, true), api.inboxFresh)
    }

    @Test fun readFailureDoesNotHotRetryAndExplicitRetryReconcilesBeforeAnotherPost() = runTest(dispatcher) {
        open(); api.readFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.viewport(DirectAnchor(18, 0), setOf(18), 18, true); runCurrent()
        assertEquals(1, api.reads); assertTrue(thread.state.value.uncertainRead)
        thread.invalidate(); runCurrent(); assertEquals(1, api.reads); assertNotNull(thread.state.value.readError)
        api.readFailure = null; thread.retryRead(); runCurrent(); assertEquals(2, api.reads)
        assertNull(thread.state.value.readError); assertFalse(thread.state.value.uncertainRead)
    }

    @Test fun uncertainBlockDisablesSendingUntilFreshStatusButDoesNotReplayBlocking() = runTest(dispatcher) {
        open(); api.blockFailure = ApiFailure(FailureKind.TIMEOUT)
        thread.setBlocked(true); runCurrent(); assertTrue(thread.state.value.uncertainBlock); assertFalse(thread.canSend())
        thread.invalidate(); runCurrent()
        assertFalse(thread.state.value.uncertainBlock); assertEquals(1, api.blocks)
        assertFalse(thread.state.value.context!!.relationship.blockedByMe)
    }

    @Test fun draftsAreBoundedWithoutEvictionAndUserCanExplicitlyFreeASlot() = runTest(dispatcher) {
        thread.foreground()
        for (peer in 8L..107L) { thread.open(peer); runCurrent(); thread.updateDraft("Draft $peer") }
        assertEquals(100, thread.drafts.value.size)
        thread.open(108); runCurrent(); thread.updateDraft("New fixture")
        assertTrue(thread.state.value.draftLimit); assertEquals("", thread.state.value.draft)
        assertEquals("Draft 8", thread.drafts.value[8]?.body)
        thread.discardSavedDraft(thread.drafts.value.getValue(8)) { true }; thread.updateDraft("New fixture")
        assertEquals(100, thread.drafts.value.size); assertEquals("New fixture", thread.drafts.value[108]?.body)
    }

    @Test fun replyOnlyDraftsFollowTheirOwnPeersAndExplicitDiscard() = runTest(dispatcher) {
        api.rows = listOf(row(18), row(28, peer = 9)); open()
        assertTrue(thread.replyTo(api.session.value, 8, thread.state.value.messages.first()))
        val first = thread.state.value.composerReply!!
        thread.open(9); runCurrent(); assertTrue(thread.replyTo(api.session.value, 9, thread.state.value.messages.first()))
        val second = thread.state.value.composerReply!!
        thread.open(8); runCurrent(); assertSame(first, thread.state.value.composerReply)
        assertEquals("", thread.drafts.value.getValue(8).body)
        thread.open(9); runCurrent(); assertSame(second, thread.state.value.composerReply)
        thread.discardSavedDraft(thread.drafts.value.getValue(9)) { true }; assertNull(thread.state.value.composerReply)
        assertSame(first, thread.drafts.value.getValue(8).composerReply); assertEquals(0, api.sends)
    }
    @Test fun oldReplyCancelAndReplacedRowsCannotChangeTheSuccessor() = runTest(dispatcher) {
        open(); val owner = api.session.value; val originalRow = thread.state.value.messages.first()
        assertTrue(thread.replyTo(owner, 8, originalRow)); val original = thread.state.value.composerReply!!
        assertTrue(thread.replyTo(owner, 8, originalRow)); val successor = thread.state.value.composerReply!!
        thread.cancelReply(owner, 8, original); assertSame(successor, thread.state.value.composerReply)
        api.rows = listOf(row(18)); thread.refresh(); runCurrent(); assertFalse(thread.replyTo(owner, 8, originalRow))
        thread.updateDraft("Keep authored text"); thread.cancelReply(owner, 8, successor)
        assertNull(thread.state.value.composerReply); assertEquals("Keep authored text", thread.state.value.draft)
    }
    @Test fun pendingDirectSendFreezesItsReplyAndSuccessClearsBothDraftParts() = runTest(dispatcher) {
        api.rows = listOf(row(18), row(19)); open(); val owner = api.session.value
        assertTrue(thread.replyTo(owner, 8, thread.state.value.messages.first()))
        val original = thread.state.value.composerReply!!; thread.updateDraft("Answer")
        api.gate = CompletableDeferred(); api.gated = "send"; thread.send(); runCurrent()
        assertEquals(18L, api.sentReply); assertTrue(thread.state.value.sending)
        assertFalse(thread.replyTo(owner, 8, thread.state.value.messages.last()))
        thread.cancelReply(owner, 8, original); assertSame(original, thread.state.value.composerReply)
        api.gate!!.complete(Unit); runCurrent()
        assertNull(thread.state.value.composerReply); assertEquals("", thread.state.value.draft)
        assertFalse(8L in thread.drafts.value); assertEquals(1, api.sends)
    }
    @Test fun unknownDirectReplySurvivesPeerSwitchAndCancelKeepsTheUnknownGuard() = runTest(dispatcher) {
        api.rows = listOf(row(18), row(28, peer = 9)); open(); val owner = api.session.value
        assertTrue(thread.replyTo(owner, 8, thread.state.value.messages.first()))
        val original = thread.state.value.composerReply!!; thread.updateDraft("Answer")
        api.sendFailure = ApiFailure(FailureKind.TIMEOUT); thread.send(); runCurrent()
        thread.open(9); runCurrent(); thread.open(8); runCurrent()
        assertSame(original, thread.state.value.composerReply); assertTrue(thread.state.value.uncertainSend)
        thread.cancelReply(owner, 8, original)
        assertNull(thread.state.value.composerReply); assertTrue(thread.state.value.uncertainSend)
        assertFalse(thread.canSend()); assertEquals("Answer", thread.state.value.draft); assertEquals(1, api.sends)
    }
    @Test fun onlyReplyMemosUseTheSameBoundedDraftCapacityWithoutEviction() = runTest(dispatcher) {
        api.rows = (8L..108L).map { row(it * 10, peer = it) }; thread.foreground()
        for (peer in 8L..107L) { thread.open(peer); runCurrent()
            assertTrue(thread.replyTo(api.session.value, peer, thread.state.value.messages.first())) }
        assertEquals(100, thread.drafts.value.size)
        thread.open(108); runCurrent()
        assertFalse(thread.canReplyTo(api.session.value, 108, thread.state.value.messages.first()))
        assertFalse(thread.replyTo(api.session.value, 108, thread.state.value.messages.first()))
        assertEquals(100, thread.drafts.value.size)
        assertNotNull(thread.drafts.value[8]?.composerReply); thread.discardSavedDraft(thread.drafts.value.getValue(8)) { true }
        assertTrue(thread.replyTo(api.session.value, 108, thread.state.value.messages.first()))
        assertEquals(100, thread.drafts.value.size)
    }
    @Test fun ownerReplacementPurgesReplyMemosAndRejectsTheOldRow() = runTest(dispatcher) {
        open(); val owner = api.session.value; val row = thread.state.value.messages.first()
        assertTrue(thread.replyTo(owner, 8, row))
        api.session.value = owner.copy(generation = owner.generation + 1); runCurrent()
        assertNull(thread.state.value.composerReply); assertTrue(thread.drafts.value.isEmpty())
        assertFalse(thread.replyTo(owner, 8, row)); assertEquals(0, api.sends)
    }
    @Test fun blockingDisablesReplyButDoesNotInventAHistoryOrCopyRestriction() = runTest(dispatcher) {
        open(); val owner = api.session.value; val originalRow = thread.state.value.messages.first()
        assertTrue(thread.replyTo(owner, 8, originalRow)); val selected = thread.state.value.composerReply!!
        thread.setBlocked(true); runCurrent()
        assertTrue(thread.canUseMessage(owner, 8, thread.state.value.messages.first()))
        assertFalse(thread.canReplyTo(owner, 8, thread.state.value.messages.first()))
        assertSame(selected, thread.state.value.composerReply)
        thread.cancelReply(owner, 8, selected); assertNull(thread.state.value.composerReply)
        assertFalse(thread.canSend())
    }
    /** #438: the same for 403 username_change_required; the screen words it from the code. */
    @Test fun aDirectSendRefusedForTheUsernameKeepsTheDraftAndIsNotUnknown() = runTest(dispatcher) {
        open(); thread.updateDraft("Unsent fixture")
        api.sendFailure = ApiFailure(FailureKind.HTTP, 403, "username_change_required"); thread.send(); runCurrent()
        assertFalse(thread.state.value.uncertainSend); assertEquals("Unsent fixture", thread.state.value.draft)
        assertEquals("username_change_required", thread.state.value.error?.code)
        assertNotNull("Reading continues", thread.state.value.context); assertEquals(1, api.sends)
    }
    /** O3b3b: 403 rules_acceptance_required is definite. The draft stays, nothing is unknown, reading continues, no resend. */
    @Test fun aRulesRefusedDirectSendKeepsTheDraftIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); thread.updateDraft("Unsent fixture")
        api.sendFailure = ApiFailure(FailureKind.HTTP, 403, "rules_acceptance_required"); thread.send(); runCurrent()
        assertFalse("Definite, never unknown", thread.state.value.uncertainSend)
        assertEquals("The draft stays", "Unsent fixture", thread.state.value.draft)
        assertNotNull("Reading continues", thread.state.value.context)
        api.sendFailure = null; api.session.value = api.session.value.copy(rules = io.github.thiesi.chitchat.core.policies.RulesStatus(4, null, false)); runCurrent()
        assertEquals("Nothing resends after I agree", 1, api.sends)
    }

    /** #439 (TL): the server's CSRF refusal is checked before any work: history stays current, Send works after Refresh session. */
    @Test fun issue439ACsrfRefusedDirectSendLeavesHistoryCurrentAndSendsAfterRefreshSession() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture"); val ready = api.session.value
        api.sendFailure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed"); thread.send(); runCurrent()
        assertEquals("csrf_failed", thread.state.value.error?.code)
        assertFalse(thread.state.value.stale); assertFalse(thread.state.value.uncertainSend)
        assertEquals("Fixture", thread.state.value.draft)
        api.sendFailure = null; api.session.value = ready.copy(refreshRequired = true); runCurrent()
        api.session.value = ready; runCurrent()
        assertTrue("Send is offered again", thread.canSend())
        thread.send(); runCurrent()
        assertEquals(2, api.sends); assertEquals("", thread.state.value.draft)
    }

    /**
     * #428: a DM send the server confirmed while another call flagged the session is adopted by the DM actor (its fence
     * is identity-only): the draft clears and no uncertainSend.
     */
    @Test fun issue428ADirectSendConfirmedIntoAFlaggedSessionIsAdoptedNotLeftAsADraft() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture"); val ready = api.session.value
        api.onSent = { api.session.value = ready.copy(refreshRequired = true) }
        thread.send(); runCurrent()
        assertEquals(1, api.sends)
        assertEquals("The confirmed send clears its draft", "", thread.state.value.draft)
        assertFalse("Delivered, never uncertain", thread.state.value.uncertainSend)
        assertTrue("The flag stays set", api.session.value.refreshRequired)
        assertFalse("Nothing more until Refresh session", thread.canSend())
    }

    /**
     * #428 (TL): a DM send whose session was flagged between the readiness check and the request is refused by the app
     * before anything goes out: no uncertainSend, not stale, the draft kept, never resent.
     */
    @Test fun issue428ALocallyRefusedDirectSendKeepsTheDraftAndNothingIsUnknown() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture")
        api.sendFailure = ApiFailure(FailureKind.HTTP, code = io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED); thread.send(); runCurrent()
        assertEquals(io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED, thread.state.value.error?.code)
        assertNull("A local refusal, never a server status", thread.state.value.error?.status)
        assertFalse("Definite, never unknown", thread.state.value.uncertainSend)
        assertFalse("Not stale", thread.state.value.stale)
        assertEquals("The draft stays", "Fixture", thread.state.value.draft)
        runCurrent(); assertEquals("Never resent", 1, api.sends)
    }

    /** #442: the not-ready refusal is the same definite local refusal for a DM send and a block. */
    @Test fun issue442ANotReadyDirectSendKeepsTheDraftAndNothingIsUnknown() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture")
        api.sendFailure = io.github.thiesi.chitchat.core.session.busyRefusal(); thread.send(); runCurrent()
        assertEquals(io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY, thread.state.value.error?.code)
        assertFalse("Definite, never unknown", thread.state.value.uncertainSend)
        assertFalse("Not stale", thread.state.value.stale)
        assertEquals("The draft stays", "Fixture", thread.state.value.draft)
        runCurrent(); assertEquals("Never resent", 1, api.sends)
    }

    @Test fun issue442ANotReadyBlockIsDefinite() = runTest(dispatcher) {
        open(); api.blockFailure = io.github.thiesi.chitchat.core.session.busyRefusal()
        thread.setBlocked(true); runCurrent()
        assertFalse("Definite, never unknown", thread.state.value.uncertainBlock)
        assertEquals(io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY, thread.state.value.error?.code)
        assertFalse("Not stale", thread.state.value.stale)
        runCurrent(); assertEquals("Never resent", 1, api.blocks)
    }

    /** Guard (#442): a dropped connection on a DM send stays possibly delivered. */
    @Test fun issue442ANetworkFailureOnADirectSendStaysUncertain() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture")
        api.sendFailure = ApiFailure(FailureKind.NETWORK); thread.send(); runCurrent()
        assertTrue("May have been delivered", thread.state.value.uncertainSend)
        assertEquals(1, api.sends)
    }

    /** Guard (#428): a cancelled caller job stays a cancellation: the DM actor's unknown delivery, no refusal line. */
    @Test fun issue428ACancelledDirectSendJobStaysACancellation() = runTest(dispatcher) {
        open(); thread.updateDraft("Fixture"); api.cancelSend = true; thread.send(); runCurrent()
        assertTrue("May have been delivered", thread.state.value.uncertainSend)
        assertNull("No refusal line", thread.state.value.error)
        assertEquals(1, api.sends)
    }

    /** #323b1: direct_message_send's own 429 (server or local gate) is definite: its line, the draft kept, no resend. */
    @Test fun aRateLimitedDirectSendShowsItsLineKeepsTheDraftAndNeverResends() = runTest(dispatcher) {
        open(); thread.updateDraft("Unsent fixture")
        api.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120); thread.send(); runCurrent()
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_SEND, true),
            thread.state.value.sendLimit)
        assertNull("The line, not the error", thread.state.value.error)
        assertFalse("Definite, never unknown", thread.state.value.uncertainSend)
        assertEquals("The draft stays", "Unsent fixture", thread.state.value.draft)
        assertNotNull("Reading continues", thread.state.value.context)
        // Nothing changed on the server: history isn't stale and Send stays enabled (PL, TL).
        assertFalse("Not stale", thread.state.value.stale)
        assertTrue("Send stays enabled", thread.canSend())
        assertEquals("The first refusal is the notice's appearance, not a repeat", 0, thread.state.value.sendLimitRepeats)
        api.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 119, localGate = true); thread.send(); runCurrent()
        assertNotNull("A tap during the wait keeps the line", thread.state.value.sendLimit)
        assertEquals("Each refused tap flips Send's spoken parity once", 1, thread.state.value.sendLimitRepeats)
        assertEquals("Every refusal is one keyboard-hide check, the first included", 2, thread.state.value.sendLimitRefusals)
        thread.updateDraft("Edited fixture"); advanceTimeBy(1_000_000); runCurrent()
        assertNotNull(thread.state.value.sendLimit); assertEquals("Edited fixture", thread.state.value.draft)
        assertEquals("Each send was one explicit press", 2, api.sends)
    }

    @Test fun anUnknownDirectWaitEndsAtTheNextEditAndAProxy429KeepsTodaysHandling() = runTest(dispatcher) {
        open(); thread.updateDraft("Unsent fixture")
        api.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited"); thread.send(); runCurrent()
        assertEquals(false, thread.state.value.sendLimit?.knownWait)
        thread.updateDraft("Unsent fixture!"); assertNull(thread.state.value.sendLimit)
        api.sendFailure = ApiFailure(FailureKind.HTTP, 429, null, 40); thread.send(); runCurrent()
        assertNull(thread.state.value.sendLimit); assertEquals(429, thread.state.value.error?.status)
        assertFalse(thread.state.value.uncertainSend); assertEquals("Unsent fixture!", thread.state.value.draft)
    }

    @Test fun removingARejectedReplyKeepsItsTextButDoesNotResetStalenessOrSend() = runTest(dispatcher) {
        open(); val owner = api.session.value
        assertTrue(thread.replyTo(owner, 8, thread.state.value.messages.first()))
        val original = thread.state.value.composerReply!!; thread.updateDraft("Keep answer")
        api.sendFailure = ApiFailure(FailureKind.HTTP, 400, "invalid_reply_target"); thread.send(); runCurrent()
        assertEquals("invalid_reply_target", thread.state.value.error?.code); assertFalse(thread.state.value.uncertainSend)
        thread.cancelReply(owner, 8, original)
        assertNull(thread.state.value.error); assertTrue(thread.state.value.stale)
        assertEquals("Keep answer", thread.state.value.draft); thread.send(); runCurrent(); assertEquals(1, api.sends)
        thread.refresh(); runCurrent(); assertTrue(thread.canSend()); assertNull(thread.state.value.composerReply)
    }
    // Send when back online (S4b) -----------------------------------------------------------------

    private val connection = Connection()
    private var revalidations = 0
    /** Null succeeds and moves the bootstrap sequence, as SessionRepository does; otherwise this failure stays. */
    private var revalidationError: (() -> ApiFailure?)? = null
    private var revalidationGate: CompletableDeferred<Unit>? = null
    private fun waitingThread() {
        thread.background()
        thread = DirectThreadViewModel(api, connection, revalidate = {
            revalidations++
            revalidationGate?.await()
            val error = revalidationError?.invoke()
            api.session.value = if (error == null) api.session.value.copy(error = null, retryAtMillis = 0,
                bootstrapSequence = api.session.value.bootstrapSequence + 1)
            else api.session.value.copy(error = error, retryAtMillis =
                if (error.status == 429 && (error.retryAfterSeconds ?: 0) > 0) System.currentTimeMillis() + error.retryAfterSeconds!! * 1000 else 0)
        })
    }
    private fun TestScope.offline() {
        connection.state.value = connection.state.value.copy(phase = RealtimePhase.OFFLINE); thread.connectionLost(); runCurrent()
    }
    private fun TestScope.backOnline() {
        connection.state.value = connection.state.value.copy(phase = RealtimePhase.LIVE, reconcileVersion = connection.state.value.reconcileVersion + 1)
        thread.invalidate(); advanceUntilIdle()
    }
    private fun TestScope.waitWith(text: String) {
        waitingThread(); open(); advanceUntilIdle()
        thread.updateDraft(text); offline()
        assertFalse("Offline, an ordinary send isn't possible", thread.canSend())
        assertTrue(thread.canWaitToSend())
        thread.send(); runCurrent()
        assertTrue(thread.state.value.waitingToSend)
    }

    @Test fun anOfflineDirectDraftWaitsThenSendsExactlyTheFrozenTextOnce() = runTest(dispatcher) {
        waitWith("Frozen direct fixture")
        assertEquals("Waiting is not an attempt", 0, api.sends)
        assertFalse("The waiting text is read-only", thread.updateDraft(api.session.value, 8, "Changed"))
        backOnline()
        assertEquals(1, revalidations)
        assertEquals(listOf("Frozen direct fixture"), api.sentBodies)
        assertFalse(thread.state.value.waitingToSend)
        assertEquals("", thread.state.value.draft)
    }

    @Test fun aDirectWaitNeverSendsOnBareLiveAndWaitsForTheNextReconnect() = runTest(dispatcher) {
        revalidationError = { ApiFailure(FailureKind.HTTP, 503, "unavailable") }
        waitWith("Patient direct fixture")
        backOnline()
        assertEquals("No re-request on its own", 1, revalidations)
        assertEquals("No send on bare LIVE", 0, api.sends)
        assertTrue(thread.state.value.waitingToSend)
        revalidationError = null
        offline(); backOnline()
        assertEquals(2, revalidations)
        assertEquals(listOf("Patient direct fixture"), api.sentBodies)
    }

    @Test fun aKnown429OnDirectRevalidationIsWaitedOutThenRevalidatedOnce() = runTest(dispatcher) {
        var failures = 1
        revalidationError = { if (failures-- > 0) ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 5) else null }
        waitWith("Later direct fixture")
        backOnline()
        assertEquals(2, revalidations)
        assertEquals(listOf("Later direct fixture"), api.sentBodies)
    }

    @Test fun cancelLeavingAndAnotherConversationAreNeutral() = runTest(dispatcher) {
        waitWith("Kept direct fixture")
        thread.cancelWaiting()
        assertFalse(thread.state.value.waitingToSend)
        assertEquals("Kept direct fixture", thread.state.value.draft)
        assertFalse(thread.state.value.uncertainSend)
        thread.send(); runCurrent(); assertTrue(thread.state.value.waitingToSend)
        thread.leavePane(); runCurrent()
        assertFalse("Leaving the conversation drops the flag", thread.state.value.waitingToSend)
        thread.open(8); thread.foreground(); runCurrent()
        thread.send(); runCurrent(); assertTrue(thread.state.value.waitingToSend)
        thread.open(9); runCurrent()
        assertFalse("Another conversation drops it too", thread.state.value.waitingToSend)
        backOnline()
        assertEquals("Nothing sends without a new Send press", 0, api.sends)
        thread.open(8); runCurrent()
        assertEquals("The text stays an ordinary draft", "Kept direct fixture", thread.state.value.draft)
    }

    @Test fun anAmbiguousDirectResultIsUncertainWithNoSecondAttempt() = runTest(dispatcher) {
        waitWith("Once direct fixture")
        api.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        backOnline()
        assertEquals(1, api.sends)
        assertTrue(thread.state.value.uncertainSend)
        assertFalse(thread.state.value.waitingToSend)
        offline(); assertFalse("An uncertain draft can't wait", thread.canWaitToSend())
        backOnline()
        assertEquals("Never a second automatic attempt", 1, api.sends)
    }

    @Test fun theDirectReplyTargetIsFrozen() = runTest(dispatcher) {
        waitingThread(); open(); advanceUntilIdle()
        val original = thread.state.value.messages.first()
        assertTrue(thread.replyTo(api.session.value, 8, original))
        thread.updateDraft("Reply direct fixture"); offline(); thread.send(); runCurrent()
        val reply = checkNotNull(thread.state.value.composerReply)
        thread.cancelReply(api.session.value, 8, reply)
        assertSame(reply, thread.state.value.composerReply)
        backOnline()
        assertEquals(original.id, api.sentReply)
    }

    @Test fun messagingBecomingUnavailableWhileOfflineMeansNoSend() = runTest(dispatcher) {
        waitWith("Refused direct fixture")
        api.relationship = DirectRelationship(false, false)
        backOnline()
        assertEquals("The re-read relationship refuses: no send", 0, api.sends)
        assertFalse(thread.state.value.waitingToSend)
        assertEquals("Refused direct fixture", thread.state.value.draft)
        assertEquals(false, thread.state.value.context?.relationship?.messagingAvailable)
    }

    @Test fun aManualDirectSendWhileLiveButNotYetRevalidatedCannotPostASecondCopy() = runTest(dispatcher) {
        revalidationGate = CompletableDeferred()
        waitWith("Single direct fixture")
        connection.state.value = connection.state.value.copy(phase = RealtimePhase.LIVE, reconcileVersion = 1)
        thread.invalidate(); runCurrent()
        assertEquals(1, revalidations)
        assertFalse(thread.canSend())
        thread.send(); advanceUntilIdle()
        assertEquals(0, api.sends)
        revalidationGate?.complete(Unit); advanceUntilIdle()
        assertEquals(listOf("Single direct fixture"), api.sentBodies)
    }

    private class Connection : RealtimeController {
        override val state = MutableStateFlow(RealtimeState(phase = RealtimePhase.LIVE, generation = 1))
        override val events = MutableSharedFlow<RealtimeEvent>()
        override fun selectRoom(roomId: Long?, eligible: Boolean, interacted: Boolean) = Unit
        override fun activity(roomId: Long) = Unit
        override fun reenter(roomId: Long) = Unit
        override fun retry() = Unit
        override fun dismissBroadcast(id: Long) = Unit
    }

    private class Directs : DirectOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)))
        val privacy = MessagePrivacy(DirectPrivacy(false, false, "admin", "permanently", 0),
            RevisionPrivacy(false, "super_admin", true, true, false))
        var rows = listOf(row(18)); var relationship = DirectRelationship(false, true)
        var contexts = 0; var inboxes = 0; var sends = 0; var reads = 0; var blocks = 0; var sentReply: Long? = null
        val sentBodies = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null; var searchGate: CompletableDeferred<Unit>? = null
        /** #428: runs once the server confirmed the send, before the result comes back (another call flags the session). */
        var onSent: (() -> Unit)? = null
        var cancelSend = false
        var gated = ""; var ignoreCancellation = false; var sendFailure: ApiFailure? = null
        var failAfterSend = false; var historyFailure: ApiFailure? = null; var onRead: (() -> Unit)? = null
        var readFailure: ApiFailure? = null; var blockFailure: ApiFailure? = null
        private suspend fun await(kind: String) {
            if (gated == kind) if (ignoreCancellation) withContext(NonCancellable) { gate?.await() } else gate?.await()
        }
        override suspend fun context(peerId: Long): DirectContext {
            contexts++; await("context")
            return DirectContext(MessagePerson(peerId, "Peer $peerId"), relationship, privacy, DisplayPreferences(), null)
        }
        override suspend fun inbox(): DirectInbox {
            inboxes++; await("inbox"); return DirectInbox(emptyList(), privacy, DisplayPreferences())
        }
        /** #447: the models' context and inbox reads' freshness (true = a bootstrap), in order. */
        val fresh = mutableListOf<Boolean>(); val inboxFresh = mutableListOf<Boolean>()
        override suspend fun context(peerId: Long, fresh: Boolean): DirectContext {
            this.fresh += fresh; onContext?.invoke(fresh); return context(peerId)
        }
        override suspend fun inbox(fresh: Boolean): DirectInbox {
            inboxFresh += fresh; onInbox?.invoke(fresh); inboxFailure?.let { throw it }; return inbox()
        }
        /** #449: run inside the models' context and inbox reads (after recording them), e.g. to refuse as busy. */
        var onContext: ((Boolean) -> Unit)? = null; var onInbox: ((Boolean) -> Unit)? = null
        var inboxFailure: ApiFailure? = null
        var searchFailure: ApiFailure? = null
        override suspend fun search(prefix: String, limit: Int): List<MessagePerson> {
            if (ignoreCancellation) withContext(NonCancellable) { searchGate?.await() } else searchGate?.await()
            searchFailure?.let { throw it }
            return listOf(MessagePerson(8, "Peer"))
        }
        override suspend fun history(peerId: Long, beforeId: Long?, limit: Int): DirectPage {
            historyFailure?.let { throw it }
            val page = rows.filter { peerId in setOf(it.sender.id, it.recipient.id) && (beforeId == null || it.id < beforeId) }.takeLast(limit)
            return DirectPage(page, page.firstOrNull()?.id, page.size == limit)
        }
        override suspend fun send(peerId: Long, body: String, replyId: Long?): Long {
            sends++; sentBodies += body; sentReply = replyId; await("send")
            if (cancelSend) throw kotlinx.coroutines.CancellationException("Caller job cancelled") // #428 guard: what a cancelled caller job throws.
            sendFailure?.let { throw it }
            rows += row(99, peerId, outgoing = true)
            onSent?.invoke()
            if (failAfterSend) historyFailure = ApiFailure(FailureKind.HTTP, 500)
            return 99
        }
        override suspend fun read(peerId: Long): Int {
            reads++; await("read"); readFailure?.let { throw it }; onRead?.invoke()
            val count = rows.count { !it.outgoing && it.readAt == null }
            rows = rows.map { row(it.id, read = if (!it.outgoing) "2026-10-20T10:01:00Z" else it.readAt, outgoing = it.outgoing) }
            return count
        }
        override suspend fun setBlocked(peerId: Long, blocked: Boolean): DirectRelationship {
            blocks++; await("block"); blockFailure?.let { throw it }
            relationship = DirectRelationship(blocked, !blocked && relationship.messagingAvailable); return relationship
        }
    }
    companion object {
        private fun row(id: Long, peer: Long = 8, read: String? = null, outgoing: Boolean = false) = DirectMessage(id,
            MessagePerson(if (outgoing) 7 else peer, "Sender"), MessagePerson(if (outgoing) peer else 7, "Recipient"),
            "Fixture $id", read, "2026-10-20T10:00:00Z", outgoing, false, null, outgoing, outgoing, null, emptyList(), emptyList(), null)
    }
}
