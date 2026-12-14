package io.github.thiesi.chitchat.feature.conversation

import io.github.thiesi.chitchat.core.ui.JumpToLatestPill
import io.github.thiesi.chitchat.core.ui.RoomLantern
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.jumpPillSpace
import io.github.thiesi.chitchat.core.ui.StayAtEnd
import io.github.thiesi.chitchat.core.ui.rememberInView
import io.github.thiesi.chitchat.core.ui.UnsureNotice
import androidx.compose.foundation.layout.Box
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.ui.mutationNotice
import io.github.thiesi.chitchat.core.ui.rateFitTimeline
import io.github.thiesi.chitchat.core.ui.rateWaitState
import androidx.compose.ui.focus.onFocusChanged
import io.github.thiesi.chitchat.core.theme.lanternSurfaceBorder

import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind
import io.github.thiesi.chitchat.core.ui.BubbleCaption
import io.github.thiesi.chitchat.core.ui.BubbleKind
import io.github.thiesi.chitchat.core.ui.DaySeparator
import io.github.thiesi.chitchat.core.ui.MessageBubble
import io.github.thiesi.chitchat.core.ui.MessageLine
import io.github.thiesi.chitchat.core.ui.MessageShortcut
import io.github.thiesi.chitchat.core.ui.NewMessagesLine
import io.github.thiesi.chitchat.core.ui.PebbleGutter
import io.github.thiesi.chitchat.core.ui.ReactionChips
import io.github.thiesi.chitchat.core.ui.SenderName
import io.github.thiesi.chitchat.core.ui.TRANSCRIPT_GUTTER_DP
import io.github.thiesi.chitchat.core.ui.TranscriptItem
import io.github.thiesi.chitchat.core.ui.TranscriptPlace
import io.github.thiesi.chitchat.core.ui.transcriptPlaces
import io.github.thiesi.chitchat.core.ui.transcriptSpacing
import io.github.thiesi.chitchat.core.ui.MessageBody
import io.github.thiesi.chitchat.core.ui.MessageMentions
import io.github.thiesi.chitchat.core.ui.messageLinks
import io.github.thiesi.chitchat.core.ui.openMessageLink

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.thiesi.chitchat.core.ui.AttentionBadge
import io.github.thiesi.chitchat.core.ui.MoreIcon
import io.github.thiesi.chitchat.core.ui.detailsStateDescription
import io.github.thiesi.chitchat.core.ui.attentionKind
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.ConversationContext
import io.github.thiesi.chitchat.core.conversation.ComposerReply
import io.github.thiesi.chitchat.core.conversation.isPrivatePingCommand
import io.github.thiesi.chitchat.core.conversation.ComposerIntent
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.conversation.RoomCommand
import io.github.thiesi.chitchat.core.conversation.composerIntent
import io.github.thiesi.chitchat.core.conversation.matchingCommands
import io.github.thiesi.chitchat.core.conversation.roomCommands
import io.github.thiesi.chitchat.feature.direct.DirectCommandStep
import io.github.thiesi.chitchat.feature.direct.DirectCommandViewModel
import io.github.thiesi.chitchat.core.conversation.phpTrim
import io.github.thiesi.chitchat.core.conversation.RoomMessage
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.realtime.PresencePhase
import io.github.thiesi.chitchat.core.media.AttachmentPolicy
import io.github.thiesi.chitchat.core.media.AttachmentPolicyObservation
import io.github.thiesi.chitchat.core.ui.AttachAvailability
import io.github.thiesi.chitchat.core.ui.AttachButton
import io.github.thiesi.chitchat.core.ui.AttachmentCard
import io.github.thiesi.chitchat.core.ui.AttachNotice
import io.github.thiesi.chitchat.core.ui.AttachNotices
import io.github.thiesi.chitchat.core.ui.attachAvailability
import io.github.thiesi.chitchat.core.ui.captionTooLong
import io.github.thiesi.chitchat.core.ui.AttachmentEvidenceRow
import io.github.thiesi.chitchat.core.ui.AttachmentReviewDialog
import io.github.thiesi.chitchat.core.ui.AttachmentReviewPhase
import io.github.thiesi.chitchat.core.realtime.RealtimePhase
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.MessageInput
import io.github.thiesi.chitchat.core.ui.ComposerLayout
import io.github.thiesi.chitchat.core.ui.MessageSendButton
import io.github.thiesi.chitchat.core.ui.MessageActions
import io.github.thiesi.chitchat.core.ui.MessageActionSelection
import io.github.thiesi.chitchat.core.ui.ComposerReplyControl
import io.github.thiesi.chitchat.core.ui.ComposerReplyOptions
import io.github.thiesi.chitchat.core.ui.copyMessage
import io.github.thiesi.chitchat.core.ui.messageExcerpt
import io.github.thiesi.chitchat.core.typing.TypingTarget
import io.github.thiesi.chitchat.core.typing.hasTypingContent
import io.github.thiesi.chitchat.feature.realtime.TypingStatus
import io.github.thiesi.chitchat.feature.account.IgnorePersonViewModel
import io.github.thiesi.chitchat.feature.account.IgnorePersonDialog
import io.github.thiesi.chitchat.core.ui.canAcknowledgeVisibleRead
import io.github.thiesi.chitchat.core.ui.isReadEdgeVisible
import io.github.thiesi.chitchat.core.targets.MessageTarget
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.feature.targets.ReplyPreview
import io.github.thiesi.chitchat.feature.targets.RequestedMessageMarker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import io.github.thiesi.chitchat.feature.completion.*

@Composable
fun ConversationScreen(model: ConversationViewModel, roomId: Long, onRefreshSession: () -> Unit,
    ignores: IgnorePersonViewModel? = null, targets: MessageTargetViewModel? = null, obscured: Boolean = false,
    onStopped: ((owner: Any) -> Unit)? = null, onProfile: ((Long) -> Boolean)? = null,
    completion: CompletionViewModel? = null, completionEntryId: String = "",
    images: io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel? = null,
    /** Identity only: this nav entry is still the current one (a departure closes its viewer, F4). */
    isEntryCurrent: () -> Boolean = { true },
    /** A guest's way to an account, offered where guests can only read. */
    onJoin: (() -> Unit)? = null,
    /** Manage room, offered in Details to whoever may. */
    onManage: (() -> Unit)? = null,
    /** `/topic` (room-commands.md): the room's settings with this info line filled in. */
    onTopic: ((String) -> Unit)? = null,
    /** `/dm`: finds the person; [onDirect] then opens their conversation, or refuses because something unsent is there. */
    directCommands: DirectCommandViewModel? = null, onDirect: ((MessagePerson, String) -> Boolean)? = null,
    /** Search in this room, offered in Details. */
    onSearch: (() -> Unit)? = null,
    isCurrentEntry: () -> Boolean = { true }) {
    val session by model.session.collectAsStateWithLifecycle()
    val displayedSession = session
    key(roomId, session.server, session.generation, session.user?.id, session.user?.sessionVersion) {
        LaunchedEffect(roomId) { model.open(roomId, expected = displayedSession) }
        ConversationContent(model, roomId, onRefreshSession, ignores, targets, obscured, onStopped, onProfile, completion, completionEntryId, isCurrentEntry, images, isEntryCurrent, onJoin, onManage,
            onTopic, directCommands, onDirect, onSearch)
    }
}

