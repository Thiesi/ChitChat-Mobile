package io.github.thiesi.chitchat.feature.direct

import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.mutations.*
import io.github.thiesi.chitchat.core.network.*
import io.github.thiesi.chitchat.core.session.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DirectAuthorChangeTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = Directs()
    private val changes = Changes(api)
    private lateinit var model: DirectThreadViewModel
    @Before fun setup() { Dispatchers.setMain(dispatcher); model = DirectThreadViewModel(api, mutations = changes) }
    @After fun teardown() { model.background(); changes.gate?.complete(Unit); Dispatchers.resetMain() }
    private fun TestScope.open(peer: Long = 8) {
        model.open(peer); model.foreground(); runCurrent(); assertTrue(model.state.value.loaded)
    }
    private fun choose(kind: AuthorChangeKind = AuthorChangeKind.EDIT): DirectAuthorRequest {
        val value = model.state.value
        assertTrue(model.beginAuthor(api.session.value, value.peerId, value.messages.first(), kind))
        return checkNotNull(model.state.value.authorDialog).request
    }

    @Test fun otherAuthorsUnknownPermissionsAndNonCanonicalInstancesCannotOpen() = runTest(dispatcher) {
        api.rows = listOf(row(10, outgoing = false, canEdit = true, canDelete = true)); open()
        val owner = api.session.value
        assertFalse(model.canBeginAuthor(owner, 8, model.state.value.messages.first(), AuthorChangeKind.DELETE))
        api.rows = listOf(row(10, canEdit = false, canDelete = false)); model.invalidate(); runCurrent()
        assertFalse(model.canBeginAuthor(owner, 8, model.state.value.messages.first(), AuthorChangeKind.EDIT))
        api.rows = listOf(row(10)); model.invalidate(); runCurrent()
        assertFalse(model.canBeginAuthor(owner, 8, row(10), AuthorChangeKind.EDIT))
        assertFalse(model.canBeginAuthor(owner, 9, model.state.value.messages.first(), AuthorChangeKind.EDIT))
    }
    @Test fun blockAndMuteDisableEditButNotPermittedAuthorDeletion() = runTest(dispatcher) {
        api.relationship = DirectRelationship(true, false)
        api.mute = RoomMute(1, "everywhere", null, null, "Fixture")
        api.session.value = api.session.value.copy(chatPolicy = ChatPolicy(emptySet(), api.mute, DisplayPreferences()))
        open(); val current = model.state.value.messages.first()
        assertFalse(model.canBeginAuthor(api.session.value, 8, current, AuthorChangeKind.EDIT))
        val request = choose(AuthorChangeKind.DELETE); model.submitAuthor(request); runCurrent()
        assertEquals(1, changes.deletes); assertTrue(model.state.value.messages.first().deleted)
        assertFalse(model.state.value.uncertainSend); assertNull(model.state.value.authorUnknown)
    }
    @Test fun newestConfirmedSessionMuteOverridesEarlierContext() = runTest(dispatcher) {
        open(); api.session.value = api.session.value.copy(chatPolicy = ChatPolicy(emptySet(),
            RoomMute(1, "everywhere", null, null, "Fixture"), DisplayPreferences()))
        assertFalse(model.canBeginAuthor(api.session.value, 8, model.state.value.messages.first(), AuthorChangeKind.EDIT))
        assertTrue(model.canBeginAuthor(api.session.value, 8, model.state.value.messages.first(), AuthorChangeKind.DELETE))
    }
    @Test fun modalPreservesOrdinaryDraftReplyAndSuppressesReadSendAndBlock() = runTest(dispatcher) {
        api.rows = listOf(row(10), row(11, outgoing = false, read = null))
        open(); val owner = api.session.value; val current = model.state.value.messages.first()
        assertTrue(model.replyTo(owner, 8, current)); val reply = model.state.value.composerReply
        model.updateDraft("Ordinary\ndraft"); val request = choose()
        model.updateAuthorBody(request, "Private proposal")
        assertFalse(model.updateDraft(owner, 8, "Stale composer callback"))
        model.cancelReply(owner, 8, checkNotNull(reply)); model.discardSavedDraft(model.drafts.value.getValue(8)) { true }
        model.send(); model.setBlocked(owner, 8, true)
        model.viewport(DirectAnchor(11, 0), setOf(11), 11, true); runCurrent()
        assertEquals("Ordinary\ndraft", model.state.value.draft); assertSame(reply, model.state.value.composerReply)
        assertEquals(0, api.sends); assertEquals(0, api.reads); assertEquals(0, api.blocks)
        assertFalse(model.state.value.atLatest)
    }
    @Test fun editIsLiteralAndPreservesNormalDraftAndSelectedReply() = runTest(dispatcher) {
        open(); model.updateDraft("Unsent answer")
        model.replyTo(api.session.value, 8, model.state.value.messages.first())
        val reply = model.state.value.composerReply; val request = choose()
        model.updateAuthorBody(request, "  /me literal\nsecond line  "); model.submitAuthor(request); runCurrent()
        assertEquals("/me literal\nsecond line", changes.body); assertEquals(1, changes.edits)
        assertEquals("/me literal\nsecond line", model.state.value.messages.first().body)
        assertEquals("Unsent answer", model.state.value.draft); assertSame(reply, model.state.value.composerReply)
        assertNull(model.state.value.authorDialog); assertNull(model.state.value.authorUnknown); assertEquals(0, api.sends)
    }
    @Test fun emptyOverlongAndUnchangedEditsNeverPost() = runTest(dispatcher) {
        open(); val request = choose()
        for ((body, error) in listOf(" \n\t\u0000" to "empty_message", "😀".repeat(4001) to "message_too_long",
            " Original " to "message_unchanged")) {
            model.updateAuthorBody(request, body); model.submitAuthor(request); runCurrent()
            assertEquals(error, model.state.value.authorDialog?.validation)
        }
        assertEquals(0, changes.edits)
    }
    @Test fun fourThousandUnicodeCodepointsAreAcceptedWithoutTruncation() = runTest(dispatcher) {
        open(); val request = choose(); val body = "😀".repeat(4000)
        model.updateAuthorBody(request, body); model.submitAuthor(request); runCurrent()
        assertEquals(body, changes.body); assertEquals(body, model.state.value.messages.first().body)
    }
    @Test fun changedCanonicalRevisionInvalidatesOldSaveAndOldDismissCannotCloseSuccessor() = runTest(dispatcher) {
        open(); val old = choose(); model.updateAuthorBody(old, "Old proposal")
        api.rows = listOf(row(10, body = "Remote edit", edited = "2026-10-20T10:01:00Z")); model.invalidate(); runCurrent()
        assertFalse(model.authorTargetCurrent(old)); model.submitAuthor(old); runCurrent(); assertEquals(0, changes.edits)
        model.dismissAuthor(old); val fresh = choose(); model.updateAuthorBody(old, "Stale callback"); model.dismissAuthor(old)
        assertSame(fresh, model.state.value.authorDialog?.request); assertEquals("Remote edit", model.state.value.authorDialog?.body)
    }
    @Test fun equivalentRefreshRebindsFreshPermissionsWithoutDroppingProposal() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Kept proposal")
        api.rows = listOf(row(10, read = "2026-10-20T10:01:00Z")); model.invalidate(); runCurrent()
        assertTrue(model.authorAvailable(request)); assertEquals("Kept proposal", model.state.value.authorDialog?.body)
        api.rows = listOf(row(10, canEdit = false)); model.invalidate(); runCurrent()
        assertTrue(model.authorTargetCurrent(request)); assertFalse(model.authorAvailable(request))
        model.submitAuthor(request); runCurrent(); assertEquals(0, changes.edits)
    }
    @Test fun acknowledgedDeletionRedactsVisibleQuotesBeforeFailedHistoryGet() = runTest(dispatcher) {
        api.rows = listOf(row(10), row(11, outgoing = false, reply = DirectReply("direct", 10, true,
            DirectReplyTarget(10, MessagePerson(7, "Member"), "Original", false))))
        open(); val request = choose(AuthorChangeKind.DELETE); changes.failGetAfterAck = true
        model.submitAuthor(request); runCurrent()
        assertTrue(model.state.value.messages.first().deleted); assertNull(model.state.value.messages.first().body)
        val quote = checkNotNull(model.state.value.messages.last().replyTo?.message)
        assertTrue(quote.deleted); assertEquals("", quote.body); assertTrue(model.state.value.stale)
        assertNull(model.state.value.authorUnknown); assertEquals("author_deleted", model.state.value.authorNotice)
        assertEquals(1, changes.deletes); assertFalse(model.state.value.uncertainSend)
    }
    /** Navigation keeps an authorized author edit in flight (DM navigation path fix); it confirms with no unknown state. */
    @Test fun navigationKeepsAnAuthorEditInFlight() = runTest(dispatcher) {
        open(); val edit = choose(); model.updateAuthorBody(edit, "Edited while leaving")
        changes.gate = CompletableDeferred(); model.submitAuthor(edit); runCurrent()
        model.leavePane(); runCurrent()
        assertNull("Not turned into an unknown edit", model.state.value.authorUnknown)
        changes.gate!!.complete(Unit); runCurrent()
        assertNull(model.state.value.authorUnknown); assertEquals(1, changes.edits)
    }

    /** #447: the reload after a confirmed edit reads no fresh policy (the ACK is in hand); Check history does. */
    @Test fun theReloadAfterAConfirmedEditIsNotFreshButCheckHistoryIs() = runTest(dispatcher) {
        open(); api.fresh.clear()
        val edit = choose(); model.updateAuthorBody(edit, "Edited fixture"); model.submitAuthor(edit); runCurrent()
        assertEquals(1, changes.edits); assertEquals("Edit", listOf(false), api.fresh)
        val old = choose(); model.updateAuthorBody(old, "Possibly committed")
        changes.failure = ApiFailure(FailureKind.HTTP, 500); changes.commitBeforeFailure = true
        model.submitAuthor(old); runCurrent(); val marker = checkNotNull(model.state.value.authorUnknown)
        changes.failure = null; api.fresh.clear()
        model.checkAuthorHistory(api.session.value, marker); runCurrent()
        assertEquals("Check history", listOf(true), api.fresh)
    }
    @Test fun theReloadAfterAConfirmedDeleteIsNotFresh() = runTest(dispatcher) {
        open(); api.fresh.clear()
        model.submitAuthor(choose(AuthorChangeKind.DELETE)); runCurrent()
        assertEquals(1, changes.deletes); assertEquals(listOf(false), api.fresh)
    }

    /** #70/#284 (PL ruling B): the dialog's recovery flag starts on entering unknown, survives Check, edits and Review. */
    @Test fun theRecoveryPathIsMarkedFromUnknownUntilTheDialogCloses() = runTest(dispatcher) {
        open(); val owner = api.session.value; val old = choose()
        assertFalse("A first edit isn't on the recovery path", checkNotNull(model.state.value.authorDialog).recovery)
        model.updateAuthorBody(old, "Committed proposal")
        assertFalse(checkNotNull(model.state.value.authorDialog).recovery)
        changes.failure = ApiFailure(FailureKind.HTTP, 500); changes.commitBeforeFailure = true
        model.submitAuthor(old); runCurrent(); val marker = checkNotNull(model.state.value.authorUnknown)
        assertTrue("Unknown starts it", checkNotNull(model.state.value.authorDialog).recovery)
        model.checkAuthorHistory(owner, marker); runCurrent()
        assertTrue("Check keeps it", checkNotNull(model.state.value.authorDialog).recovery)
        assertTrue(model.reviewAuthorProposal(old)); val fresh = checkNotNull(model.state.value.authorDialog).request
        assertTrue("Review carries it to the fresh dialog", checkNotNull(model.state.value.authorDialog).recovery)
        model.submitAuthor(fresh); runCurrent()
        assertTrue("The unchanged validation keeps it", checkNotNull(model.state.value.authorDialog).recovery)
        model.updateAuthorBody(fresh, "Another choice")
        assertTrue("An edit keeps it", checkNotNull(model.state.value.authorDialog).recovery)
        model.dismissAuthor(fresh)
        assertNull("It goes with the dialog", model.state.value.authorDialog)
        choose()
        assertFalse("A fresh first edit starts without it", checkNotNull(model.state.value.authorDialog).recovery)
    }

    @Test fun committedButUnconfirmedEditNeedsExplicitGetAndFreshChoiceNotReplay() = runTest(dispatcher) {
        open(); val owner = api.session.value; val old = choose(); model.updateAuthorBody(old, "Committed proposal")
        changes.failure = ApiFailure(FailureKind.HTTP, 500); changes.commitBeforeFailure = true
        model.submitAuthor(old); runCurrent(); val marker = checkNotNull(model.state.value.authorUnknown)
        assertFalse(model.authorAvailable(old)); assertEquals("Committed proposal", model.state.value.authorDialog?.body)
        model.invalidate(); runCurrent(); assertSame(marker, model.state.value.authorUnknown)
        model.checkAuthorHistory(owner, marker); runCurrent()
        assertNull(model.state.value.authorUnknown); assertTrue(checkNotNull(model.state.value.authorDialog).checked)
        model.submitAuthor(old); runCurrent(); assertEquals(1, changes.edits)
        assertTrue(model.reviewAuthorProposal(old)); val fresh = checkNotNull(model.state.value.authorDialog).request
        model.submitAuthor(fresh); runCurrent(); assertEquals("message_unchanged", model.state.value.authorDialog?.validation)
        assertEquals(1, changes.edits); changes.failure = null
        model.updateAuthorBody(fresh, "A different explicit choice"); model.submitAuthor(fresh); runCurrent()
        assertEquals(2, changes.edits); assertEquals("A different explicit choice", model.state.value.messages.first().body)
    }
    /** #438: 403 username_change_required is the same definite refusal, at the same server check. */
    @Test fun aDirectEditRefusedForTheUsernameKeepsItsTextAndIsNotUnknown() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Refused edit")
        changes.failure = ApiFailure(FailureKind.HTTP, 403, "username_change_required"); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertEquals(1, changes.edits)
        assertEquals("Refused edit", model.state.value.authorDialog?.body)
        assertEquals("username_change_required", model.state.value.error?.code)
    }
    /**
     * O3b3b: 403 rules_acceptance_required is the one definite author refusal. The dialog keeps its text, nothing is
     * unknown, and nothing resends. (The next test keeps a plain 403 uncertain, so the exception can't widen.)
     */
    @Test fun aRulesRefusedDirectEditKeepsItsTextIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Refused edit")
        changes.failure = ApiFailure(FailureKind.HTTP, 403, "rules_acceptance_required"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        changes.failure = null; api.session.value = api.session.value.copy(rules = io.github.thiesi.chitchat.core.policies.RulesStatus(4, null, false)); runCurrent()
        assertEquals("Nothing resends after I agree", 1, changes.edits)
    }

    /** #323b2: direct_message_mutation's own 429 is definite (direct-messages/edit.php consumes before any work). */
    /** Review of f6beb5b (TL): the first refused tap during a known wait shown at opening flips the parity. */
    @Test fun theFirstDirectRefusalDuringAKnownWaitFlipsTheParity() = runTest(dispatcher) {
        open()
        api.session.value = api.session.value.copy(rateWaits = mapOf(io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_MUTATION to
            io.github.thiesi.chitchat.core.session.RateWait(Long.MAX_VALUE / 2, 1, 7)))
        val request = choose(); model.updateAuthorBody(request, "Limited edit")
        assertNull("Opening sets no notice of its own", model.state.value.mutationLimit)
        assertEquals(0, model.state.value.mutationLimitRepeats)
        changes.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120); model.submitAuthor(request); runCurrent()
        assertNotNull(model.state.value.mutationLimit)
        assertEquals("The first refused tap flips the parity", 1, model.state.value.mutationLimitRepeats)
    }

    /** Review of c24d673: an unknown wait ends when the dialog closes by leaving the pane or a background, not only Dismiss. */
    @Test fun leavingAfterAnUnknownDirectWaitRefusalEndsTheLine() = runTest(dispatcher) {
        for (leave in listOf<() -> Unit>({ model.leavePane() }, { model.background() })) {
            open(); val request = choose(); model.updateAuthorBody(request, "Limited edit")
            changes.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", null); model.submitAuthor(request); runCurrent()
            assertNotNull(model.state.value.mutationLimit)
            leave(); runCurrent()
            assertNull("Leaving closed the dialog", model.state.value.authorDialog)
            assertNull("and ended the unknown wait's line", model.state.value.mutationLimit)
            changes.failure = null; model.foreground(); runCurrent()
        }
    }

    /** TL: leaving ends the composer's unknown wait; a known wait (with a deadline) stays. */
    @Test fun leavingEndsTheDirectComposersUnknownWaitAndKeepsAKnownOne() = runTest(dispatcher) {
        for ((retry, kept) in listOf<Pair<Long?, Boolean>>(null to false, 120L to true)) {
            open(); api.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", retry)
            model.updateDraft("Limited message"); model.send(); runCurrent()
            assertNotNull("retry=$retry: the composer's line", model.state.value.sendLimit)
            model.leavePane(); runCurrent()
            assertEquals("retry=$retry: kept only with a deadline", kept, model.state.value.sendLimit != null)
            api.sendFailure = null; model.foreground(); runCurrent()
            model.updateDraft(""); runCurrent()
        }
    }

    @Test fun aRateLimitedDirectEditKeepsItsTextIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Limited edit")
        changes.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertFalse(model.state.value.stale); assertNull(model.state.value.error)
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(
            io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_MUTATION, true), model.state.value.mutationLimit)
        assertEquals("Every refusal flips the parity (review of f6beb5b)", 1, model.state.value.mutationLimitRepeats)
        assertEquals("Limited edit", model.state.value.authorDialog?.body)
        runCurrent(); assertEquals("Nothing resends", 1, changes.edits)
        changes.failure = null; model.submitAuthor(request); runCurrent()
        assertEquals("A later Save is a fresh choice", 2, changes.edits)
        assertNull(model.state.value.mutationLimit)
    }

    /** #323b2: a direct delete refused by the same budget is definite too (direct-messages/delete.php). */
    @Test fun aRateLimitedDirectDeleteIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); val request = choose(AuthorChangeKind.DELETE)
        changes.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertNotNull(model.state.value.mutationLimit)
        runCurrent(); assertEquals(1, changes.deletes)
    }

    /** Guard (TL, #323b2): a proxy's 429 on a direct edit keeps M5b1's uncertainty. */
    @Test fun aProxy429DirectEditStillLeavesAuthorUncertainty() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Maybe committed")
        changes.failure = ApiFailure(FailureKind.HTTP, 429, null); model.submitAuthor(request); runCurrent()
        assertNotNull(model.state.value.authorUnknown); assertNull(model.state.value.mutationLimit)
    }

    @Test fun forbiddenPostIsAlsoUncertainAndAFailedRecoveryGetCannotClearIt() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Proposal")
        changes.failure = ApiFailure(FailureKind.HTTP, 403, "forbidden"); model.submitAuthor(request); runCurrent()
        val marker = checkNotNull(model.state.value.authorUnknown); api.historyFailure = ApiFailure(FailureKind.HTTP, 500)
        model.checkAuthorHistory(api.session.value, marker); runCurrent()
        assertSame(marker, model.state.value.authorUnknown); assertEquals(1, changes.edits)
        assertEquals("Proposal", model.state.value.authorDialog?.body)
    }
    @Test fun closingAndBackgroundDropProposalButKeepOnlyOriginalPeerUncertainty() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Private proposal")
        changes.failure = ApiFailure(FailureKind.TIMEOUT); model.submitAuthor(request); runCurrent()
        val marker = checkNotNull(model.state.value.authorUnknown); model.dismissAuthor(request)
        assertNull(model.state.value.authorDialog); model.background(); model.foreground(); runCurrent()
        assertSame(marker, model.state.value.authorUnknown); assertNull(model.state.value.authorDialog)
        model.updateAuthorBody(request, "Old callback"); assertNull(model.state.value.authorDialog)
    }
    @Test fun authorGetDoesNotGrantExistingUncertainSendConsent() = runTest(dispatcher) {
        open(); model.updateDraft("Unknown send"); api.sendFailure = ApiFailure(FailureKind.TIMEOUT)
        model.send(); runCurrent(); model.invalidate(); runCurrent()
        assertTrue(model.state.value.uncertainSend); assertFalse(model.state.value.checkedUnknown)
        val request = choose(); model.updateAuthorBody(request, "Edit proposal"); changes.failure = ApiFailure(FailureKind.TIMEOUT)
        model.submitAuthor(request); runCurrent(); val marker = checkNotNull(model.state.value.authorUnknown)
        model.checkAuthorHistory(api.session.value, marker); runCurrent(); model.allowDuplicateRisk()
        assertTrue(model.state.value.uncertainSend); assertFalse(model.state.value.checkedUnknown)
        assertEquals("Unknown send", model.state.value.draft); assertEquals(1, api.sends)
    }
    @Test fun accountRetirementRejectsLatePostWithoutRestoringPrivateState() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Private proposal")
        changes.gate = CompletableDeferred(); changes.ignoreCancellation = true; model.submitAuthor(request); runCurrent()
        api.session.value = api.session.value.copy(generation = 2, user = SessionUser(9, "Replacement", listOf("member"), 1, false))
        runCurrent(); changes.gate!!.complete(Unit); runCurrent()
        assertNull(model.state.value.peerId); assertNull(model.state.value.authorDialog); assertNull(model.state.value.authorUnknown)
        assertTrue(model.state.value.messages.isEmpty()); assertTrue(model.drafts.value.isEmpty())
        model.submitAuthor(request); model.updateAuthorBody(request, "Stale callback"); assertEquals(1, changes.edits)
    }
    @Test fun peerNavigationDuringPostRetainsOriginalIdsButNeverTheProposalOrLateResponse() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Private proposal")
        changes.gate = CompletableDeferred(); changes.ignoreCancellation = true; model.submitAuthor(request); runCurrent()
        model.open(9); runCurrent(); assertEquals(9L, model.state.value.peerId)
        changes.gate!!.complete(Unit); runCurrent(); assertEquals(9L, model.state.value.peerId)
        assertNull(model.state.value.authorUnknown); assertNull(model.state.value.authorDialog)
        model.open(8); runCurrent(); assertEquals(10L, model.state.value.authorUnknown?.messageId)
        assertNull(model.state.value.authorDialog); assertEquals(1, changes.edits)
    }
    @Test fun queuedInvalidationsWaitBehindAuthorPostAndNeverReplayIt() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Proposal")
        changes.gate = CompletableDeferred(); model.submitAuthor(request); runCurrent(); val before = api.histories
        repeat(3) { model.invalidate() }; runCurrent(); assertEquals(before, api.histories)
        assertTrue(model.state.value.authorWriting); changes.gate!!.complete(Unit); runCurrent()
        assertEquals(1, changes.edits); assertFalse(model.state.value.busy); assertEquals("Proposal", model.state.value.messages.first().body)
    }
    @Test fun pureQuoteUpdateNeverTouchesAnotherPeerOrEnablesUnavailableTargets() {
        val unavailable = row(11, reply = DirectReply("direct", 10, false, null))
        val otherPeer = row(12, peer = 9, reply = DirectReply("direct", 10, true,
            DirectReplyTarget(10, MessagePerson(7, "Member"), "Other", false)))
        val result = row(10, body = "New")
        val applied = applyDirectAuthorResult(listOf(unavailable, otherPeer), result)
        assertSame(unavailable, applied[0]); assertSame(otherPeer, applied[1])
    }
    @Test fun malformedAcknowledgmentRemainsUncertainInTheOriginalPeer() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Proposal"); changes.wrongPeerResult = true
        model.submitAuthor(request); runCurrent()
        assertEquals(8L, model.state.value.authorUnknown?.peerId); assertEquals(10L, model.state.value.authorUnknown?.messageId)
        assertEquals(FailureKind.INCOMPATIBLE, model.state.value.error?.kind); assertEquals(1, changes.edits)
    }
    @Test fun guestAndStaleOwnerCallbacksCannotOpenOrSubmit() = runTest(dispatcher) {
        open(); val owner = api.session.value; val original = model.state.value.messages.first(); val request = choose()
        api.session.value = api.session.value.copy(user = SessionUser(7, "Guest", listOf("guest"), 1, true)); runCurrent()
        assertFalse(model.beginAuthor(owner, 8, original, AuthorChangeKind.DELETE)); model.submitAuthor(request)
        assertNull(model.state.value.authorDialog); assertEquals(0, changes.edits); assertEquals(0, changes.deletes)
    }
    @Test fun oneHundredUnknownPeersNeverEvictAndExplicitGetReleasesCapacity() = runTest(dispatcher) {
        changes.failure = ApiFailure(FailureKind.HTTP, 500)
        for (peer in 100L..199L) {
            api.rows = api.rows + row(1000 + peer, peer = peer)
            open(peer); val request = choose(); model.updateAuthorBody(request, "Proposal $peer")
            model.submitAuthor(request); runCurrent(); assertNotNull(model.state.value.authorUnknown)
        }
        api.rows = api.rows + row(1200, peer = 200); open(200)
        assertTrue(model.authorCapacityFull())
        assertFalse(model.beginAuthor(api.session.value, 200, model.state.value.messages.first(), AuthorChangeKind.EDIT))
        assertTrue(model.state.value.authorLimit); assertEquals(100, changes.edits)
        open(100); val first = checkNotNull(model.state.value.authorUnknown)
        assertEquals(1100L, first.messageId); model.checkAuthorHistory(api.session.value, first); runCurrent()
        assertNull(model.state.value.authorUnknown); open(200); assertFalse(model.authorCapacityFull())
        assertTrue(model.canBeginAuthor(api.session.value, 200, model.state.value.messages.first(), AuthorChangeKind.EDIT))
        assertEquals(100, changes.edits)
    }
    @Test fun targetLookupCannotCancelAnActiveAuthorPostOrAdoptItsWindow() = runTest(dispatcher) {
        open(); val owner = api.session.value
        val target = io.github.thiesi.chitchat.core.targets.TargetRequest(owner,
            io.github.thiesi.chitchat.core.targets.MessageTarget.DirectMessage(8, 10))
        val snapshot = io.github.thiesi.chitchat.core.targets.TargetSnapshot.DirectMessage(target,
            api.context(8), api.history(8, null, 50))
        val request = choose(); model.updateAuthorBody(request, "Proposal"); changes.gate = CompletableDeferred()
        model.submitAuthor(request); runCurrent()
        assertFalse(model.canPrepareTarget(snapshot)); assertFalse(model.prepareTarget(snapshot)); assertFalse(model.adoptTarget(snapshot))
        model.targetDenied(target, ApiFailure(FailureKind.HTTP, 404, "message_not_found")); model.dismissAuthor(request)
        assertTrue(model.state.value.busy); assertSame(request, model.state.value.authorDialog?.request)
        changes.gate!!.complete(Unit); runCurrent()
        assertEquals(1, changes.edits); assertNull(model.state.value.authorUnknown)
        assertEquals("Proposal", model.state.value.messages.first().body)
    }
    @Test fun resourceDenialRetiresProposalAndPrivateRowsButNotDraftOrUnknownIds() = runTest(dispatcher) {
        open(); val owner = api.session.value; model.updateDraft("Ordinary draft")
        val request = choose(); model.updateAuthorBody(request, "Private proposal"); changes.failure = ApiFailure(FailureKind.HTTP, 500)
        model.submitAuthor(request); runCurrent(); val marker = checkNotNull(model.state.value.authorUnknown)
        model.targetDenied(io.github.thiesi.chitchat.core.targets.TargetRequest(owner,
            io.github.thiesi.chitchat.core.targets.MessageTarget.DirectMessage(8, 10)), ApiFailure(FailureKind.HTTP, 403, "forbidden"))
        assertNull(model.state.value.authorDialog); assertTrue(model.state.value.messages.isEmpty()); assertFalse(model.state.value.loaded)
        assertEquals("Ordinary draft", model.state.value.draft); assertSame(marker, model.state.value.authorUnknown)
        assertEquals(1, changes.edits); assertEquals(0, api.sends)
    }
    @Test fun retiredUnknownMarkerCannotClearASameIdSuccessor() = runTest(dispatcher) {
        open(); val owner = api.session.value; changes.failure = ApiFailure(FailureKind.TIMEOUT)
        val first = choose(); model.updateAuthorBody(first, "First proposal"); model.submitAuthor(first); runCurrent()
        val old = checkNotNull(model.state.value.authorUnknown); model.checkAuthorHistory(owner, old); runCurrent()
        model.dismissAuthor(first); val second = choose(); model.updateAuthorBody(second, "Second proposal")
        model.submitAuthor(second); runCurrent(); val current = checkNotNull(model.state.value.authorUnknown); val histories = api.histories
        model.checkAuthorHistory(owner, old); runCurrent()
        assertSame(current, model.state.value.authorUnknown); assertEquals(histories, api.histories); assertEquals(2, changes.edits)
    }
    @Test fun laterCanonicalTombstoneInAnEditAcknowledgmentIsConfirmedNotReplayed() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Proposal"); changes.concurrentDelete = true
        model.submitAuthor(request); runCurrent()
        assertTrue(model.state.value.messages.first().deleted); assertNull(model.state.value.messages.first().body)
        assertNull(model.state.value.authorUnknown); assertNull(model.state.value.authorDialog); assertEquals(1, changes.edits)
    }

    private class Directs : DirectOperations {
        val privacy = MessagePrivacy(DirectPrivacy(false, false, "admin", "permanently", 0),
            RevisionPrivacy(false, "super_admin", true, true, false))
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Member", listOf("member"), 1, false), privacy = privacy,
            chatPolicy = ChatPolicy(emptySet(), null, DisplayPreferences())))
        var rows = listOf(row(10)); var relationship = DirectRelationship(false, true); var mute: RoomMute? = null
        var historyFailure: ApiFailure? = null; var sendFailure: ApiFailure? = null
        var histories = 0; var sends = 0; var reads = 0; var blocks = 0
        override suspend fun context(peerId: Long) = DirectContext(MessagePerson(peerId, "Peer"), relationship,
            privacy, DisplayPreferences(), mute)
        /** #447: the model's context reads' freshness (true = a bootstrap), in order. */
        val fresh = mutableListOf<Boolean>()
        override suspend fun context(peerId: Long, fresh: Boolean): DirectContext { this.fresh += fresh; return context(peerId) }
        override suspend fun history(peerId: Long, beforeId: Long?, limit: Int): DirectPage {
            histories++; historyFailure?.let { throw it }
            val page = rows.filter { peerId in setOf(it.sender.id, it.recipient.id) && (beforeId == null || it.id < beforeId) }.takeLast(limit)
            return DirectPage(page, page.firstOrNull()?.id, page.size == limit)
        }
        override suspend fun inbox() = DirectInbox(emptyList(), privacy, DisplayPreferences())
        override suspend fun search(prefix: String, limit: Int) = emptyList<MessagePerson>()
        override suspend fun send(peerId: Long, body: String, replyId: Long?): Long { sends++; sendFailure?.let { throw it }; return 99 }
        override suspend fun read(peerId: Long): Int { reads++; return 0 }
        override suspend fun setBlocked(peerId: Long, blocked: Boolean): DirectRelationship {
            blocks++; relationship = DirectRelationship(blocked, !blocked); return relationship
        }
    }
    private class Changes(private val api: Directs) : MessageMutationOperations {
        var edits = 0; var deletes = 0; var body: String? = null; var failure: ApiFailure? = null
        var commitBeforeFailure = false; var failGetAfterAck = false; var wrongPeerResult = false; var concurrentDelete = false
        var cancelWrite = false
        var gate: CompletableDeferred<Unit>? = null; var ignoreCancellation = false
        private suspend fun mutate(original: DirectMessage, text: String?, delete: Boolean): DirectMessage {
            if (ignoreCancellation) withContext(NonCancellable) { gate?.await() } else gate?.await()
            if (cancelWrite) throw kotlinx.coroutines.CancellationException("Caller job cancelled") // #428 guard: what a cancelled caller job throws.
            val changed = DirectMessage(original.id, original.sender, original.recipient, text, original.readAt,
                original.createdAt, original.outgoing, delete, "2026-10-20T10:05:00Z", !delete, !delete,
                original.replyTo.takeUnless { delete }, if (delete) emptyList() else original.mentions,
                original.reactions, original.attachment.takeUnless { delete })
            if (failure == null || commitBeforeFailure) api.rows = api.rows.map { if (it.id == original.id) changed else it }
            failure?.let { throw it }
            if (failGetAfterAck) api.historyFailure = ApiFailure(FailureKind.HTTP, 500)
            return if (wrongPeerResult) row(original.id, peer = 9, body = text) else changed
        }
        override suspend fun editDirect(expected: SessionState, original: DirectMessage, body: String): DirectMessage {
            edits++; this.body = body.phpTrim(); return mutate(original, this.body.takeUnless { concurrentDelete }, concurrentDelete)
        }
        override suspend fun deleteDirect(expected: SessionState, original: DirectMessage): DirectMessage {
            deletes++; return mutate(original, null, true)
        }
        override suspend fun editRoom(expected: SessionState, original: RoomMessage, body: String): RoomMessage = error("Not a room operation")
        override suspend fun removeRoom(expected: SessionState, original: RoomMessage, reason: String): RoomMessage = error("Not a room operation")
        override suspend fun deleteRoom(expected: SessionState, original: RoomMessage): RoomMessage = error("Not a room operation")
    }
    companion object {
        private fun row(id: Long, peer: Long = 8, body: String? = "Original", outgoing: Boolean = true,
            read: String? = "2026-10-20T10:00:00Z", edited: String? = null, canEdit: Boolean = outgoing,
            canDelete: Boolean = outgoing, reply: DirectReply? = null) = DirectMessage(id,
            MessagePerson(if (outgoing) 7 else peer, "Sender"), MessagePerson(if (outgoing) peer else 7, "Recipient"),
            body, read, "2026-10-20T10:00:00Z", outgoing, false, edited, canEdit, canDelete, reply, emptyList(), emptyList(), null)
    }

    /** #426 A (TL): direct-messages/edit.php checks CSRF before any work, so csrf_failed is definite: text kept. */
    @Test fun issue426ACsrfRefusedDirectEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Refused edit")
        changes.failure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertFalse(model.state.value.stale)
        runCurrent(); assertEquals("Nothing resent", 1, changes.edits)
    }

    /** #426 A (TL): direct-messages/delete.php checks CSRF before any work too. */
    @Test fun issue426ACsrfRefusedDirectDeleteIsDefinite() = runTest(dispatcher) {
        open(); val request = choose(AuthorChangeKind.DELETE)
        changes.failure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed"); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
    }

    // #428 (TL): the app's own refusal of the write's own request is definite (the DM actor's own catch).
    private val localRefusal = ApiFailure(FailureKind.HTTP, code = io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED)

    @Test fun issue428ALocallyRefusedDirectEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Refused edit")
        changes.failure = localRefusal; model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertEquals(io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED, model.state.value.error?.code)
        assertNull("A local refusal, never a server status", model.state.value.error?.status)
        assertFalse(model.state.value.stale)
        runCurrent(); assertEquals("Nothing resent", 1, changes.edits)
    }

    @Test fun issue428ALocallyRefusedDirectDeleteIsDefinite() = runTest(dispatcher) {
        open(); val request = choose(AuthorChangeKind.DELETE)
        changes.failure = localRefusal; model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        assertEquals(1, changes.deletes)
    }

    /** #442: the not-ready refusal of the write's own request is definite, like #428's flags. */
    @Test fun issue442ANotReadyDirectEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Refused edit")
        changes.failure = io.github.thiesi.chitchat.core.session.busyRefusal(); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertEquals("Still connecting", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY, model.state.value.error?.code)
        assertFalse(model.state.value.stale)
        runCurrent(); assertEquals("Nothing resent", 1, changes.edits)
    }

    @Test fun issue442ANotReadyDirectDeleteIsDefinite() = runTest(dispatcher) {
        open(); val request = choose(AuthorChangeKind.DELETE)
        changes.failure = io.github.thiesi.chitchat.core.session.busyRefusal(); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        assertEquals(1, changes.deletes)
    }

    /** Guard (#442): a server 403 that isn't csrf or rules, and a dropped connection, stay possibly committed (M5b1). */
    @Test fun issue442AServerForbiddenDirectEditStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.EDIT, ApiFailure(FailureKind.HTTP, 403, null)) }

    @Test fun issue442ANetworkFailedDirectEditStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.EDIT, ApiFailure(FailureKind.NETWORK)) }

    @Test fun issue442AServerForbiddenDirectDeleteStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.DELETE, ApiFailure(FailureKind.HTTP, 403, null)) }

    @Test fun issue442ANetworkFailedDirectDeleteStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.DELETE, ApiFailure(FailureKind.NETWORK)) }

    private fun kotlinx.coroutines.test.TestScope.uncertainAuthor(kind: AuthorChangeKind, failure: ApiFailure) {
        open(); val request = choose(kind); if (kind == AuthorChangeKind.EDIT) model.updateAuthorBody(request, "Maybe saved")
        changes.failure = failure; model.submitAuthor(request); runCurrent()
        assertNotNull("$kind ${failure.kind} ${failure.status}: may have committed", model.state.value.authorUnknown)
        assertEquals("Never resent", 1, changes.edits + changes.deletes)
    }

    /** Guard (#428): a cancelled caller job stays a cancellation: M5b1's uncertainty, no refusal line. */
    @Test fun issue428ACancelledDirectAuthorJobStaysACancellation() = runTest(dispatcher) {
        open(); val edit = choose(); model.updateAuthorBody(edit, "Cancelled")
        changes.cancelWrite = true; model.submitAuthor(edit); runCurrent()
        assertNotNull("Edit: may have committed", model.state.value.authorUnknown)
        assertNull("Edit: no refusal line", model.state.value.error)
        assertEquals(1, changes.edits)
    }

    @Test fun issue428ACancelledDirectDeleteJobStaysACancellation() = runTest(dispatcher) {
        open(); val delete = choose(AuthorChangeKind.DELETE)
        changes.cancelWrite = true; model.submitAuthor(delete); runCurrent()
        assertNotNull("Delete: may have committed", model.state.value.authorUnknown)
        assertNull("Delete: no refusal line", model.state.value.error)
        assertEquals(1, changes.deletes)
    }

    /** Guard (TL, #426 A): only the exact code is definite; a 403 with no code (a proxy) stays possibly committed. */
    @Test fun aForbiddenDirectEditWithNoCodeStillLeavesAuthorUncertainty() = runTest(dispatcher) {
        open(); val request = choose(); model.updateAuthorBody(request, "Maybe committed")
        changes.failure = ApiFailure(FailureKind.HTTP, 403, null); model.submitAuthor(request); runCurrent()
        assertNotNull("M5b1: may have committed", model.state.value.authorUnknown)
        assertEquals(1, changes.edits)
    }
}
