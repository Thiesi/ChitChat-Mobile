package io.github.thiesi.chitchat.feature.conversation

import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind

import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.direct.DirectMessage
import io.github.thiesi.chitchat.core.mutations.AuthorMessageActions
import io.github.thiesi.chitchat.core.mutations.MessageMutationOperations
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.realtime.*
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoomAuthorChangeTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Fixture()
    private lateinit var model: ConversationViewModel
    @Before fun setUp() { Dispatchers.setMain(dispatcher); model = ConversationViewModel(fake, mutations = fake) }
    @After fun tearDown() { model.cancel(); fake.gate?.complete(Unit); fake.readGate?.complete(Unit); Dispatchers.resetMain() }
    private fun TestScope.open(room: Long = 42) { model.foreground(); model.open(room); runCurrent() }
    private fun own() = model.state.value.messages.first()
    private fun begin(kind: AuthorChangeKind = AuthorChangeKind.EDIT): RoomAuthorRequest {
        assertTrue(model.beginAuthor(fake.session.value, checkNotNull(model.state.value.roomId), own(), kind))
        return checkNotNull(model.state.value.authorDialog).request
    }

    @Test fun unknownHintsOtherAuthorsAndOldInstancesCannotOpenAuthorControls() = runTest(dispatcher) {
        open(); val original = own()
        assertFalse(model.canBeginAuthor(fake.session.value, 42, model.state.value.messages.last(), AuthorChangeKind.EDIT))
        fake.rows[42] = listOf(message(10, hints = null)); model.refresh(); runCurrent()
        assertFalse(model.canBeginAuthor(fake.session.value, 42, own(), AuthorChangeKind.DELETE))
        assertFalse(model.beginAuthor(fake.session.value, 42, original, AuthorChangeKind.EDIT))
        assertNull(model.state.value.authorDialog); assertEquals(0, fake.writes)
    }

    @Test fun muteBlocksEditButNotPermittedOwnDeletion() = runTest(dispatcher) {
        fake.mute = RoomMute(1, "room", 42, null, "Fixture"); open()
        assertFalse(model.canBeginAuthor(fake.session.value, 42, own(), AuthorChangeKind.EDIT))
        assertTrue(model.canBeginAuthor(fake.session.value, 42, own(), AuthorChangeKind.DELETE))
    }

    @Test fun modalPreservesComposerReplyAndSuppressesReadAndSend() = runTest(dispatcher) {
        open(); model.updateDraft("Ordinary draft")
        assertTrue(model.replyTo(fake.session.value, 42, own())); val reply = model.state.value.composerReply
        val request = begin(); model.updateAuthorBody(request, "Edited draft")
        model.updateDraft("Stale composer callback"); model.send(); model.viewport(null, 11, true); runCurrent()
        assertEquals("Ordinary draft", model.state.value.draft); assertSame(reply, model.state.value.composerReply)
        assertEquals("Edited draft", model.state.value.authorDialog?.body)
        assertEquals(0, fake.sends); assertEquals(0, fake.reads)
        model.dismissAuthor(request); assertNull(model.state.value.authorDialog)
        assertEquals("Ordinary draft", model.state.value.draft); assertFalse(model.state.value.atLatest)
    }

    @Test fun editIsLiteralAndAcknowledgedBeforeCanonicalRefreshWithoutAlteringDraft() = runTest(dispatcher) {
        open(); model.updateDraft("Kept draft"); val request = begin()
        model.updateAuthorBody(request, "/ping Bob\nliteral edit")
        model.submitAuthor(request); runCurrent()
        assertEquals(1, fake.writes); assertEquals("/ping Bob\nliteral edit", fake.lastBody)
        assertEquals("/ping Bob\nliteral edit", own().body)
        assertEquals("Kept draft", model.state.value.draft); assertEquals("author_edited", model.state.value.notice)
        assertNull(model.state.value.authorDialog); assertFalse(model.state.value.uncertainSend)
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.busy)
    }

    @Test fun emptyAndOverlongEditsNeverCallMutationTransport() = runTest(dispatcher) {
        open(); val request = begin()
        for (body in listOf(" \n\u0000", "x".repeat(4001))) {
            model.updateAuthorBody(request, body); model.submitAuthor(request); runCurrent()
            assertNotNull(model.state.value.authorDialog?.validation)
        }
        assertEquals(0, fake.writes)
    }

    @Test fun canonicalReplacementDisablesOldEditAndDismissedRequestCannotAffectSuccessor() = runTest(dispatcher) {
        open(); val old = begin(); model.updateAuthorBody(old, "Old draft")
        fake.rows[42] = listOf(message(10, body = "Remote edit")); model.refresh(); runCurrent()
        assertFalse(model.authorAvailable(old)); model.submitAuthor(old); assertEquals(0, fake.writes)
        model.dismissAuthor(old); val fresh = begin()
        model.updateAuthorBody(old, "Late text"); model.dismissAuthor(old); model.submitAuthor(old)
        assertSame(fresh, model.state.value.authorDialog?.request)
        assertEquals("Remote edit", model.state.value.authorDialog?.body); assertEquals(0, fake.writes)
    }

    @Test fun successfulDeletionDropsCanonicalBodyAndNeverBecomesUncertainSend() = runTest(dispatcher) {
        open(); model.updateDraft("Unsent"); model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent()
        assertTrue(own().deleted); assertNull(own().body); assertNull(own().attachment); assertNull(own().replyTo)
        assertEquals("Unsent", model.state.value.draft); assertEquals("author_deleted", model.state.value.notice)
        assertFalse(model.state.value.uncertainSend); assertNull(model.state.value.authorUnknown)
    }

    private fun theirs() = model.state.value.messages.first { it.id == 11L }
    private fun removing(): RoomAuthorRequest {
        assertTrue(model.beginAuthor(fake.session.value, 42, theirs(), AuthorChangeKind.REMOVE))
        return checkNotNull(model.state.value.authorDialog).request
    }

    @Test fun aModeratorRemovesOnlyWhatTheServerOffersAndOnlySomeoneElses() = runTest(dispatcher) {
        fake.rows[42] = listOf(message(10, hints = AuthorMessageActions(true, true, true)), message(11, sender = 8, hints = AuthorMessageActions(false, false, true)),
            message(12, sender = 8, hints = AuthorMessageActions(false, false)))
        open(); model.updateDraft("Kept draft")
        assertFalse("One's own message is deleted, not removed", model.beginAuthor(fake.session.value, 42, own(), AuthorChangeKind.REMOVE))
        assertFalse(model.beginAuthor(fake.session.value, 42, model.state.value.messages.first { it.id == 12L }, AuthorChangeKind.REMOVE))
        assertFalse(model.beginAuthor(fake.session.value, 42, theirs(), AuthorChangeKind.DELETE))
        val request = removing()
        model.updateAuthorBody(request, "r".repeat(501)); model.submitAuthor(request); runCurrent(); assertEquals(0, fake.writes)
        model.updateAuthorBody(request, "Spam"); model.submitAuthor(request); runCurrent()
        assertEquals(1, fake.writes); assertEquals("Spam", fake.lastBody); assertTrue(theirs().deleted); assertNull(theirs().body)
        assertEquals("author_removed", model.state.value.notice); assertNull(model.state.value.authorDialog)
        assertEquals("Kept draft", model.state.value.draft)
    }

    @Test fun aRemovalWithoutAnAnswerIsCheckedAndNeverSentAgain() = runTest(dispatcher) {
        fake.rows[42] = listOf(message(10), message(11, sender = 8, hints = AuthorMessageActions(false, false, true)))
        open(); fake.writeFailure = ApiFailure(FailureKind.NETWORK); fake.commitBeforeFailure = false
        val request = removing(); model.submitAuthor(request); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown); assertEquals(AuthorChangeKind.REMOVE, pending.kind)
        model.submitAuthor(request); assertEquals(1, fake.writes)
        fake.writeFailure = null; model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertNull(model.state.value.authorUnknown); assertNull(model.state.value.authorDialog); assertFalse(theirs().deleted); assertEquals(1, fake.writes)
        model.submitAuthor(removing()); runCurrent(); assertEquals(2, fake.writes); assertTrue(theirs().deleted)
    }

    /** #447: the reload after a confirmed edit or delete reads no fresh policy (the ACK is in hand); Check history does. */
    @Test fun theReloadAfterAConfirmedEditOrDeleteIsNotFreshButCheckHistoryIs() = runTest(dispatcher) {
        open(); fake.fresh.clear()
        val edit = begin(); model.updateAuthorBody(edit, "Edited fixture"); model.submitAuthor(edit); runCurrent()
        assertEquals("Edit", listOf(false), fake.fresh)
        model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent()
        assertEquals("Delete", listOf(false, false), fake.fresh)
    }
    @Test fun checkAuthorHistoryAfterAnUnknownEditReadsAFreshPolicy() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 500, "metadata_failed")
        val old = begin(); model.updateAuthorBody(old, "Possibly committed"); model.submitAuthor(old); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        fake.writeFailure = null; fake.fresh.clear()
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertEquals(listOf(true), fake.fresh)
    }

    @Test fun failedPostMayAlreadyHaveCommittedAndRequiresExplicitGetThenFreshChoice() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 500, "metadata_failed")
        val old = begin(); model.updateAuthorBody(old, "Possibly committed"); model.submitAuthor(old); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        assertEquals(10L, pending.messageId); assertFalse(model.state.value.uncertainSend)
        assertEquals("Possibly committed", model.state.value.authorDialog?.body); assertEquals(1, fake.writes)
        fake.writeFailure = null; model.refresh(); runCurrent()
        assertSame(pending, model.state.value.authorUnknown) // Passive/general refresh is not author consent.
        assertFalse(model.canBeginAuthor(fake.session.value, 42, own(), AuthorChangeKind.EDIT))
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertNull(model.state.value.authorUnknown); assertEquals(1, fake.writes)
        assertTrue(model.state.value.authorDialog?.checked == true)
        model.submitAuthor(old); assertEquals(1, fake.writes)
        assertEquals("Possibly committed", model.state.value.messages.first().body)
        assertTrue(model.reviewAuthorProposal(old))
        assertNotSame(old, model.state.value.authorDialog?.request); assertEquals(1, fake.writes)
    }

    /** #70/#284 (PL ruling B): the dialog's recovery flag starts on entering unknown, survives Check, edits and Review. */
    @Test fun theRecoveryPathIsMarkedFromUnknownUntilTheDialogCloses() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 500, "metadata_failed")
        val old = begin()
        assertFalse("A first edit isn't on the recovery path", checkNotNull(model.state.value.authorDialog).recovery)
        model.updateAuthorBody(old, "Possibly committed"); model.submitAuthor(old); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        assertTrue("Unknown starts it", checkNotNull(model.state.value.authorDialog).recovery)
        fake.writeFailure = null; model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertTrue("Check keeps it", checkNotNull(model.state.value.authorDialog).recovery)
        assertTrue(model.reviewAuthorProposal(old)); val fresh = checkNotNull(model.state.value.authorDialog).request
        assertTrue("Review carries it to the fresh dialog", checkNotNull(model.state.value.authorDialog).recovery)
        model.updateAuthorBody(fresh, "Another choice")
        assertTrue("An edit keeps it", checkNotNull(model.state.value.authorDialog).recovery)
        model.dismissAuthor(fresh)
        assertNull("It goes with the dialog", model.state.value.authorDialog)
        begin()
        assertFalse("A fresh first edit starts without it", checkNotNull(model.state.value.authorDialog).recovery)
    }

    /** #438: 403 username_change_required is the same definite refusal, at the same server check. */
    @Test fun anEditRefusedForTheUsernameKeepsItsTextAndIsNotUnknown() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, "username_change_required")
        val request = begin(); model.updateAuthorBody(request, "Refused edit"); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.uncertainSend)
        assertEquals("Refused edit", model.state.value.authorDialog?.body); assertEquals(1, fake.writes)
        assertEquals("The screen names the reason", "username_change_required", model.state.value.error?.code)
    }

    /** O3b3b: 403 rules_acceptance_required is definite. The edit dialog keeps its text, nothing is unknown, nothing resends. */
    @Test fun aRulesRefusedEditKeepsItsTextIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, "rules_acceptance_required")
        val request = begin(); model.updateAuthorBody(request, "Refused edit"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertFalse(model.state.value.uncertainSend)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        fake.writeFailure = null
        fake.session.value = fake.session.value.copy(rules = io.github.thiesi.chitchat.core.policies.RulesStatus(4, null, false))
        runCurrent()
        assertEquals("Nothing resends after I agree", 1, fake.writes)
    }

    /**
     * #323b2: room_message_mutation's own 429 is definite (edit-message.php consumes before any work). The dialog keeps
     * its text, nothing is unknown or stale, the wait line shows, nothing resends; a later Save still works.
     */
    /**
     * Review of f6beb5b (TL): a dialog opened during a known wait another write started shows the line (`mutationNotice`)
     * while [ConversationUiState.mutationLimit] is still null. The first refused tap there must flip the parity, or its
     * description wouldn't change and TalkBack would stay silent.
     */
    @Test fun theFirstRefusalDuringAKnownWaitFlipsTheParity() = runTest(dispatcher) {
        open()
        fake.session.value = fake.session.value.copy(rateWaits = mapOf(io.github.thiesi.chitchat.core.session.RateBudget.ROOM_MESSAGE_MUTATION to
            io.github.thiesi.chitchat.core.session.RateWait(Long.MAX_VALUE / 2, 1, 7)))
        val request = begin(); model.updateAuthorBody(request, "Limited edit")
        assertNull("Opening sets no notice of its own", model.state.value.mutationLimit)
        assertEquals(0, model.state.value.mutationLimitRepeats)
        fake.writeFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120); model.submitAuthor(request); runCurrent()
        assertNotNull(model.state.value.mutationLimit)
        assertEquals("The first refused tap flips the parity", 1, model.state.value.mutationLimitRepeats)
    }

    /** Review of c24d673: an unknown wait (no deadline) ends when the dialog closes by leaving too, not only by Dismiss. */
    @Test fun leavingAfterAnUnknownWaitRefusalEndsTheLine() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", null)
        val request = begin(); model.updateAuthorBody(request, "Limited edit"); model.submitAuthor(request); runCurrent()
        assertNotNull(model.state.value.mutationLimit)
        model.background(); runCurrent()
        assertNull("Leaving closed the dialog", model.state.value.authorDialog)
        assertNull("and ended the unknown wait's line", model.state.value.mutationLimit)
    }

    /** TL: leaving ends the composer's unknown wait ("Try again later."); a known wait (with a deadline) stays. */
    @Test fun leavingEndsTheComposersUnknownWaitAndKeepsAKnownOne() = runTest(dispatcher) {
        for ((retry, kept) in listOf<Pair<Long?, Boolean>>(null to false, 120L to true)) {
            open(); fake.sendFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", retry)
            model.updateDraft("Limited message"); model.send(); runCurrent()
            assertNotNull("retry=$retry: the composer's line", model.state.value.sendLimit)
            model.background(); runCurrent()
            assertEquals("retry=$retry: kept only with a deadline", kept, model.state.value.sendLimit != null)
            fake.sendFailure = null; model.foreground(); runCurrent()
            model.updateDraft(""); runCurrent()
        }
    }

    @Test fun aRateLimitedEditKeepsItsTextIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120)
        val request = begin(); model.updateAuthorBody(request, "Limited edit"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertFalse("Nothing changed on the server", model.state.value.stale)
        assertNull("Its line, not the error", model.state.value.error)
        assertEquals(io.github.thiesi.chitchat.core.session.RateLimitNotice(
            io.github.thiesi.chitchat.core.session.RateBudget.ROOM_MESSAGE_MUTATION, true), model.state.value.mutationLimit)
        // Review of f6beb5b: the first refusal flips the parity too (the line may already show a wait known at opening).
        assertEquals("Every refusal flips the parity", 1, model.state.value.mutationLimitRepeats)
        assertEquals("The edit dialog keeps its text", "Limited edit", model.state.value.authorDialog?.body)
        runCurrent(); assertEquals("Nothing resends", 1, fake.writes)
        fake.writeFailure = null; model.submitAuthor(request); runCurrent()
        assertEquals("A later Save is a fresh choice", 2, fake.writes)
        assertNull("A confirmed edit ends the line", model.state.value.mutationLimit)
    }

    /** #323b2: a delete refused by the same budget is definite too (delete-own-message.php consumes before any work). */
    @Test fun aRateLimitedDeleteIsNotUnknownAndNeverResends() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 120)
        val request = begin(AuthorChangeKind.DELETE); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        assertNotNull(model.state.value.mutationLimit); runCurrent(); assertEquals(1, fake.writes)
    }

    /**
     * Review of 2f560da (#323b2): a rate_limited 429 on Check history (a GET) isn't the mutation's refusal. The uncertainty
     * stays unresolved, the error shows and no wait line appears.
     */
    @Test fun aRateLimitedAuthorCheckHistoryKeepsTheUncertaintyAndShowsTheError() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.NETWORK)
        val request = begin(); model.updateAuthorBody(request, "Maybe committed"); model.submitAuthor(request); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        fake.writeFailure = null; fake.historyFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 60)
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertSame("Still unresolved", pending, model.state.value.authorUnknown)
        assertNotNull("The error shows", model.state.value.error)
        assertNull("No mutation wait line", model.state.value.mutationLimit)
        assertEquals(1, fake.writes)
    }

    /** Guard (TL, #323b2): a proxy's 429 (no rate_limited code) after the write starts keeps M5b1's uncertainty. */
    @Test fun aProxy429EditStillLeavesAuthorUncertainty() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 429, null)
        val request = begin(); model.updateAuthorBody(request, "Maybe committed"); model.submitAuthor(request); runCurrent()
        assertNotNull("M5b1: may have committed", model.state.value.authorUnknown)
        assertNull(model.state.value.mutationLimit); assertEquals(1, fake.writes)
    }

    /** Guard (TL, O3b3b): only the exact rules refusal is definite. Another 403 after the write starts stays uncertain. */
    @Test fun aDifferentForbiddenEditStillLeavesAuthorUncertainty() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden")
        val request = begin(); model.updateAuthorBody(request, "Maybe committed"); model.submitAuthor(request); runCurrent()
        assertNotNull("M5b1: may have committed", model.state.value.authorUnknown)
        assertEquals(1, fake.writes)
    }

    @Test fun acknowledgedWriteFollowedByFailedGetStaysConfirmed() = runTest(dispatcher) {
        open(); fake.failGetAfterWrite = true; val request = begin()
        model.updateAuthorBody(request, "Confirmed edit"); model.submitAuthor(request); runCurrent()
        assertEquals("Confirmed edit", own().body); assertEquals("author_edited", model.state.value.notice)
        assertTrue(model.state.value.stale); assertNotNull(model.state.value.error)
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.uncertainSend)
        assertEquals(1, fake.writes); assertFalse(model.state.value.busy)
    }

    @Test fun navigationDuringWriteRetainsOnlyOriginalRoomUncertaintyAndRejectsLateResponse() = runTest(dispatcher) {
        open(); model.updateDraft("Room42 draft"); fake.gate = CompletableDeferred()
        val request = begin(); model.updateAuthorBody(request, "In flight"); model.submitAuthor(request); runCurrent()
        assertTrue(model.state.value.authorWriting)
        model.open(43); runCurrent()
        assertEquals(43L, model.state.value.roomId); assertNull(model.state.value.authorUnknown)
        assertNull(model.state.value.authorDialog); assertFalse(model.state.value.uncertainSend)
        fake.gate?.complete(Unit); runCurrent(); assertEquals(43L, own().roomId)
        model.open(42); runCurrent()
        assertEquals(10L, model.state.value.authorUnknown?.messageId)
        assertEquals("Room42 draft", model.state.value.draft); assertFalse(model.state.value.uncertainSend)
        assertEquals(1, fake.writes)
    }

    @Test fun retiredAccountCannotWriteOrRestoreEditorOrUnknownState() = runTest(dispatcher) {
        open(); val oldSession = fake.session.value; val request = begin(); fake.gate = CompletableDeferred()
        model.updateAuthorBody(request, "Account-bound edit")
        model.submitAuthor(request); runCurrent()
        fake.session.value = oldSession.copy(generation = 2, user = SessionUser(9, "Replacement", listOf("member"), 1, false))
        runCurrent(); assertNull(model.state.value.authorDialog); assertNull(model.state.value.authorUnknown)
        fake.gate?.complete(Unit); runCurrent()
        model.submitAuthor(request); assertEquals(1, fake.writes)
        assertTrue(model.state.value.messages.isEmpty()); assertNull(model.state.value.authorUnknown)
        assertFalse(model.beginAuthor(oldSession, 42, request.original, AuthorChangeKind.DELETE))
    }

    @Test fun explicitAuthorGetDoesNotGrantExistingUncertainSendConsent() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.NETWORK); val request = begin()
        model.updateAuthorBody(request, "Unconfirmed edit"); model.submitAuthor(request); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        model.dismissAuthor(request) // Explicitly retire only the editor; the room warning remains.
        fake.writeFailure = null; fake.sendFailure = ApiFailure(FailureKind.NETWORK)
        model.refresh(); runCurrent(); model.updateDraft("Unconfirmed send"); model.send(); runCurrent()
        assertTrue(model.state.value.uncertainSend); assertFalse(model.state.value.reconciledAfterUncertain)
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertNull(model.state.value.authorUnknown); assertTrue(model.state.value.uncertainSend)
        assertFalse(model.state.value.reconciledAfterUncertain); assertEquals("Unconfirmed send", model.state.value.draft)
        assertEquals(1, fake.sends); assertEquals(1, fake.writes)
    }

    @Test fun failedExplicitGetDoesNotClearPendingChoiceOrReplayPost() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.TIMEOUT); model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        fake.failGetAfterWrite = true; fake.historyFailure = ApiFailure(FailureKind.NETWORK)
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertSame(pending, model.state.value.authorUnknown); assertEquals(1, fake.writes)
        assertFalse(model.state.value.busy); assertFalse(model.state.value.uncertainSend)
    }

    @Test fun noMutationAdapterMeansNoProductionFacingFakeAuthorAction() = runTest(dispatcher) {
        val ordinary = ConversationViewModel(fake)
        ordinary.foreground(); ordinary.open(42); runCurrent()
        assertFalse(ordinary.canBeginAuthor(fake.session.value, 42, ordinary.state.value.messages.first(), AuthorChangeKind.EDIT))
        ordinary.cancel()
    }

    @Test fun unchangedEditDoesNotPostAndActualEmoteAttachmentTypesRemainEditable() = runTest(dispatcher) {
        open(); val unchanged = begin(); model.submitAuthor(unchanged); runCurrent()
        assertEquals("message_unchanged", model.state.value.authorDialog?.validation); assertEquals(0, fake.writes)
        model.dismissAuthor(unchanged)
        for (type in listOf("emote", "attachment")) {
            fake.rows[42] = listOf(message(10, type = type)); model.refresh(); runCurrent()
            val request = begin(); model.updateAuthorBody(request, "/me remains literal")
            model.submitAuthor(request); runCurrent()
            assertEquals(type, own().type); assertEquals("/me remains literal", own().body)
            assertNull(model.state.value.authorUnknown)
        }
        assertEquals(2, fake.writes)
    }

    @Test fun acknowledgedDeletionRedactsQuotedBodyBeforeAFailedFollowupGet() = runTest(dispatcher) {
        fake.rows[42] = listOf(message(10), message(11, sender = 8, quote = MessageReply("room", 10, true,
            ReplyMessage(10, MessagePerson(7, "Alice"), "text", "Original fixture", false))))
        open(); fake.failGetAfterWrite = true; model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent()
        val quote = model.state.value.messages.last().replyTo?.message
        assertEquals(1, fake.writes); assertTrue(own().deleted); assertTrue(quote?.deleted == true); assertNull(quote?.body)
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.uncertainSend)
    }

    @Test fun acknowledgedEditUpdatesAvailableQuoteButNeverUpgradesUnavailableQuote() = runTest(dispatcher) {
        val available = MessageReply("room", 10, true, ReplyMessage(10, MessagePerson(7, "Alice"), "text", "Old", false))
        val unavailable = MessageReply("room", 10, false, null)
        val otherRoom = message(11, room = 43, quote = available)
        val rows = listOf(message(10), message(11, quote = available), message(12, quote = unavailable), otherRoom)
        val changed = applyRoomAuthorResult(rows, message(10, body = "Canonical edit"))
        assertEquals("Canonical edit", changed[1].replyTo?.message?.body)
        assertSame(unavailable, changed[2].replyTo); assertSame(otherRoom, changed[3])
    }

    @Test fun authorUnknownCapacityIsBoundedWithoutSilentEvictionOrPostReplay() = runTest(dispatcher) {
        fake.writeFailure = ApiFailure(FailureKind.NETWORK)
        for (room in 1L..100L) { open(room); model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent() }
        assertEquals(100, fake.writes); open(101)
        assertTrue(model.authorCapacityFull())
        assertFalse(model.beginAuthor(fake.session.value, 101, own(), AuthorChangeKind.DELETE))
        assertEquals(100, fake.writes); assertTrue(model.state.value.authorLimit)
        open(1); val original = checkNotNull(model.state.value.authorUnknown)
        model.checkAuthorHistory(fake.session.value, original); runCurrent()
        open(101); assertFalse(model.authorCapacityFull())
        assertTrue(model.beginAuthor(fake.session.value, 101, own(), AuthorChangeKind.DELETE)); assertEquals(100, fake.writes)
    }

    @Test fun authorSelectionWaitsForAnExistingReadInsteadOfCancellingItsPost() = runTest(dispatcher) {
        open(); fake.readGate = CompletableDeferred(); model.viewport(null, 11, true); runCurrent()
        assertTrue(model.state.value.reading)
        assertFalse(model.beginAuthor(fake.session.value, 42, own(), AuthorChangeKind.DELETE))
        assertEquals(0, fake.writes); fake.readGate?.complete(Unit); runCurrent()
        assertFalse(model.state.value.reading); assertNotNull(begin(AuthorChangeKind.DELETE))
        assertEquals(1, fake.reads); assertEquals(0, fake.writes)
    }

    @Test fun equivalentRefreshRetainsEditTextButUsesTheFreshCanonicalInstanceAndPermissions() = runTest(dispatcher) {
        open(); val request = begin(); val original = request.original; model.updateAuthorBody(request, "Kept private edit")
        val fresh = message(10, hints = AuthorMessageActions(false, true))
        fake.rows[42] = listOf(fresh); model.refresh(); runCurrent()
        assertNotSame(original, request.original); assertSame(fresh, request.original)
        assertEquals("Kept private edit", model.state.value.authorDialog?.body)
        assertTrue(model.authorTargetCurrent(request)); assertFalse(model.authorAvailable(request))
        model.submitAuthor(request); assertEquals(0, fake.writes)
    }

    @Test fun eventHintsCoalesceBehindAuthorPostWithoutCancellingOrReplayingIt() = runTest(dispatcher) {
        model.cancel(); model = ConversationViewModel(fake, Connection(), mutations = fake)
        open(); fake.gate = CompletableDeferred(); model.submitAuthor(begin(AuthorChangeKind.DELETE)); runCurrent()
        val histories = fake.histories
        repeat(50) { model.invalidate() }; runCurrent()
        assertEquals(histories, fake.histories); assertEquals(1, fake.writes); assertTrue(model.state.value.busy)
        fake.gate?.complete(Unit); runCurrent()
        assertEquals(histories + 1, fake.histories); assertEquals(1, fake.writes)
        assertFalse(model.state.value.busy); assertFalse(model.state.value.syncing); assertTrue(own().deleted)
    }

    @Test fun uncommittedFailedEditKeepsProposalThroughGetAndRequiresFreshReviewBeforeAnotherPost() = runTest(dispatcher) {
        open(); fake.commitBeforeFailure = false; fake.writeFailure = ApiFailure(FailureKind.NETWORK)
        val old = begin(); model.updateAuthorBody(old, "Uncommitted proposed text"); model.submitAuthor(old); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        assertEquals("Uncommitted proposed text", model.state.value.authorDialog?.body)
        fake.writeFailure = null; model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertEquals("Original fixture", model.authorCurrentPreview(old))
        assertEquals("Uncommitted proposed text", model.state.value.authorDialog?.body)
        model.submitAuthor(old); assertEquals(1, fake.writes)
        assertTrue(model.reviewAuthorProposal(old)); val fresh = checkNotNull(model.state.value.authorDialog).request
        assertNotSame(old, fresh); model.submitAuthor(old); assertEquals(1, fake.writes)
        model.submitAuthor(fresh); runCurrent()
        assertEquals(2, fake.writes); assertEquals("Uncommitted proposed text", own().body)
        assertNull(model.state.value.authorUnknown); assertNull(model.state.value.authorDialog)
    }

    @Test fun closingUnknownEditorDropsProposalButKeepsIdAndNeverRestoresItFromGet() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.NETWORK)
        val request = begin(); model.updateAuthorBody(request, "Private proposed edit"); model.submitAuthor(request); runCurrent()
        val pending = checkNotNull(model.state.value.authorUnknown)
        model.dismissAuthor(request); assertNull(model.state.value.authorDialog); assertSame(pending, model.state.value.authorUnknown)
        model.checkAuthorHistory(fake.session.value, pending); runCurrent()
        assertNull(model.state.value.authorDialog); assertNull(model.state.value.authorUnknown); assertEquals(1, fake.writes)
    }

    private class Fixture : ConversationOperations, MessageMutationOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 1, false)))
        val rows = mutableMapOf<Long, List<RoomMessage>>()
        var mute: RoomMute? = null
        var writes = 0; var sends = 0; var reads = 0; var histories = 0; var lastBody: String? = null
        var writeFailure: ApiFailure? = null; var historyFailure: ApiFailure? = null; var sendFailure: ApiFailure? = null
        var failGetAfterWrite = false
        var commitBeforeFailure = true
        var gate: CompletableDeferred<Unit>? = null; var cancelWrite = false; var historyFailureAfterWrite: ApiFailure? = null
        var readGate: CompletableDeferred<Unit>? = null
        override suspend fun context(roomId: Long) = ConversationContext(RoomInfo(roomId, "fixture", "Fixture", "", "private", 0, 0, 7,
            "member", false, "none", 0, 0, mute), ChatPolicy(emptySet(), null, DisplayPreferences()))
        /** #447: the model's context reads' freshness (true = a bootstrap), in order. */
        val fresh = mutableListOf<Boolean>()
        override suspend fun context(roomId: Long, fresh: Boolean): ConversationContext { this.fresh += fresh; return context(roomId) }
        override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
            histories++
            historyFailure?.let { throw it }
            val candidates = rows.getOrPut(roomId) { listOf(message(10, roomId), message(11, roomId, sender = 8)) }
                .filter { beforeId == null || it.id < beforeId }
            val selected = candidates.takeLast(limit)
            return MessagePage(selected, selected.firstOrNull()?.id, candidates.size >= limit)
        }
        override suspend fun pings(roomId: Long) = emptyList<RoomPing>()
        override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult {
            sends++; sendFailure?.let { throw it }; return SendResult.Message(message(12, roomId, body = body))
        }
        override suspend fun read(roomId: Long, messageId: Long): Long { reads++; readGate?.await(); return messageId }
        override suspend fun editRoom(expected: SessionState, original: RoomMessage, body: String): RoomMessage = write(original, body, false)
        override suspend fun removeRoom(expected: SessionState, original: RoomMessage, reason: String): RoomMessage = write(original, reason, true)
        override suspend fun deleteRoom(expected: SessionState, original: RoomMessage): RoomMessage = write(original, "", true)
        private suspend fun write(original: RoomMessage, body: String, deleted: Boolean): RoomMessage {
            writes++; lastBody = body; gate?.let { withContext(NonCancellable) { it.await() } }
            if (cancelWrite) throw kotlinx.coroutines.CancellationException("Caller job cancelled") // #428 guard: what a cancelled caller job throws.
            if (!commitBeforeFailure) writeFailure?.let { throw it }
            val result = message(original.id, original.roomId, sender = original.senderId ?: 7, body = body, deleted = deleted, type = original.type)
            rows[original.roomId] = rows[original.roomId].orEmpty().map { if (it.id == result.id) result else it }
            if (failGetAfterWrite) historyFailure = ApiFailure(FailureKind.NETWORK)
            historyFailureAfterWrite?.let { historyFailure = it }
            writeFailure?.let { throw it }
            return result
        }
        override suspend fun editDirect(expected: SessionState, original: DirectMessage, body: String): DirectMessage = error("No DM consumer")
        override suspend fun deleteDirect(expected: SessionState, original: DirectMessage): DirectMessage = error("No DM consumer")
    }
    private class Connection : RealtimeController {
        override val state = MutableStateFlow(RealtimeState(phase = RealtimePhase.LIVE, generation = 1,
            selectedRoomId = 42, presencePhase = PresencePhase.ACTIVE))
        override val events = MutableSharedFlow<RealtimeEvent>()
        override fun selectRoom(roomId: Long?, eligible: Boolean, interacted: Boolean) = Unit
        override fun activity(roomId: Long) = Unit
        override fun reenter(roomId: Long) = Unit
        override fun retry() = Unit
        override fun dismissBroadcast(id: Long) = Unit
    }
    companion object {
        private fun message(id: Long, room: Long = 42, sender: Long = 7, body: String = "Original fixture", deleted: Boolean = false,
            hints: AuthorMessageActions? = AuthorMessageActions(true, true), type: String = "text", quote: MessageReply? = null) = RoomMessage(id, room, sender, "Fixture", type,
            body.takeUnless { deleted }, deleted, "2026-10-22 12:00:00+00", replyTo = quote, authorActions = hints)
    }

    /** #439 (TL): an edit the app refused before any request leaves history current and nothing uncertain. */
    @Test fun issue439AnEditRefusedBeforeAnyRequestLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); val ready = fake.session.value
        val request = begin(); model.updateAuthorBody(request, "Waiting edit"); model.submitAuthor(request)
        fake.session.value = ready.copy(busy = true); advanceTimeBy(30_001); runCurrent()
        assertEquals("session_not_ready", model.state.value.error?.code)
        assertFalse(model.state.value.stale); assertNull("Nothing went out", model.state.value.authorUnknown)
        assertEquals(0, fake.writes)
    }

    /** #426 A (TL): edit-message.php checks CSRF before any work, so csrf_failed is definite: text kept, nothing unknown. */
    @Test fun issue426ACsrfRefusedEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed")
        val request = begin(); model.updateAuthorBody(request, "Refused edit"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertFalse(model.state.value.stale); assertFalse(model.state.value.uncertainSend)
        runCurrent(); assertEquals("Nothing resent", 1, fake.writes)
    }

    /** #426 A (TL): delete-own-message.php checks CSRF before any work too. */
    @Test fun issue426ACsrfRefusedDeleteIsDefinite() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, "csrf_failed")
        val request = begin(AuthorChangeKind.DELETE); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        runCurrent(); assertEquals(1, fake.writes)
    }

    // #428 (TL): the app's own refusal of the write's own request (a flag set since the readiness check) is definite.
    private val localRefusal = ApiFailure(FailureKind.HTTP, code = io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED)

    @Test fun issue428ALocallyRefusedEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); fake.writeFailure = localRefusal
        val request = begin(); model.updateAuthorBody(request, "Refused edit"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertEquals("Its line names why", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_REFRESH_REQUIRED, model.state.value.error?.code)
        assertNull("A local refusal, never a server status", model.state.value.error?.status)
        assertFalse(model.state.value.stale)
        runCurrent(); assertEquals("Nothing resent", 1, fake.writes)
    }

    @Test fun issue428ALocallyRefusedDeleteIsDefinite() = runTest(dispatcher) {
        open(); fake.writeFailure = localRefusal
        val request = begin(AuthorChangeKind.DELETE); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        runCurrent(); assertEquals(1, fake.writes)
    }

    /** #442: the not-ready refusal of the write's own request is definite, like #428's flags. */
    @Test fun issue442ANotReadyEditIsDefiniteAndLeavesHistoryCurrent() = runTest(dispatcher) {
        open(); fake.writeFailure = io.github.thiesi.chitchat.core.session.busyRefusal()
        val request = begin(); model.updateAuthorBody(request, "Refused edit"); model.submitAuthor(request); runCurrent()
        assertNull("Definite: no author uncertainty", model.state.value.authorUnknown)
        assertEquals("The edit dialog keeps its text", "Refused edit", model.state.value.authorDialog?.body)
        assertEquals("Still connecting", io.github.thiesi.chitchat.core.session.LocalRefusal.SESSION_NOT_READY, model.state.value.error?.code)
        assertFalse(model.state.value.stale)
        runCurrent(); assertEquals("Nothing resent", 1, fake.writes)
    }

    @Test fun issue442ANotReadyDeleteIsDefinite() = runTest(dispatcher) {
        open(); fake.writeFailure = io.github.thiesi.chitchat.core.session.busyRefusal()
        val request = begin(AuthorChangeKind.DELETE); model.submitAuthor(request); runCurrent()
        assertNull(model.state.value.authorUnknown); assertFalse(model.state.value.stale)
        assertNotNull("The dialog stays", model.state.value.authorDialog)
        runCurrent(); assertEquals(1, fake.writes)
    }

    /** Guard (#442): a server 403 that isn't csrf or rules, and a dropped connection, stay possibly committed (M5b1). */
    @Test fun issue442AServerForbiddenEditStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.EDIT, ApiFailure(FailureKind.HTTP, 403, null)) }

    @Test fun issue442ANetworkFailedEditStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.EDIT, ApiFailure(FailureKind.NETWORK)) }

    @Test fun issue442AServerForbiddenDeleteStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.DELETE, ApiFailure(FailureKind.HTTP, 403, null)) }

    @Test fun issue442ANetworkFailedDeleteStaysUncertain() = runTest(dispatcher) { uncertainAuthor(AuthorChangeKind.DELETE, ApiFailure(FailureKind.NETWORK)) }

    private fun kotlinx.coroutines.test.TestScope.uncertainAuthor(kind: AuthorChangeKind, failure: ApiFailure) {
        open(); fake.writeFailure = failure
        val request = begin(kind); if (kind == AuthorChangeKind.EDIT) model.updateAuthorBody(request, "Maybe saved")
        model.submitAuthor(request); runCurrent()
        assertNotNull("$kind ${failure.kind} ${failure.status}: may have committed", model.state.value.authorUnknown)
        assertEquals("Never resent", 1, fake.writes)
    }

    /** Guard (#428): a cancelled caller job stays a cancellation: M5b1's uncertainty, no refusal line. */
    @Test fun issue428ACancelledEditJobStaysACancellation() = runTest(dispatcher) { cancelledAuthorJob(AuthorChangeKind.EDIT) }

    @Test fun issue428ACancelledDeleteJobStaysACancellation() = runTest(dispatcher) { cancelledAuthorJob(AuthorChangeKind.DELETE) }

    private fun kotlinx.coroutines.test.TestScope.cancelledAuthorJob(kind: AuthorChangeKind) {
        open(); fake.cancelWrite = true
        val request = begin(kind); if (kind == AuthorChangeKind.EDIT) model.updateAuthorBody(request, "Cancelled")
        model.submitAuthor(request); runCurrent()
        assertNotNull("$kind: may have committed", model.state.value.authorUnknown)
        assertNull("$kind: no refusal line", model.state.value.error)
        assertEquals(1, fake.writes)
    }

    /** #428: a follow-up read's local refusal after an acknowledged write keeps the ordinary path: history is stale. */
    @Test fun issue428AFollowUpReadRefusedLocallyAfterAnAcknowledgedEditMarksHistoryStale() = runTest(dispatcher) {
        open(); val request = begin(); model.updateAuthorBody(request, "Saved edit")
        fake.historyFailureAfterWrite = localRefusal; model.submitAuthor(request); runCurrent()
        assertNull("The edit was acknowledged", model.state.value.authorUnknown)
        assertTrue("History may not show it yet", model.state.value.stale)
        assertEquals(1, fake.writes)
    }

    /** Guard (TL, #426 A): only the exact code is definite; a 403 with no code (a proxy) stays possibly committed. */
    @Test fun aForbiddenEditWithNoCodeStillLeavesAuthorUncertainty() = runTest(dispatcher) {
        open(); fake.writeFailure = ApiFailure(FailureKind.HTTP, 403, null)
        val request = begin(); model.updateAuthorBody(request, "Maybe committed"); model.submitAuthor(request); runCurrent()
        assertNotNull("M5b1: may have committed", model.state.value.authorUnknown)
        assertEquals(1, fake.writes)
    }
}