@Composable
private fun ConversationContent(model: ConversationViewModel, roomId: Long, onRefreshSession: () -> Unit,
    ignores: IgnorePersonViewModel?, targets: MessageTargetViewModel?, obscured: Boolean,
    onStopped: ((owner: Any) -> Unit)?, onProfile: ((Long) -> Boolean)?, completion: CompletionViewModel?, completionEntryId: String,
    isCurrentEntry: () -> Boolean, images: io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel?, isEntryCurrent: () -> Boolean,
    onJoin: (() -> Unit)?, onManage: (() -> Unit)?, onTopic: ((String) -> Unit)?, directCommands: DirectCommandViewModel?,
    onDirect: ((MessagePerson, String) -> Boolean)?, onSearch: (() -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    val session by model.session.collectAsStateWithLifecycle()
    val displayedSession = session // Freeze callback origin; delegated Flow values can change before recomposition.
    if (!model.belongsTo(displayedSession)) return // No old-account frame while collectors catch up.
    val focus = LocalFocusManager.current
    val savedDrafts by model.drafts.collectAsStateWithLifecycle()
    val draftCount = savedDrafts.values.count { it.matches(displayedSession) }
    val ignoreState = ignores?.state?.collectAsStateWithLifecycle()?.value
    val personDialog = ignoreState?.target?.let { it.roomId == roomId && it.matches(session) } == true
    val ignoredIds = session.chatPolicy?.ignoredUserIds ?: state.context?.policy?.ignoredUserIds.orEmpty()
    val activity = LocalActivity.current
    val connection = model.realtime?.state?.collectAsStateWithLifecycle()?.value
    val presenceHere = connection?.takeIf { it.generation == session.generation && it.selectedRoomId == roomId }
    val activePresence = model.realtime == null || presenceHere?.presencePhase in setOf(PresencePhase.ACTIVE, PresencePhase.WARNING)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val window = LocalWindowInfo.current
    var pingsOpen by remember { mutableStateOf(false) }
    val pingsVisible = pingsOpen || state.pingSelection != null
    var detailsOpen by remember { mutableStateOf(false) }
    var completionDetailsToken by remember { mutableStateOf<Any?>(null) }
    var actions by remember { mutableStateOf<MessageActionSelection?>(null) }
    var replyOptions by remember { mutableStateOf<ComposerReply?>(null) }
    var focusReply by remember { mutableStateOf<ComposerReply?>(null) }
    val composerFocus = remember { FocusRequester() }
    val androidContext = LocalContext.current
    val attach = remember { RoomAttachmentControls() }
    // The full-screen viewer is a modal too: no read proof and no typing while it's open (TL, F4).
    val viewerEntry = images?.viewer?.state?.collectAsStateWithLifecycle()?.value?.entry
    val viewerOpen = viewerEntry != null && viewerEntry == completionEntryId
    // Reporting R2: this room's own report (its form or follow-up sheet) is a modal too: no read proof, no typing.
    val reportOrigin = io.github.thiesi.chitchat.feature.reports.ReportOrigin.Room(roomId)
    val reportModal = io.github.thiesi.chitchat.feature.reports.reportModalOpen(reportOrigin)
    val reports = io.github.thiesi.chitchat.feature.reports.LocalReports.current
    // The request behind a tap in the actions' reaction row: its picker stays away while that one change is on its way.
    var quickReaction by remember { mutableStateOf<RoomReactionRequest?>(null) }
    // Only for that change: what follows in the picker (checking the history, a fresh choice) is the picker's own.
    LaunchedEffect(quickReaction) { if (quickReaction != null) { model.state.first { !it.busy }; quickReaction = null } }
    var helpOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val composerDialog = reportModal || helpOpen || actions != null || replyOptions != null || state.authorDialog != null || state.reactionDialog != null ||
        attach.modalOpen || state.attachmentReview != null || viewerOpen ||
        io.github.thiesi.chitchat.core.ui.LocalFileTransfers.current?.dialogOpen == true
    fun paneInteractive() = isCurrentEntry() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !obscured &&
        !pingsOpen && model.state.value.pingSelection == null && !detailsOpen &&
        ignores?.state?.value?.target == null && !model.state.value.draftsOpen
    fun interactive() = paneInteractive() && model.state.value.authorDialog == null && model.state.value.reactionDialog == null
    fun openActions(message: RoomMessage) {
        if (interactive() && actions == null && replyOptions == null && model.canUseMessage(displayedSession, roomId, message)) {
            focus.clearFocus(); actions = MessageActionSelection(message.id)
        }
    }
    fun openReactions(message: RoomMessage) {
        if (interactive() && actions == null && replyOptions == null && model.beginReactions(displayedSession, roomId, message))
            focus.clearFocus()
    }
    /** The guards of the pebble, its accessibility action and View profile in the message actions (M5f2). */
    fun openProfile(message: RoomMessage) {
        val current = model.state.value
        val sender = message.senderId ?: return
        if (onProfile != null && interactive() && actions == null && replyOptions == null && model.belongsTo(displayedSession) &&
            current.roomId == roomId && !current.busy && !current.reading && !current.stale &&
            current.messages.any { it === message } && onProfile(sender)) focus.clearFocus()
    }
    /** Someone from the list of who's here; the list and the sheet under it are already closing. */
    fun openPerson(id: Long) {
        if (onProfile != null && interactive() && !helpOpen && actions == null && replyOptions == null &&
            model.belongsTo(displayedSession) && onProfile(id)) focus.clearFocus()
    }
    fun canIgnore(message: RoomMessage) = ignores != null && message.senderId != null &&
        message.senderId != displayedSession.user?.id
    fun openIgnore(message: RoomMessage) {
        val sender = message.senderId ?: return
        if (canIgnore(message) && !model.state.value.busy && !session.busy && interactive() && actions == null && replyOptions == null) ignores?.open(displayedSession, roomId, sender, message.username)
    }
    val selectedReply = state.composerReply
    val replyIsPing = selectedReply != null && isPrivatePingCommand(state.draft)
    val original = selectedReply?.let { choice -> state.messages.firstOrNull { it.id == choice.messageId } }
    val replyHidden = original?.let { it.senderId in ignoredIds && it.id !in state.revealed } == true
    val replyTitle = if (replyIsPing) stringResource(R.string.composer_reply_ping_title)
        else if (original != null && !original.deleted && !replyHidden)
        stringResource(R.string.composer_reply_author, original.username ?: stringResource(R.string.conversation_unknown_user))
        else stringResource(R.string.composer_reply_id, selectedReply?.messageId ?: 0)
    val replyPreview = when {
        replyIsPing -> stringResource(R.string.composer_reply_ping_ignored)
        replyHidden -> stringResource(R.string.composer_reply_ignored)
        original?.deleted == true -> stringResource(R.string.conversation_deleted)
        original == null -> stringResource(R.string.composer_reply_not_visible)
        else -> messageExcerpt(original.body.orEmpty())
    }
    fun showReplyOptions(choice: ComposerReply) {
        if (interactive() && actions == null && replyOptions == null && model.state.value.composerReply === choice) {
            focus.clearFocus(); replyOptions = choice
        }
    }
    LaunchedEffect(state.composerReply, obscured, lifecycleState) {
        if (replyOptions != null && replyOptions !== state.composerReply) replyOptions = null
        if (obscured || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            actions = null; replyOptions = null; focusReply = null
        }
    }
    LaunchedEffect(focusReply, window.isWindowFocused, lifecycleState, obscured) {
        val pending = focusReply
        if (pending != null && window.isWindowFocused) {
            focusReply = null
            if (interactive() && actions == null && replyOptions == null && model.state.value.composerReply === pending && model.canSend())
                composerFocus.requestFocus()
        }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val timeline = rememberLazyListState()
    val placementAnchor = state.anchor
    val placementMessages = state.messages
    var placedAnchor by remember { mutableStateOf<TimelineAnchor?>(null) }
    val paneOwner = remember { Any() } // This screen instance; a late stop can't leave a newer screen's pane.
    val received = io.github.thiesi.chitchat.core.ui.rememberReceivedImages(images, paneOwner, completionEntryId, timeline, "message:", isEntryCurrent)
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.foreground(paneOwner) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) {
        if (onStopped == null) model.background() else onStopped(paneOwner)
        directCommands?.clear()
        ignores?.leaveRoom(session, roomId)
    } }
    LaunchedEffect(session.retryAtMillis, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { now = System.currentTimeMillis(); if (now < session.retryAtMillis) delay(1000) }
            while (now < session.retryAtMillis)
        }
    }
    LaunchedEffect(state.scrollRequest) {
        if (state.scrollRequest > 0 && state.messages.isNotEmpty()) {
            // A real end item lets LazyColumn measure/clamp the bottom, including a newest
            // message taller than the viewport. Do not calculate overflow from old layoutInfo.
            timeline.scrollToItem(state.messages.size + 1)
        }
    }
    LaunchedEffect(placementAnchor) {
        try {
            placementAnchor?.let { anchor ->
                val index = placementMessages.indexOfFirst { it.id == anchor.id }
                if (index >= 0) timeline.scrollToItem(index + 1, anchor.offset)
            }
        } finally {
            // A user gesture may cancel placement. Publish that actual viewport instead of
            // replaying the scroll; a superseding anchor has a different revision.
            placedAnchor = placementAnchor
        }
    }
    LaunchedEffect(state.messages, state.busy, state.stale, state.latestWindow, placementAnchor, pingsVisible, detailsOpen, personDialog, state.draftsOpen, composerDialog, obscured, lifecycle,
        connection?.presencePhase, connection?.selectedRoomId, lifecycleState) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                val visible = timeline.layoutInfo.visibleItemsInfo
                val first = visible.firstOrNull { (it.key as? String)?.startsWith("message:") == true }
                val anchor = first?.let { TimelineAnchor((it.key as String).substringAfter(':').toLong(), -it.offset) }
                val newest = state.messages.lastOrNull()?.id
                val last = visible.firstOrNull { it.key == "message:$newest" }
                val edgeVisible = last != null && isReadEdgeVisible(last.offset, last.size,
                    timeline.layoutInfo.viewportStartOffset, timeline.layoutInfo.viewportEndOffset)
                val readable = canAcknowledgeVisibleRead(lifecycleState, window.isWindowFocused,
                    !pingsVisible && !detailsOpen && !personDialog && !state.draftsOpen && !composerDialog && !obscured)
                Triple(placementAnchor, placementAnchor == null || placedAnchor == placementAnchor,
                    Triple(anchor, if (edgeVisible && readable) newest else null, !timeline.canScrollForward && readable))
            }.collect { (requested, positioned, observed) ->
                val current = model.state.value
                // Initial layout is not the requested position. A retiring pane or old anchor
                // sample must not overwrite the successor's position or publish read proof.
                if (positioned && isCurrentEntry() && model.belongsTo(displayedSession) &&
                    current.roomId == roomId && current.anchor == requested) {
                    val (anchor, newest, edge) = observed
                    model.viewport(anchor, newest, edge)
                }
            }
        }
    }
    val ready = !session.busy && !session.refreshRequired && !session.storageWarning && now >= session.retryAtMillis
    val attachPolicy = session.attachmentPolicy
    val attachAvailable = attachAvailability(attachPolicy)
    // #496: only while this account may upload; a file already attached keeps its card (Send, Remove).
    val attachVisible = session.user?.guest == false && session.uploadsAllowed == true && attachPolicy != AttachmentPolicy.Unavailable &&
        state.context?.let { it.room.isMember && it.mute == null } == true
    // The drafts flow is the recomposition signal; the VM's actual-entry query is the authority.
    val attachment = savedDrafts[roomId]?.attachment?.let { model.visibleAttachment(displayedSession, roomId, isCurrentEntry) }
    val longCaption = attachment != null && captionTooLong(state.draft)
    val attachmentFacts = attachment?.let { it.cardFacts(model.attachmentPolicyObservation(displayedSession, roomId, it, isCurrentEntry), longCaption) }
    LaunchedEffect(attachAvailable) {
        if (attachAvailable == AttachAvailability.AVAILABLE) { attach.invalidChecked = false
            if (attach.notice?.outcome != true) attach.notice = null }
    }
    val attachSettled = lifecycleState.isAtLeast(Lifecycle.State.STARTED) && model.canBeginAttachment()
    // Display gate only; sendAttachment rechecks the original entry, slot, READY bytes and policy.
    val attachmentSendable = attachment?.phase == RoomAttachmentPhase.READY && !longCaption && ready && attachSettled &&
        attachmentFacts?.observation.let { it == AttachmentPolicyObservation.Unadvertised || it == AttachmentPolicyObservation.WithinAdvertisedFacts }
    // A confirmed upload adopts its canonical row only through a fresh actual entry; never a resend.
    LaunchedEffect(attachment, attachSettled, state.busy) {
        val confirmed = attachment?.takeIf { it.phase == RoomAttachmentPhase.CONFIRMED } ?: return@LaunchedEffect
        if (lifecycleState.isAtLeast(Lifecycle.State.STARTED) && !state.busy)
            model.adoptConfirmedAttachment(displayedSession, roomId, confirmed, isCurrentEntry)
    }
    val attachCannotWait = !attachVisible || attachAvailable != AttachAvailability.AVAILABLE || state.uncertainSend ||
        presenceHere?.presencePhase in setOf(PresencePhase.EXPIRED, PresencePhase.ERROR)
    RoomAttachmentHost(attach, model, displayedSession, roomId, completionEntryId, isCurrentEntry,
        interactive = { interactive() && actions == null && replyOptions == null }, settled = attachSettled, waitingCanEnd = attachCannotWait)
    io.github.thiesi.chitchat.feature.share.SharedContentHost(io.github.thiesi.chitchat.core.share.ShareTarget.Room(roomId), attach,
        draftState = state, entered = state.roomId == roomId && (state.context != null || (state.error != null && !state.busy))) { text ->
        isCurrentEntry() && model.updateDraft(displayedSession, roomId, io.github.thiesi.chitchat.core.share.draftWithShared(model.state.value.draft, text))
    }
    fun onAttach() {
        if (!interactive() || actions != null || replyOptions != null) return
        when (attachAvailable) {
            AttachAvailability.SERVER_OFF -> attach.notice = AttachNotice.SERVER_OFF
            AttachAvailability.SETTINGS_UNREADABLE -> attach.notice = AttachNotice.SETTINGS_UNREADABLE
            AttachAvailability.AVAILABLE -> {
                if (!model.canBeginAttachment()) return
                val current = model.visibleAttachment(displayedSession, roomId, isCurrentEntry)
                focus.clearFocus()
                attach.notice = null
                if (current == null) { attach.sheetOriginal = null; attach.sheet = true }
                else if (current.removable()) attach.replacing = current
            }
        }
    }
    val attachmentCard: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { cardLimit -> attachmentFacts?.let { facts ->
        val original = attachment
        // An upload itself sets sending; its Cancel must stay usable while the body is still being written.
        AttachmentCard(facts, enabled = !obscured && !composerDialog && (!state.sending || original.phase == RoomAttachmentPhase.UPLOADING),
            onRemove = original.takeIf { it.removable() }?.let { { if (interactive() && actions == null && replyOptions == null)
                model.removeAttachment(displayedSession, roomId, it, isCurrentEntry) } },
            onSendAnyway = original.takeIf { it.phase == RoomAttachmentPhase.PRIVACY_CHOICE }?.let { { if (interactive() &&
                actions == null && replyOptions == null) model.prepareOriginalPhoto(displayedSession, roomId, it, isCurrentEntry) } },
            // #442 (f): a local refusal of the upload reads as the text send's does on this screen (refreshShown, PL).
            localRefusalText = { conversationError(it) },
            modifier = Modifier.padding(horizontal = 16.dp),
            unknownActions = original.takeIf { it.phase == RoomAttachmentPhase.UNKNOWN }?.let { unknown -> {
                TextButton(onClick = { if (interactive() && actions == null && replyOptions == null)
                    model.checkAttachmentHistory(displayedSession, roomId, completionEntryId, unknown, isCurrentEntry) },
                    enabled = ready && !state.busy && !state.reading && !obscured && state.attachmentReview == null,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("attachment_card_check_history")) {
                    Text(stringResource(R.string.attach_check_history))
                }
            } },
            onCancel = original.takeIf { it.phase == RoomAttachmentPhase.UPLOADING && it.transfer?.fullBodyReported != true }?.let { {
                if (isCurrentEntry() && !obscured) model.cancelAttachmentUpload(displayedSession, roomId, it, isCurrentEntry) } }, maxHeight = cardLimit)
    } }
    val attachNotices: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { noticeLimit ->
        AttachNotices(attach, displayedSession, persisting = attach.invalidChecked && !session.busy &&
            attachPolicy == AttachmentPolicy.Invalid, canCheckAgain = !session.busy && now >= session.retryAtMillis,
            onCheckAgain = { if (isCurrentEntry()) onRefreshSession() }, maxHeight = noticeLimit)
    }
    // #323b refinement: the short wait line shows when the full one doesn't fit; Details then shows the full line first.
    val rateFit = remember { io.github.thiesi.chitchat.core.ui.RateLineFit() }
    // PL rulings (b) and its amendment: each send refused for its rate wait, first or repeat, hides the soft keyboard at
    // most once, and only if that notice's form in the current window, decided after the refusal (post-layout), is
    // HIDDEN: a plain hide answering the tap; focus, draft, caret and reply stay, and the line then shows by the rule.
    // One pending flag per refusal event (sendLimitRefusals), consumed at the first settled decision; only a refusal ever
    // hides, so a field tap bringing the keyboard back just hides the line behind the dot. Guards: the notice is still
    // current, the composer still has focus, no dialog is open. A restored count (configuration change, re-entry) is
    // only seen, never acted on. No polling, no timer.
    val rateKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var rateComposerFocused by remember { mutableStateOf(false) }
    var rateRefusalsSeen by remember { androidx.compose.runtime.mutableIntStateOf(state.sendLimitRefusals) }
    var rateHidePending by remember { mutableStateOf(false) }
    LaunchedEffect(state.sendLimitRefusals, rateFit.settled, rateFit.form, state.sendLimit) {
        if (state.sendLimitRefusals != rateRefusalsSeen) { rateRefusalsSeen = state.sendLimitRefusals; rateHidePending = true }
        if (state.sendLimit == null) rateHidePending = false
        if (rateHidePending && rateFit.settled) {
            rateHidePending = false
            if (rateFit.hidden && rateComposerFocused && !composerDialog && !detailsOpen && !obscured) rateKeyboard?.hide()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
    val compact = maxHeight < 240.dp
    // The timeline's measured height, for the wait line's fit decision (it excludes the composer and every other block).
    // The fit decision's window: width, the height above the keyboard, font scale, and the reply chip's and the attachment
    // card's or notices' presence (layout, never draft content).
    val rateBoxWidth = maxWidth
    val rateWindow = listOf(maxWidth, maxHeight, androidx.compose.ui.platform.LocalDensity.current.fontScale,
        selectedReply != null, attachment != null || attach.notice != null || attach.picked != null)
    val replyInline = compact
    val replyControl: @Composable (Boolean) -> Unit = { inline -> selectedReply?.let { choice ->
        ComposerReplyControl(inline, replyTitle, replyPreview, !state.sending && !obscured,
            onOptions = { showReplyOptions(choice) }, onCancel = {
                if (interactive() && actions == null && replyOptions == null) model.cancelReply(displayedSession, roomId, choice)
            }, warning = replyIsPing)
    } }
    val headerLimit = maxHeight * 0.3f
    // #364 (review of 7a2743a, TL): the header's raw content height, from its own layout. It's measured unbounded inside
    // the header's scroll, so it depends only on the content, the width and the font, never on the height or the keyboard:
    // a keyboard-only window change leaves it valid, and a width or font change fires its onSizeChanged in the same layout
    // pass that re-tags the timeline. A decision waits for the timeline's tag, so computing the natural height and the
    // allowance here, in this composition, for this window, never reads a stale value.
    // -1 is "not measured yet"; 0 is an empty header, the usual case, which has nothing to give.
    var headerContent by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    val headerLimitPx = with(androidx.compose.ui.platform.LocalDensity.current) { headerLimit.roundToPx() }
    val headerFloorPx = with(androidx.compose.ui.platform.LocalDensity.current) { io.github.thiesi.chitchat.core.ui.RateHeaderYieldFloor.roundToPx() }
    val headerNatural = if (headerContent > 0) minOf(headerContent, headerLimitPx) else 0
    val headerAllowance: Pair<Any, Int> = if (compact) rateWindow to 0
        else if (headerContent >= 0) rateWindow to (headerNatural - headerFloorPx).coerceAtLeast(0) else (Unit to 0)
    val composerLimit = (maxHeight * 0.45f).coerceAtLeast(64.dp)
    val inlineCompletion=maxHeight>=360.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale<=1.3f && selectedReply==null
    val detailsSource = completionDetailsToken
    fun completionAllowed(): Boolean {
        val current=model.state.value; val owner=model.session.value
        return isCurrentEntry() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            (window.isWindowFocused || detailsOpen && detailsSource!=null && completionDetailsToken===detailsSource) &&
            !obscured && !pingsOpen && current.pingSelection==null && !current.draftsOpen && ignores?.state?.value?.target==null &&
            actions==null && replyOptions==null && model.belongsTo(displayedSession) && current.roomId==roomId &&
            current.loaded && !current.busy && !current.stale && !current.sending && current.authorDialog==null &&
            !current.authorWriting && current.reactionDialog==null && !current.reactionWriting && model.canEditDraft() &&
            !owner.busy && !owner.refreshRequired && !owner.storageWarning && System.currentTimeMillis()>=owner.retryAtMillis
    }
    val completionComposer=rememberComposerCompletion(completion,displayedSession,CompletionTarget.Room(roomId),completionEntryId,state.draft,
        currentBody={ model.state.value.takeIf { model.belongsTo(displayedSession) && it.roomId==roomId }?.draft },
        canEdit={ fromDetails -> if (fromDetails) completionAllowed() && detailsOpen && detailsSource!=null && completionDetailsToken===detailsSource
            else interactive() && actions==null && replyOptions==null }, canOffer=::completionAllowed,
        write={ model.updateDraft(displayedSession,roomId,it) },
        onTextChanged={ if (model.state.value.pingSelection==null)
            model.typing?.input(displayedSession,TypingTarget.Room(roomId),hasTypingContent(it)) },
        localNames={ model.state.value.messages.asReversed().filter { it.senderId!=displayedSession.user?.id }.mapNotNull { it.username } +
            model.realtime?.state?.value?.takeIf { it.generation==displayedSession.generation && it.selectedRoomId==roomId }
                ?.users.orEmpty().filter { it.id!=displayedSession.user?.id }.map { it.username } },inlineChoices=inlineCompletion && !detailsOpen)
    // Room commands (room-commands.md). Only /me, /ping and /shrug are messages; the others never reach the room.
    val commands = roomCommands(guest = session.user?.guest == true,
        topic = onTopic != null && state.context?.room?.let { io.github.thiesi.chitchat.core.rooms.canManageRoom(session.user, it) } == true,
        direct = directCommands != null && onDirect != null)
    val directCommand = directCommands?.state?.collectAsStateWithLifecycle()?.value?.takeIf { it.roomId == roomId && it.draft == state.draft }
    fun openHelp() { if (interactive()) { focus.clearFocus(); helpOpen = true } }
    fun submit() {
        val draft = model.state.value.draft
        // While offline the draft can wait to be sent; what isn't a message never waits.
        when (val intent = composerIntent(draft, commands)) {
            is ComposerIntent.Message -> model.send(displayedSession, roomId)
            ComposerIntent.Help -> if (model.updateDraft(displayedSession, roomId, "")) openHelp()
            is ComposerIntent.Topic -> if (model.updateDraft(displayedSession, roomId, "")) { focus.clearFocus(); onTopic?.invoke(intent.text) }
            is ComposerIntent.Direct -> directCommands?.run(displayedSession, roomId, draft, intent.name, intent.message)
            is ComposerIntent.Refused -> model.refuseCommand(displayedSession, roomId, intent.code)
        }
    }
    LaunchedEffect(state.draft) { directCommands?.edited(roomId, state.draft) }
    LaunchedEffect(directCommand) {
        val found = directCommand?.takeIf { it.step == DirectCommandStep.FOUND } ?: return@LaunchedEffect
        val person = found.person ?: return@LaunchedEffect
        if (!interactive() || composerDialog) directCommands?.clear()
        else if (onDirect?.invoke(person, found.message) == true) { directCommands?.clear(); model.updateDraft(displayedSession, roomId, "") }
        else directCommands?.unsent(found)
    }
    val header: @Composable (Boolean,() -> Unit) -> Unit = { inDetails,close ->
            if (inDetails && compact) { attachNotices(androidx.compose.ui.unit.Dp.Infinity); attachmentCard(androidx.compose.ui.unit.Dp.Infinity) }
            if (inDetails && completionComposer.choice!=null) {
                Text(stringResource(R.string.completion_title))
                CompletionSuggestions(completionComposer,fromDetails=true,onAccepted=close)
            }
            // The name and who's here stand in the top bar. Only what needs attention stands above the messages; Details has it all.
            // Live updates need no line: the status slot speaks only when something is wrong (S1b).
            if (inDetails && model.realtime == null) Text(stringResource(R.string.conversation_manual), style = MaterialTheme.typography.bodySmall)
            if (!inDetails && model.realtime != null && state.loaded && presenceHere?.presencePhase == PresencePhase.WARNING) RoomPresencePanel(
                presenceHere, state.context?.let(model::presenceEligible) == true,
                canEnter = ready && !state.busy && !state.stale, people = false, enter = { close(); model.enterRoom() })
            if (state.anchorUnavailable && state.messages.isNotEmpty()) Text(stringResource(R.string.conversation_anchor_unavailable))
            if (state.draftLimit || !model.canEditDraft()) Text(stringResource(R.string.room_draft_limit))
            if (state.authorLimit || model.authorCapacityFull()) Text(stringResource(R.string.author_limit))
            state.authorUnknown?.let { pending -> UnsureNotice(stringResource(R.string.author_unconfirmed),
                stringResource(R.string.unsure_check_first), plain = inDetails) {
                if (state.authorDialog == null) TextButton(onClick = { close(); if (interactive()) model.checkAuthorHistory(displayedSession, pending) },
                    enabled = ready && !state.busy && !state.reading, modifier = Modifier.testTag("author_check_history")) {
                    Text(stringResource(R.string.author_check_history))
                }
            } }
            if (state.reactionLimit || model.reactionCapacityFull()) Text(stringResource(R.string.reaction_limit))
            state.reactionUnknown?.let { pending -> UnsureNotice(stringResource(R.string.reaction_unconfirmed),
                stringResource(R.string.unsure_check_first), plain = inDetails) {
                if (state.reactionDialog == null) TextButton(onClick = { close(); if (interactive()) model.checkReactionHistory(displayedSession, pending) },
                    enabled = ready && !state.busy && !state.reading, modifier = Modifier.testTag("reaction_check_history")) {
                    Text(stringResource(R.string.reaction_check_history))
                }
            } }
            state.error?.let { InlineError(conversationError(it)) }
            state.syncError?.let {
                InlineError(if (it.code == "history_range_unavailable") stringResource(R.string.conversation_range_unavailable)
                    else conversationError(it))
                TextButton(onClick = { close(); model.latest() }, enabled = ready && !state.busy) { Text(stringResource(R.string.conversation_latest)) }
            }
            state.readError?.let {
                Text(stringResource(R.string.conversation_read_failed))
                TextButton(onClick = { close(); model.retryRead() }, enabled = ready && !state.busy && state.latestWindow) { Text(stringResource(R.string.conversation_retry_read)) }
            }
            state.validation?.let { InlineError(validationMessage(it)) }
            directCommand?.let { command -> when (command.step) {
                DirectCommandStep.LOOKING -> Text(stringResource(R.string.command_direct_looking, command.name), Modifier.testTag("command_direct_looking"))
                DirectCommandStep.NOBODY -> InlineError(stringResource(R.string.command_direct_nobody, command.name))
                DirectCommandStep.UNSENT -> InlineError(stringResource(R.string.command_direct_unsent, command.person?.username ?: command.name))
                DirectCommandStep.FAILED -> command.failure?.let { InlineError(conversationError(it)) }
                DirectCommandStep.FOUND -> Unit
            } }
            state.notice?.let { notice -> Text(stringResource(when (notice) {
                "ping_sent" -> R.string.conversation_ping_sent; "sent" -> R.string.conversation_sent
                "window" -> R.string.conversation_window; "duplicate_risk" -> R.string.conversation_duplicate_choice
                "latest_reset" -> R.string.conversation_latest_reset
                "author_edited" -> R.string.author_edited; "author_deleted" -> R.string.author_deleted
                "author_removed" -> R.string.remove_message_done
                "author_checked" -> R.string.author_checked
                "reaction_changed" -> R.string.reaction_changed; "reaction_checked" -> R.string.reaction_checked
                else -> R.string.conversation_cancelled
            }), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (state.uncertainSend) UnsureNotice(stringResource(R.string.conversation_uncertain),
                stringResource(if (state.reconciledAfterUncertain) R.string.send_unsure_checked else R.string.send_unsure_check), plain = inDetails) {
                // The explicit history check the duplicate-risk choice needs. Neither button sends anything.
                if (!state.reconciledAfterUncertain) TextButton(onClick = { close(); model.refresh() }, enabled = ready && !state.busy,
                    modifier = Modifier.testTag("send_check_history")) { Text(stringResource(R.string.conversation_check_history)) }
                else TextButton(onClick = { close(); model.acknowledgeDuplicateRisk() }, enabled = !state.busy) {
                    Text(stringResource(R.string.conversation_allow_resend))
                }
            }
            state.context?.let { context ->
                when {
                    context.mute != null -> Text(stringResource(R.string.conversation_muted, context.mute!!.reason,
                        context.mute!!.expiresAt?.let { displayTime(it, context) } ?: stringResource(R.string.conversation_indefinite)))
                    !context.room.isMember -> Text(stringResource(R.string.conversation_membership))
                }
                if (model.realtime != null && model.presenceEligible(context) && !activePresence &&
                    (inDetails || state.loaded && presenceHere?.presencePhase != PresencePhase.CONNECTING)) {
                    if (!inDetails) Text(stringResource(presenceStatus(true, presenceHere?.presencePhase ?: PresencePhase.NONE)),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = { close(); model.enterRoom() }, enabled = ready && state.loaded && !state.busy && !state.stale &&
                        presenceHere?.presencePhase != PresencePhase.CONNECTING) {
                        Text(stringResource(if (presenceHere?.presencePhase == PresencePhase.CONNECTING)
                            R.string.presence_entering else R.string.presence_enter))
                    }
                }
            }
            if (!inDetails && state.loaded && (state.stale || state.error != null)) TextButton(onClick = model::refresh, enabled = ready && !state.busy) {
                Text(stringResource(R.string.conversation_refresh))
            }
    }
    io.github.thiesi.chitchat.feature.status.ReportScreenStatus(syncing = state.syncing, stale = state.stale && state.loaded)
    io.github.thiesi.chitchat.core.ui.ReportConversationBar(completionEntryId,
        name = state.context?.room?.takeIf { it.id == roomId && state.roomId == roomId && model.belongsTo(displayedSession) }?.name,
        subtitle = roomBarSubtitle(connection?.takeIf { it.generation == session.generation }, presenceHere).takeIf { state.loaded },
        identity = roomId, room = true,
        // The glow says "other people are here now", so it needs the same current presence as the number beside it.
        lively = presenceHere != null && presenceHere.phase != RealtimePhase.OFFLINE && !presenceHere.presenceStale && activePresence &&
            presenceHere.users.size > 1,
        onDetails = { completionDetailsToken = Any(); detailsOpen = true })
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // #364 (PL, TL): with the keyboard down, the header yields the wait line's shortfall (composer, line, header,
        // timeline); its natural height is measured while nothing is yielded. No motion, no announcement of its own.
        if (!compact) io.github.thiesi.chitchat.core.ui.BoundedHeader(
            io.github.thiesi.chitchat.core.ui.rateHeaderCap(rateFit, headerLimit, headerNatural),
            Modifier.onSizeChanged { size ->
                rateFit.headerGiven = if (rateFit.headerYield > 0) (headerNatural - size.height).coerceAtLeast(0) else 0
            },
            // The header's natural height (its content, or its limit when the content overflows), tagged with the
            // window of this layout pass: known without restoring its cap (no visible jump, PL; TL's tag).
            onContentHeight = { content -> headerContent = content }) {
            header(false) {}
        }
        // F5b: Save, Share and Open's notice in the conversation's stack (PL).
        io.github.thiesi.chitchat.core.ui.TransferNotice(Modifier.padding(horizontal = 16.dp))
        // Reporting R2: this room's report lines (PL).
        io.github.thiesi.chitchat.feature.reports.ReportNotices(reportOrigin, io.github.thiesi.chitchat.feature.reports.ReportPlace.Room(state.context?.room?.name), Modifier.padding(horizontal = 16.dp))
        val rateLimit = state.sendLimit
        val ratePing = rateLimit?.budget == io.github.thiesi.chitchat.core.session.RateBudget.ROOM_PING
        // #323b3 (PL): the @room/@here line names the way out (send without it now); its own short form.
        val rateBroadcast = rateLimit?.budget == io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION
        val rateKnown = if (ratePing) R.string.rate_wait_pings else if (rateBroadcast) R.string.rate_wait_broadcast else R.string.rate_wait_messages
        val rateUnknown = if (ratePing) R.string.rate_wait_pings_unknown
            else if (rateBroadcast) R.string.rate_wait_broadcast_unknown else R.string.rate_wait_messages_unknown
        // #323b (PL, TL): the timeline's block holds the typing line and the persistent wait line with their own top
        // spacing, so the always-present (zero-height when empty) wait line adds no gap; spacing is unchanged otherwise.
        // At least 1dp (TL, run 45244641951): squeezed to 0, the hidden 1dp strip had zero size and announced nothing.
        Column(Modifier.weight(1f).fillMaxWidth().heightIn(min = 1.dp)) {
        // Each message with its place, as one list: the timeline's content reads state when it's laid out, which can be
        // before this recomposes, so messages and places held apart can differ in length (sima01 run at 74e304c).
        val rows = remember(state.messages, ignoredIds, state.unreadDividerId, state.highlightedMessageId) {
            val messages = state.messages
            messages.zip(transcriptPlaces(messages.map { TranscriptItem(it.senderId, it.createdAt,
                alone = it.deleted || it.type == "emote" || it.type == "system" || it.senderId in ignoredIds ||
                    it.id == state.highlightedMessageId, startsSection = it.id == state.unreadDividerId) }, java.time.ZoneId.systemDefault()))
        }
        // The newest message isn't the last one here, so the way back to it stays even at the end of the list.
        val elsewhere = state.newerAvailable || !state.latestWindow
        val newestInView = rememberInView(timeline, "message:${state.messages.lastOrNull()?.id}")
        StayAtEnd(timeline)
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().rateFitTimeline(rateFit, rateWindow).testTag("conversation_timeline"), state = timeline) {
            item(key = "history_header") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    if (state.busy && !state.loaded && state.messages.isEmpty()) io.github.thiesi.chitchat.core.ui.LoadingBubbles()
                    else if (state.busy && !state.sending) CircularProgressIndicator()
                    if (state.loaded && state.messages.isEmpty()) Text(stringResource(
                        if (state.latestWindow) R.string.conversation_empty else R.string.conversation_empty_range))
                    if (state.mayHaveOlder) TextButton(onClick = model::older, enabled = !state.busy && !state.stale && !state.uncertainSend) {
                        Text(stringResource(R.string.conversation_older))
                    }
                }
            }
            items(rows, key = { (message, _) -> "message:${message.id}" }) { (message, place) ->
                val highlighted = state.highlightedMessageId == message.id
                val hidden = message.senderId in ignoredIds && message.id !in state.revealed
                val own = message.senderId != null && message.senderId == displayedSession.user?.id
                // A /me line keeps the gutter on either side; a server notice spans the transcript. Neither has a bubble's frame.
                val line = !hidden && !message.deleted && (message.type == "emote" || message.type == "system")
                val atEnd = own && !line
                val gutter = !atEnd && message.type != "system"
                val sender = message.username ?: stringResource(R.string.conversation_unknown_user)
                val profile = if (onProfile != null && message.senderId != null) { { openProfile(message) } } else null
                val ignore = if (canIgnore(message)) { { openIgnore(message) } } else null
                val personReady = ready && !state.busy && !state.reading && !state.stale && !obscured
                val bubbleLimit = io.github.thiesi.chitchat.core.ui.bubbleMaxWidthDp(rateBoxWidth.value, gutter = gutter,
                    androidx.compose.ui.platform.LocalDensity.current.fontScale).dp
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("message:${message.id}")
                    .then(if (highlighted) Modifier.semantics { selected = true } else Modifier).transcriptSpacing(place),
                    horizontalAlignment = if (atEnd) Alignment.End else Alignment.Start) {
                    place.day?.let { DaySeparator(it, state.context?.policy?.display) }
                    if (state.unreadDividerId == message.id) NewMessagesLine()
                    if (highlighted) RequestedMessageMarker(message.id)
                    if (gutter && !line && place.first) SenderName(sender, "room_author:${message.id}",
                        Modifier.padding(start = TRANSCRIPT_GUTTER_DP.dp), enabled = !state.busy && !session.busy, onAuthor = ignore)
                    Row(verticalAlignment = Alignment.Bottom) {
                        if (gutter) PebbleGutter(sender, message.senderId, shown = place.last && !line, muted = hidden,
                            tag = "room_profile:${message.id}", enabled = personReady, onProfile = profile)
                        if (hidden) TextButton(onClick = { model.reveal(message.id) }) { Text(stringResource(R.string.conversation_ignored)) }
                        else RoomMessageContent(message, state.context, place, own, highlighted, bubbleLimit, sender, targets?.let { coordinator -> { id ->
                            if (interactive() && actions == null && replyOptions == null) {
                                focus.clearFocus()
                                coordinator.load(displayedSession, MessageTarget.RoomMessage(roomId, id))
                            }
                            Unit
                        } }, onActions = { openActions(message) }, shortcuts = listOfNotNull(
                            MessageShortcut(stringResource(R.string.room_reactions)) { openReactions(message) }
                                .takeIf { model.canBeginReactions(displayedSession, roomId, message) },
                            profile?.takeIf { personReady && !own }?.let { MessageShortcut(stringResource(R.string.profile_open), it) },
                            ignore?.takeIf { !state.busy && !session.busy }?.let { MessageShortcut(stringResource(R.string.ignore_author_actions, sender), it) }), received = received)
                    }
                    if (!hidden) ReactionChips(message.reactions, displayedSession.user?.id ?: 0, "room_reaction:${message.id}",
                        enabled = model.canBeginReactions(displayedSession, roomId, message), onClick = { openReactions(message) },
                        modifier = Modifier.padding(start = if (gutter) TRANSCRIPT_GUTTER_DP.dp else 0.dp))
                }
            }
            item(key = "history_end") {
                // Offline at the live edge: say plainly that newer messages wait for the connection (S3).
                io.github.thiesi.chitchat.feature.status.OfflineLiveEdgeCaption(
                    connection?.phase == io.github.thiesi.chitchat.core.realtime.RealtimePhase.OFFLINE && state.loaded && state.latestWindow)
                Spacer(Modifier.height(if (elsewhere && !compact) jumpPillSpace() else 1.dp))
            }
        }
        // In a compact window the messages need the room, and Details has the same action.
        if (!compact) JumpToLatestPill(away = state.loaded && state.messages.isNotEmpty() &&
                (elsewhere || !newestInView),
            newMessages = state.newerAvailable, enabled = ready && !state.busy,
            modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = 16.dp, vertical = 8.dp),
            onClick = { if (interactive()) model.latest() })
        }
        TypingStatus(model.typing, session, TypingTarget.Room(roomId),
            viewing = state.loaded && !state.stale && state.context != null && !pingsVisible && !detailsOpen && !personDialog && !state.draftsOpen && !composerDialog && !obscured,
            publishing = ready && !state.busy && !composerDialog && !obscured && model.canSend(), modifier = Modifier.padding(top = 6.dp))
        // #323b (PL amendment): the send's or ping's own wait, a level-1 muted line directly above the composer block
        // (above the reply chip), outside the bounded header, full text in every layout; the timeline gives up the space.
        // PL refinement: the composer comes first. The full line only where the timeline keeps one 48dp row beside it,
        // else the short form here and the full line first in Details; decided per notice and window, never per draft.
        io.github.thiesi.chitchat.core.ui.RateWaitSlot(rateFit, session, rateLimit, rateKnown, rateUnknown, rateWindow, rateBoxWidth - 32.dp, 6.dp,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp), parity = state.sendLimitRepeats % 2 == 1,
            shortKnown = if (rateBroadcast) R.string.rate_wait_broadcast_short else R.string.rate_wait_short,
            shortUnknown = if (rateBroadcast) R.string.rate_wait_broadcast_short_unknown else R.string.rate_wait_short_unknown,
            // TL and PL (#364): hidden only while the keyboard is up; with it down the line always shows.
            hiddenAllowed = androidx.compose.foundation.layout.WindowInsets.ime
                .getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0, headerAllowance = headerAllowance)
        }
        io.github.thiesi.chitchat.core.ui.ReceivedViewerHost(received, settled = state.loaded && !state.busy) { id ->
            state.messages.firstOrNull { it.attachment?.id == id && !it.deleted }?.let { message ->
                Triple(message.username ?: stringResource(R.string.conversation_unknown_user), displayTime(message.createdAt, state.context), message.body)
            }
        }
        if (!replyInline) replyControl(false)
        if (!compact) { attachNotices(headerLimit * 0.5f); attachmentCard(headerLimit * 0.5f) }
        if (inlineCompletion && !detailsOpen) CompletionSuggestions(completionComposer)
        val offered = matchingCommands(completionComposer.value.text, commands)
        if (inlineCompletion && !detailsOpen && offered.isNotEmpty() && attachment == null && !composerDialog && completionAllowed() &&
            completionComposer.value.selection == androidx.compose.ui.text.TextRange(completionComposer.value.text.length))
            CommandSuggestions(offered) { command ->
                if (command == RoomCommand.HELP) { if (interactive() && model.updateDraft(displayedSession, roomId, "")) openHelp() }
                else completionComposer.command(command.word)
            }
        // Send when back online (S4a): the draft waits only while this room stays on screen.
        if (state.waitingToSend) io.github.thiesi.chitchat.core.ui.WaitingToSendNotice(stringResource(R.string.room_waiting_to_send)) {
            if (interactive()) model.cancelWaiting()
        }
        // A guest in a room that guests may only read: one calm line in the composer's place (guests.md).
        val guestReads = session.user?.guest == true && state.context?.let { it.room.isMember && it.room.guestAccess != "write" } == true
        // One pinned block: a single row, or the field alone above Details/Attach/Send when narrow (P-216).
        ComposerLayout(Modifier.fillMaxWidth().heightIn(max = composerLimit).padding(horizontal = if (compact) 4.dp else 16.dp, vertical = 4.dp),
            leading = {
            run {
                val label = stringResource(if (completionComposer.choice!=null) R.string.completion_details else R.string.conversation_details)
                val blocked = !ready || state.busy || !(model.canSend() || attachmentSendable)
                val markerUncertain = state.uncertainSend || state.authorUnknown != null || state.reactionUnknown != null
                val commandFailed = directCommand != null && directCommand.step !in setOf(DirectCommandStep.LOOKING, DirectCommandStep.FOUND)
                val markerFailed = state.error != null || state.syncError != null || state.readError != null || state.validation != null || commandFailed ||
                    (compact && attachmentFacts?.needsAttention == true)
                val status = detailsStateDescription(attentionKind(markerUncertain, markerFailed), R.string.conversation_details_attention,
                    R.string.conversation_send_unavailable_details.takeIf { blocked })
                val attention = (compact && (attachmentFacts != null || attach.notice != null || attach.picked != null)) ||
                    completionComposer.choice!=null || state.busy || state.syncing || state.stale || state.newerAvailable || state.uncertainSend || state.authorUnknown != null || state.authorLimit ||
                    state.error != null || state.syncError != null || state.readError != null || state.validation != null ||
                    commandFailed || state.notice != null || blocked || rateFit.hidden || connection?.takeIf { it.generation == session.generation }?.let {
                        it.phase != RealtimePhase.LIVE || it.broadcasts.any { it.roomId == null || it.roomId == roomId }
                    } == true
                BadgedBox(badge = { if (attention) AttentionBadge(uncertain = markerUncertain, failed = markerFailed) }) {
                    IconButton(onClick = { completionDetailsToken=Any(); detailsOpen = true }, modifier = Modifier.semantics {
                        contentDescription = label
                        if (attention) stateDescription = status
                    }) { MoreIcon() }
                }
            }
            if (replyInline) replyControl(true)
            }, field = {
            if (guestReads) Text(stringResource(R.string.guest_reads_only), Modifier.padding(vertical = 12.dp).testTag("guest_reads_only"),
                color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
            else MessageInput(completionComposer.value, completionComposer::input,
                !state.sending && model.canEditDraft() && !composerDialog && !obscured,
                stringResource(if (attachment != null) R.string.attach_caption else R.string.conversation_message), compact,
                Modifier.onPreInterceptKeyBeforeSoftKeyboard(completionComposer::key).onPreviewKeyEvent(completionComposer::navigationKey).focusRequester(composerFocus).onFocusChanged { rateComposerFocused = it.hasFocus }.testTag("conversation_composer"),
                // Waiting text is read-only (selectable, normal ink), not a disabled field.
                readOnly = state.waitingToSend)
            }, trailing = {
            if (guestReads) { if (onJoin != null) io.github.thiesi.chitchat.core.theme.LanternTextButton(onClick = { if (interactive()) onJoin() },
                Modifier.heightIn(min = 48.dp).testTag("guest_reads_join")) { Text(stringResource(io.github.thiesi.chitchat.app.guestJoinLabel(session))) } }
            else {
            if (attachVisible) AttachButton(attachAvailable, enabled = !obscured && !composerDialog && !state.sending &&
                (attachAvailable != AttachAvailability.AVAILABLE || (ready && model.canBeginAttachment() &&
                    attachment?.removable() != false)), onClick = ::onAttach, modifier = Modifier.testTag("conversation_attach"))
            MessageSendButton(stringResource(when { state.waitingToSend -> R.string.send_waiting_label
                state.sending -> R.string.conversation_sending; else -> R.string.conversation_send }),
                onClick = { if (interactive() && actions == null && replyOptions == null) {
                    val file = model.visibleAttachment(displayedSession, roomId, isCurrentEntry)
                    if (file == null) submit()
                    else if (file === attachment && file.phase == RoomAttachmentPhase.READY)
                        model.sendAttachment(displayedSession, roomId, completionEntryId, file, isCurrentEntry)
                } },
                enabled = !composerDialog && !obscured && directCommand?.step != DirectCommandStep.LOOKING && (attachmentSendable ||
                    (ready && !state.busy && model.canSend() && state.draft.phpTrim().isNotEmpty()) ||
                    (attachment == null && model.canWaitToSend())),
                // Waiting shows the clock glyph, not progress: nothing has been attempted yet.
                sending = state.sending || state.waitingToSend, modifier = Modifier.testTag("conversation_send").then(
                    // #323b (PL, TL): Send reads the wait on focus (no live region); see rateWaitState.
                    Modifier.rateWaitState(io.github.thiesi.chitchat.core.ui.rateWaitSpoken(session, state.sendLimit, rateKnown, rateUnknown))),
                progress = attachment == null && !state.waitingToSend)
            }
            })
    }
    actions?.let { request ->
        val message = state.messages.firstOrNull { it.id == request.messageId }
        val available = message != null && model.canUseMessage(displayedSession, roomId, message)
        val links = remember(message) { message?.body?.let { messageLinks(it, message.type == "emote") }.orEmpty() }
        MessageActions(attachment = message?.attachment?.let { io.github.thiesi.chitchat.core.media.AttachmentRef(it, direct = false) },
            available = available, about = message?.let { stringResource(R.string.conversation_author_time,
                it.username ?: stringResource(R.string.conversation_unknown_user), displayTime(it.createdAt, state.context)) },
            edited = message?.editedAt != null,
            onProfile = message?.takeIf { onProfile != null && it.senderId != null }?.let { original -> {
                if (actions === request && interactive()) { actions = null; openProfile(original) }
            } }, canProfile = ready && !state.busy && !state.reading && !state.stale && !obscured,
            onAuthor = message?.takeIf { canIgnore(it) }?.let { original -> {
                if (actions === request && interactive()) { actions = null; openIgnore(original) }
            } }, authorLabel = stringResource(R.string.ignore_author_actions, message?.username ?: stringResource(R.string.conversation_unknown_user)),
            canAuthor = !state.busy && !session.busy,
            canReply = message?.let { model.canReplyTo(displayedSession, roomId, it) } == true, canCopy =
            !message?.body.isNullOrEmpty(), onReply = {
                if (actions === request && interactive() && message != null && model.replyTo(displayedSession, roomId, message)) {
                    actions = null; focusReply = model.state.value.composerReply
                }
            }, onCopy = {
                if (actions === request && interactive() && message != null && model.canUseMessage(displayedSession, roomId, message)) {
                    message.body?.takeIf { it.isNotEmpty() }?.let { copyMessage(androidContext, it) }
                    actions = null
                }
            }, onDismiss = { if (actions === request) actions = null },
            onEdit = message?.takeIf { it.senderId == displayedSession.user?.id && it.authorActions?.canEdit == true }?.let { original -> {
                if (actions === request && interactive() && model.beginAuthor(displayedSession, roomId, original, AuthorChangeKind.EDIT)) actions = null
            } }, canEdit = message?.let { model.canBeginAuthor(displayedSession, roomId, it, AuthorChangeKind.EDIT) } == true,
            onDelete = message?.takeIf { it.senderId == displayedSession.user?.id && it.authorActions?.canDelete == true }?.let { original -> {
                if (actions === request && interactive() && model.beginAuthor(displayedSession, roomId, original, AuthorChangeKind.DELETE)) actions = null
            } }, canDelete = message?.let { model.canBeginAuthor(displayedSession, roomId, it, AuthorChangeKind.DELETE) } == true,
            onRemove = message?.takeIf { it.authorActions?.canModerate == true }?.let { original -> {
                if (actions === request && interactive() && model.beginAuthor(displayedSession, roomId, original, AuthorChangeKind.REMOVE)) actions = null
            } }, canRemove = message?.let { model.canBeginAuthor(displayedSession, roomId, it, AuthorChangeKind.REMOVE) } == true,
            onReactions = message?.let { original -> {
                if (actions === request && interactive() && model.beginReactions(displayedSession, roomId, original)) {
                    actions = null; focus.clearFocus()
                }
            } }, canReact = message?.let { model.canBeginReactions(displayedSession, roomId, it) } == true,
            quickReactions = message?.takeIf { !it.deleted }?.let { original -> io.github.thiesi.chitchat.core.ui.QuickReactions(original.reactions,
                displayedSession.user?.id ?: 0, model.canBeginReactions(displayedSession, roomId, original)) { emoji, selected ->
                // One explicit Add or Remove through the picker's own path. The picker shows only if it can't be done at once.
                if (actions === request && interactive() && model.beginReactions(displayedSession, roomId, original)) {
                    actions = null; focus.clearFocus()
                    model.state.value.reactionDialog?.request?.let { quickReaction = it; model.setReaction(it, emoji, selected) }
                }
            } }, excerpt = message?.body,
            links = links, onOpenLink = { target ->
                if (actions === request && interactive() && message != null &&
                    model.canUseMessage(displayedSession, roomId, message) && links.any { it.target == target }) {
                    // Keep the modal suppression while the external Activity takes over.
                    openMessageLink(androidContext, target)
                }
            },
            // Reporting R2 (P-160): never your own, deleted or system messages; a room message is never refused for emptiness.
            onReport = message?.takeIf { reports != null && io.github.thiesi.chitchat.core.reports.canReportMessage(direct = false,
                own = it.senderId == displayedSession.user?.id, deleted = it.deleted, system = it.type == "system",
                hasBody = !it.body.isNullOrBlank(), hasAttachment = it.attachment != null) }?.let { original -> {
                if (actions === request && interactive()) {
                    actions = null
                    reports?.request(io.github.thiesi.chitchat.core.reports.ReportTarget.RoomMessage(original.id), reportOrigin)
                }
            } })
    }
    val reportUnknownUser = stringResource(R.string.conversation_unknown_user)
    io.github.thiesi.chitchat.feature.reports.ReportHost(reportOrigin, io.github.thiesi.chitchat.feature.reports.ReportPlace.Room(state.context?.room?.name),
        subject = { target ->
            (target as? io.github.thiesi.chitchat.core.reports.ReportTarget.RoomMessage)?.let { t -> state.messages.firstOrNull { it.id == t.messageId } }
                ?.let { m -> io.github.thiesi.chitchat.feature.reports.ReportSubject(m.username ?: reportUnknownUser,
                    io.github.thiesi.chitchat.feature.reports.reportExcerpt(m.body, m.attachment), m.attachment != null) }
        },
        // The follow-up only where Ignore applies: a known policy, a sender not yet ignored, a member, the ignore control (PL).
        // The session's policy, read as the sheet renders: the ignore dialog acts on it, so the two never disagree (TL: a
        // loaded room context with an unknown session policy offered a dialog with no change button). Otherwise no sheet.
        // R3: a person reported from their card here is offered the same Ignore, by the name frozen from the card.
        followUp = { reported ->
            val person = reported.target as? io.github.thiesi.chitchat.core.reports.ReportTarget.Person
            val message = (reported.target as? io.github.thiesi.chitchat.core.reports.ReportTarget.RoomMessage)?.let { t -> state.messages.firstOrNull { it.id == t.messageId } }
            val sender = person?.userId ?: message?.senderId
            val name = if (person != null) reported.name else message?.username
            val ignoring = session.chatPolicy?.ignoredUserIds
            if (ignores == null || sender == null || (person == null && message == null) || ignoring == null || sender in ignoring ||
                sender == session.user?.id) null
            else io.github.thiesi.chitchat.feature.reports.ReportFollowUp(name ?: reportUnknownUser, direct = false) {
                ignores.open(displayedSession, roomId, sender, name)
            }
        })
    state.reactionDialog?.takeIf { paneInteractive() && !(state.busy && quickReaction === it.request) }?.let { dialog ->
        val request = dialog.request
        val pending = state.reactionUnknown?.takeIf { it.roomId == roomId && it.messageId == request.original.id }
        RoomReactionPicker(dialog, model.reactionCurrentRow(request), displayedSession.user?.id ?: 0, state.busy,
            pending, canCheck = ready && !state.busy && !state.reading, canReview = model.canReviewReactions(request),
            error = state.error?.let { conversationError(it, refreshShown = false) },
            canChoose = { emoji, selected -> model.canSetReaction(request, emoji, selected) },
            onChoose = { emoji, selected -> if (paneInteractive()) model.setReaction(request, emoji, selected) },
            onCheck = { if (paneInteractive() && pending != null) model.checkReactionHistory(request.expected, pending) },
            onReview = { if (paneInteractive()) model.reviewReactions(request) },
            onDismiss = { if (isCurrentEntry()) model.dismissReactions(request) },
            rateLine = { slot -> if (pending == null) io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(displayedSession,
                mutationNotice(displayedSession, state.mutationLimit, io.github.thiesi.chitchat.core.session.RateBudget.ROOM_MESSAGE_MUTATION),
                R.string.rate_wait_mutations, R.string.rate_wait_mutations_unknown, "reaction_rate_line", parity = state.mutationLimitRepeats % 2 == 1,
                drawnPadding = slot.padding, modifier = slot.modifier, onShown = slot.onShown) })
    }
    state.authorDialog?.takeIf { paneInteractive() }?.let { dialog ->
        val request = dialog.request
        val pending = state.authorUnknown?.takeIf { it.roomId == roomId && it.messageId == request.original.id && it.kind == request.kind }
        if (request.kind == AuthorChangeKind.REMOVE) RemoveMessageDialog(dialog, request.original.username ?: stringResource(R.string.conversation_unknown_user),
            model.authorTargetCurrent(request), unsure = pending != null, busy = state.busy,
            canConfirm = if (pending != null) ready && !state.reading else model.authorAvailable(request),
            error = state.error?.let { conversationError(it, refreshShown = false) },
            onReason = { if (paneInteractive()) model.updateAuthorBody(request, it) },
            onConfirm = { if (paneInteractive()) { if (pending != null) model.checkAuthorHistory(displayedSession, pending) else model.submitAuthor(request) } },
            onDismiss = { if (isCurrentEntry()) model.dismissAuthor(request) })
        else RoomAuthorChangeDialog(dialog, model.authorTargetCurrent(request), model.authorAvailable(request), state.busy,
            onChange = { if (paneInteractive()) model.updateAuthorBody(request, it) },
            onConfirm = { if (paneInteractive()) when {
                pending != null -> model.checkAuthorHistory(displayedSession, pending)
                dialog.checked -> model.reviewAuthorProposal(request)
                else -> model.submitAuthor(request)
            } }, onDismiss = { if (isCurrentEntry()) model.dismissAuthor(request) }, pending = pending,
            canConfirm = when {
                pending != null -> ready && !state.busy && !state.reading
                dialog.checked -> model.canReviewAuthor(request)
                else -> model.authorAvailable(request)
            }, currentPreview = model.authorCurrentPreview(request), error = state.error?.let { conversationError(it, refreshShown = false) },
            // #323b2: never on the Check history path (PL).
            rateLine = { slot -> if (pending == null) io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(displayedSession,
                mutationNotice(displayedSession, state.mutationLimit, io.github.thiesi.chitchat.core.session.RateBudget.ROOM_MESSAGE_MUTATION),
                R.string.rate_wait_mutations, R.string.rate_wait_mutations_unknown, "author_rate_line", parity = state.mutationLimitRepeats % 2 == 1,
                drawnPadding = slot.padding, modifier = slot.modifier, onShown = slot.onShown) })
    }
    replyOptions?.let { choice ->
        val current = state.composerReply === choice
        ComposerReplyOptions(if (current) replyTitle else stringResource(R.string.composer_reply_id, choice.messageId),
            if (current) replyPreview else stringResource(R.string.composer_reply_not_visible), current && !state.sending,
            onOpenOriginal = targets?.takeIf { current && ready && !state.busy }?.let { coordinator -> {
                if (replyOptions === choice && interactive() && model.state.value.composerReply === choice) {
                    replyOptions = null; focus.clearFocus()
                    coordinator.load(displayedSession, MessageTarget.RoomMessage(roomId, choice.messageId))
                }
            } }, onCancel = {
                if (replyOptions === choice && interactive() && model.state.value.composerReply === choice) {
                    model.cancelReply(displayedSession, roomId, choice); replyOptions = null
                }
            }, onDismiss = { if (replyOptions === choice) replyOptions = null })
    }
    model.visibleAttachmentReview(displayedSession, roomId, completionEntryId, isCurrentEntry)?.takeIf { paneInteractive() }?.let { review ->
        val canAct = ready && !state.busy && review.phase != RoomAttachmentReviewPhase.CHECKING
        AttachmentReviewDialog(when (review.phase) {
                RoomAttachmentReviewPhase.CHECKING -> AttachmentReviewPhase.CHECKING
                RoomAttachmentReviewPhase.EVIDENCE -> AttachmentReviewPhase.EVIDENCE
                RoomAttachmentReviewPhase.DUPLICATE_RISK -> AttachmentReviewPhase.DUPLICATE_RISK
                RoomAttachmentReviewPhase.FAILED -> AttachmentReviewPhase.FAILED
            }, review.evidence.map { AttachmentEvidenceRow(it, it.filename, displayTime(it.sentAt, state.context)) },
            review.error?.let { conversationError(it, refreshShown = false) }, canAct,
            onConfirm = { key -> (key as? RoomAttachmentEvidence)?.let {
                model.confirmAttachmentEvidence(displayedSession, roomId, completionEntryId, review, it, isCurrentEntry) } },
            onReject = { model.rejectAttachmentEvidence(displayedSession, roomId, completionEntryId, review, isCurrentEntry) },
            onAccept = { model.acceptAttachmentDuplicateRisk(displayedSession, roomId, completionEntryId, review, isCurrentEntry) },
            onCheckAgain = { model.visibleAttachment(displayedSession, roomId, isCurrentEntry)?.let {
                model.checkAttachmentHistory(displayedSession, roomId, completionEntryId, it, isCurrentEntry) } },
            onClose = { model.closeAttachmentReview(displayedSession, roomId, completionEntryId, review, isCurrentEntry) })
    }
    if (detailsOpen) {
        val close = { if (completionDetailsToken === detailsSource) { detailsOpen = false; completionDetailsToken = null } }
        val room = state.context?.room
        ChoiceSheet(room?.name ?: stringResource(R.string.conversation_details), "conversation_details_sheet", close,
            leading = room?.let { { RoomLantern(it.name, it.id, locked = it.visibility == "private") } }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = SheetEdge, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // PL refinement: when the composer shows the short wait line or none, the full line comes first here (silent).
                if (rateFit.detailsFirst) state.sendLimit?.let { limit ->
                    val ping = limit.budget == io.github.thiesi.chitchat.core.session.RateBudget.ROOM_PING
                    val broadcast = limit.budget == io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION
                    io.github.thiesi.chitchat.core.ui.RateWaitLine(session, limit,
                        if (ping) R.string.rate_wait_pings else if (broadcast) R.string.rate_wait_broadcast else R.string.rate_wait_messages,
                        if (ping) R.string.rate_wait_pings_unknown else if (broadcast) R.string.rate_wait_broadcast_unknown
                        else R.string.rate_wait_messages_unknown, Modifier.fillMaxWidth())
                }
                val current = connection?.takeIf { it.generation == session.generation }
                if (current != null) {
                    val realtime = model.realtime
                    io.github.thiesi.chitchat.feature.status.StatusSlot(session, current, realtime::retry, onRefreshSession, onRefreshSession,
                        syncing = state.syncing || session.busy, stale = state.stale && state.loaded)
                    io.github.thiesi.chitchat.feature.realtime.AnnouncementCard(current, realtime::dismissBroadcast, roomId = roomId)
                } else io.github.thiesi.chitchat.feature.status.StatusSlot(session, null, {}, onRefreshSession, onRefreshSession,
                    syncing = state.syncing || session.busy, stale = state.stale && state.loaded, connection = false)
                // Suggestions were asked for from the message field, so nothing stands before them.
                if (completionComposer.choice == null) room?.infoLine?.takeIf { it.isNotBlank() }?.let { Text(it) }
                header(true, close)
            }
            if (model.realtime != null && state.loaded) RoomPresencePanel(presenceHere, state.context?.let(model::presenceEligible) == true,
                canEnter = ready && !state.busy && !state.stale,
                onPerson = onProfile?.let { { id -> close(); openPerson(id) } }, enter = { close(); model.enterRoom() })
            if (!state.atLatest || !state.latestWindow || state.newerAvailable) SheetRow(R.drawable.ic_arrow_down,
                stringResource(if (state.latestWindow && state.newerAvailable) R.string.conversation_jump_new else R.string.conversation_latest),
                { close(); model.latest() }, "conversation_details_latest", enabled = ready && !state.busy)
            if (onSearch != null) SheetRow(R.drawable.ic_search, stringResource(R.string.message_search_here), { close(); onSearch() },
                "conversation_details_search", enabled = state.loaded)
            SheetRow(R.drawable.ic_refresh, stringResource(R.string.conversation_refresh), { close(); model.refresh() },
                "conversation_details_refresh", enabled = ready && !state.busy)
            SheetRow(R.drawable.ic_ping, stringResource(R.string.conversation_pings), { close(); pingsOpen = true },
                "conversation_details_pings", enabled = state.loaded)
            if (onManage != null && room?.let { io.github.thiesi.chitchat.core.rooms.canManageRoom(session.user, it) } == true)
                SheetRow(R.drawable.ic_people, stringResource(R.string.room_manage), { close(); onManage() }, "conversation_details_manage")
            if (draftCount > 0) SheetRow(R.drawable.ic_edit, stringResource(R.string.room_drafts_count, draftCount),
                { close(); model.showDrafts(displayedSession) }, "conversation_details_drafts")
            SheetRow(R.drawable.ic_help, stringResource(R.string.command_help_title), { close(); openHelp() }, "conversation_details_help")
            if (state.busy || state.syncing) SheetRow(R.drawable.ic_close, stringResource(R.string.cancel), { close(); model.cancelRequest() },
                "conversation_details_cancel")
        }
    }
    if (helpOpen) RoomHelpSheet(commands) { helpOpen = false }
    }
    if (pingsVisible) {
        val choice = state.pingSelection // Freeze the close callback's original selection, not a delegated live value.
        val visiblePings = state.pings.filterNot { it.sender.id in ignoredIds }
        val targetMissing = choice != null && visiblePings.none { it.id == choice.id }
        val pingList = rememberLazyListState()
        var positioned by remember(choice) { mutableStateOf(false) }
        LaunchedEffect(choice, visiblePings.map { it.id }) {
            val index = visiblePings.indexOfFirst { it.id == choice?.id }
            if (choice != null && !positioned && index >= 0) { pingList.scrollToItem(index + 1); positioned = true }
        }
        val close: () -> Unit = { if (isCurrentEntry()) {
            pingsOpen = false; choice?.let(model::dismissTargetPing)
        } }
        io.github.thiesi.chitchat.core.ui.ChoiceSheet(stringResource(if (targetMissing) R.string.ping_target_missing_title else R.string.conversation_pings),
            "private_pings_dialog", close, scrolls = false) { LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), state = pingList,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "explanation") { Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.conversation_pings_private))
                if (choice != null) Text(stringResource(R.string.ping_target_limit))
                if (targetMissing) Text(stringResource(R.string.ping_target_unavailable))
                else if (visiblePings.isEmpty()) Text(stringResource(R.string.conversation_no_pings))
            } }
            items(visiblePings, key = { it.id }) { ping ->
                val isTarget = ping.id == choice?.id
                val selectedLabel = stringResource(R.string.ping_target_selected)
                Card(Modifier.fillMaxWidth().testTag("private_ping:${ping.id}").semantics {
                    selected = isTarget
                    if (isTarget) stateDescription = selectedLabel
                }, shape = MaterialTheme.shapes.large, border = lanternSurfaceBorder()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isTarget) Text(selectedLabel, style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.conversation_ping_people, ping.sender.username ?: stringResource(R.string.conversation_unknown_user),
                        ping.target.username ?: stringResource(R.string.conversation_unknown_user)))
                    Text(ping.message); Text(displayTime(ping.createdAt, state.context), style = MaterialTheme.typography.labelSmall)
                } }
            }
        } }
    }
    if (ignores != null && ignoreState != null) IgnorePersonDialog(ignores, ignoreState, session, roomId, now, onRefreshSession)
}

@Composable
private fun RoomMessageContent(message: RoomMessage, context: ConversationContext?, place: TranscriptPlace, own: Boolean, marked: Boolean,
    maxWidth: androidx.compose.ui.unit.Dp, sender: String, onOpenReply: ((Long) -> Unit)?, onActions: () -> Unit,
    shortcuts: List<MessageShortcut>, received: io.github.thiesi.chitchat.core.ui.ReceivedImages?) {
    val mentionHints = remember(message.mentions) { MessageMentions.room(message.mentions) }
    val preferences = context?.policy?.display
    val attached: @Composable () -> Unit = {
        message.replyTo?.let { reply ->
            val original = reply.message?.takeIf { reply.available }
            ReplyPreview(original?.takeIf { !it.deleted }?.let { it.sender?.username ?: stringResource(R.string.conversation_unknown_user) },
                when {
                    original == null -> stringResource(R.string.conversation_reply_unavailable)
                    original.deleted -> stringResource(R.string.conversation_deleted)
                    else -> messageExcerpt(original.body.orEmpty())
                }, onOpenReply?.takeIf { original != null }?.let { open -> { open(reply.messageId) } },
                Modifier.testTag("room_reply:${message.id}"))
        }
        // A received file is its own node inside the actions target (TL/PL, F3 (b)).
        message.attachment?.let { io.github.thiesi.chitchat.core.ui.ReceivedAttachment(it, direct = false, messageId = message.id,
            sender = sender, time = displayTime(message.createdAt, context), caption = message.body, images = received, onActions = onActions) }
    }
    when {
        // Nothing to reply to, copy or edit; its retained reactions stay below (M5c2b).
        message.deleted -> MessageBubble(sender, BubbleKind.DELETED, place.last, maxWidth, marked = marked) {
            Text(stringResource(R.string.conversation_deleted), fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            BubbleCaption(message.createdAt, preferences, edited = false, own = false)
        }
        message.type == "system" -> MessageLine(Modifier.fillMaxWidth(), centered = true, marked = marked, onActions = onActions, shortcuts = shortcuts) {
            MessageBody(message.body.orEmpty(), mentions = mentionHints)
        }
        // No bubble and no name line: the literal "* name" prefix says who (M5d2).
        message.type == "emote" -> MessageLine(marked = marked, onActions = onActions, shortcuts = shortcuts) {
            attached()
            MessageBody(message.body.orEmpty(), emotePrefix = stringResource(R.string.conversation_emote, sender, ""), mentions = mentionHints)
            BubbleCaption(message.createdAt, preferences, edited = message.editedAt != null, own = false, alignment = Alignment.Start)
        }
        else -> MessageBubble(sender, if (own) BubbleKind.OWN else BubbleKind.INCOMING, place.last, maxWidth, marked = marked,
            onActions = onActions, shortcuts = shortcuts) {
            attached()
            message.body?.let { MessageBody(it, mentions = mentionHints, own = own) }
            BubbleCaption(message.createdAt, preferences, edited = message.editedAt != null, own = own)
        }
    }
}

@Composable
private fun displayTime(value: String, context: ConversationContext?) =
    io.github.thiesi.chitchat.core.ui.messageTime(value, context?.policy?.display)

@Composable
internal fun conversationError(error: ApiFailure, refreshShown: Boolean = true) = stringResource(when {
    error.code == "invalid_reply_target" -> R.string.composer_reply_invalid
    error.code == "ping_target_not_found" -> R.string.conversation_ping_target
    error.code == "cannot_ping_self" -> R.string.conversation_ping_self
    error.code == "guest_not_allowed" -> R.string.conversation_guest_ping
    error.code == "membership_required" -> R.string.conversation_membership
    error.code == ROOM_UNAVAILABLE_ON_SEND -> R.string.conversation_send_room_unavailable
    error.code == "guest_read_only" -> R.string.conversation_guest_readonly
    error.code == "username_change_required" -> R.string.username_change_refused
    error.status in setOf(403, 404) && error.code != "csrf_failed" -> R.string.conversation_unavailable
    error.status == 429 -> R.string.rate_limited
    error.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready
    error.kind == FailureKind.TLS -> R.string.tls_error
    error.kind == FailureKind.REDIRECT -> R.string.redirect_error
    error.kind in setOf(FailureKind.INCOMPATIBLE, FailureKind.TOO_LARGE) -> R.string.incompatible_server
    error.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT) -> R.string.conversation_network
    error.kind == FailureKind.EXPIRED || error.status == 401 -> R.string.session_expired
    // #426: the short line in dialogs, where Refresh session isn't on screen; storage fails at openAccess, before a request.
    error.needsSessionRefresh() -> if (refreshShown) R.string.session_refresh_needed else R.string.session_refresh_needed_short
    error.kind == FailureKind.STORAGE -> R.string.session_storage_failed
    error.status == 503 -> R.string.server_unavailable
    else -> R.string.request_rejected
})

@Composable
internal fun validationMessage(code: String) = stringResource(when (code) {
    "empty_message" -> R.string.conversation_empty_message
    "message_too_long" -> R.string.conversation_too_long
    "ping_too_long" -> R.string.conversation_ping_long
    "invalid_ping_command" -> R.string.conversation_ping_help
    "topic_empty" -> R.string.command_topic_empty
    "direct_empty" -> R.string.command_direct_empty
    else -> R.string.conversation_commands
})
