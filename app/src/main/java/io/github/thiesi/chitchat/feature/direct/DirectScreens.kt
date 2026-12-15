package io.github.thiesi.chitchat.feature.direct

import io.github.thiesi.chitchat.core.ui.JumpToLatestPill
import io.github.thiesi.chitchat.core.ui.jumpPillSpace
import io.github.thiesi.chitchat.core.ui.StayAtEnd
import io.github.thiesi.chitchat.core.ui.rememberInView
import io.github.thiesi.chitchat.core.ui.UnsureNotice
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.ui.mutationNotice
import io.github.thiesi.chitchat.core.ui.rateFitTimeline
import androidx.compose.foundation.layout.heightIn
import io.github.thiesi.chitchat.core.ui.rateWaitState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.LaunchedEffect

import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.AttentionBadge
import io.github.thiesi.chitchat.core.ui.MoreIcon
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.attentionDescription
import io.github.thiesi.chitchat.core.ui.attentionKind

import androidx.compose.material3.MaterialTheme
import io.github.thiesi.chitchat.core.ui.unreadText
import io.github.thiesi.chitchat.core.ui.listTime
import io.github.thiesi.chitchat.core.ui.PullRefreshList
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.ListSection
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.ui.CountBadge
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.conversation.ComposerReply
import io.github.thiesi.chitchat.core.conversation.phpTrim
import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.BubbleCaption
import io.github.thiesi.chitchat.core.ui.BubbleKind
import io.github.thiesi.chitchat.core.ui.DaySeparator
import io.github.thiesi.chitchat.core.ui.MessageBubble
import io.github.thiesi.chitchat.core.ui.MessageShortcut
import io.github.thiesi.chitchat.core.ui.NewMessagesLine
import io.github.thiesi.chitchat.core.ui.ReactionChips
import io.github.thiesi.chitchat.core.ui.TranscriptItem
import io.github.thiesi.chitchat.core.ui.TranscriptPlace
import io.github.thiesi.chitchat.core.ui.transcriptPlaces
import io.github.thiesi.chitchat.core.ui.transcriptSpacing
import io.github.thiesi.chitchat.core.ui.MessageBody
import io.github.thiesi.chitchat.core.ui.MessageMentions
import io.github.thiesi.chitchat.core.ui.messageLinks
import io.github.thiesi.chitchat.core.ui.openMessageLink
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.core.ui.canAcknowledgeVisibleRead
import io.github.thiesi.chitchat.core.ui.isReadEdgeVisible
import io.github.thiesi.chitchat.core.ui.MessageInput
import io.github.thiesi.chitchat.core.ui.ComposerLayout
import io.github.thiesi.chitchat.core.ui.AttachAvailability
import io.github.thiesi.chitchat.core.ui.AttachButton
import io.github.thiesi.chitchat.core.ui.AttachNotice
import io.github.thiesi.chitchat.core.ui.AttachNotices
import io.github.thiesi.chitchat.core.ui.AttachmentCard
import io.github.thiesi.chitchat.core.ui.AttachmentEvidenceRow
import io.github.thiesi.chitchat.core.ui.AttachmentReviewDialog
import io.github.thiesi.chitchat.core.ui.attachAvailability
import io.github.thiesi.chitchat.core.ui.captionTooLong
import io.github.thiesi.chitchat.core.media.AttachmentPolicy
import io.github.thiesi.chitchat.core.media.AttachmentPolicyObservation
import io.github.thiesi.chitchat.core.ui.MessageSendButton
import io.github.thiesi.chitchat.core.ui.MessageActions
import io.github.thiesi.chitchat.core.ui.MessageReactionPicker
import io.github.thiesi.chitchat.core.ui.MessageActionSelection
import io.github.thiesi.chitchat.core.ui.ComposerReplyControl
import io.github.thiesi.chitchat.core.ui.ComposerReplyOptions
import io.github.thiesi.chitchat.core.ui.copyMessage
import io.github.thiesi.chitchat.core.ui.messageExcerpt
import io.github.thiesi.chitchat.core.typing.TypingTarget
import io.github.thiesi.chitchat.core.typing.hasTypingContent
import io.github.thiesi.chitchat.feature.realtime.TypingStatus
import io.github.thiesi.chitchat.core.realtime.RealtimePhase
import io.github.thiesi.chitchat.core.targets.MessageTarget
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.feature.targets.ReplyPreview
import io.github.thiesi.chitchat.feature.targets.RequestedMessageMarker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun DirectInboxScreen(model: DirectInboxViewModel, thread: DirectThreadViewModel,
    onRefreshSession: () -> Unit, isCurrentEntry: () -> Boolean, onSelect: (Long) -> Unit) {
    val session by model.session.collectAsStateWithLifecycle()
    key(session.server, session.generation, session.user?.id, session.user?.sessionVersion) {
        val connection = thread.realtime?.state?.collectAsStateWithLifecycle()?.value?.takeIf { it.generation == session.generation }
        val state by model.state.collectAsStateWithLifecycle()
        val drafts by thread.drafts.collectAsStateWithLifecycle()
        val attention by thread.attention.collectAsStateWithLifecycle()
        val now = rememberSessionNow(session.retryAtMillis)
        val ready = sessionReady(session, now)
        val focus = LocalFocusManager.current
        val submit = { model.search(); if (!model.state.value.invalidQuery) focus.clearFocus() }
        var discard by remember { mutableStateOf<DirectDraft?>(null) }
        var detailsOpen by remember { mutableStateOf(false) }
        val owner = remember { Any() }
        DirectLifecycle({ model.foreground(owner) }, { model.background(owner) }, model::invalidate)
        val list = rememberLazyListState()
        io.github.thiesi.chitchat.core.ui.OnTabReselect { list.animateScrollToItem(0) }
        // Session and stale notices live in the status slot under the top bar (S1b).
        io.github.thiesi.chitchat.feature.status.ReportScreenStatus(syncing = false, stale = state.stale)
        PullRefreshList(state.busy, { model.state.value.busy }, enabled = ready && !state.busy, onRefresh = model::refresh) {
            LazyColumn(Modifier.fillMaxSize().testTag("dm_inbox"), list) {
                item(key = "header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.error?.let { InlineError(directError(it)) }
                        DirectPrivacyNotice(state.inbox?.privacy, R.string.dm_inbox_details,
                            expanded = detailsOpen, onExpandedChange = { detailsOpen = it },
                            needsAttention = connection?.let { it.phase != RealtimePhase.LIVE || it.broadcasts.any { it.roomId == null } } == true) {
                            if (connection != null) {
                                io.github.thiesi.chitchat.feature.status.StatusSlot(session, connection, thread.realtime::retry, onRefreshSession, onRefreshSession)
                                io.github.thiesi.chitchat.feature.realtime.AnnouncementCard(connection, thread.realtime::dismissBroadcast, roomId = null)
                            }
                        }
                        OutlinedTextField(state.query, model::updateQuery, Modifier.fillMaxWidth().testTag("dm_search_input"),
                            label = { Text(stringResource(R.string.dm_search_label)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }), shape = MaterialTheme.shapes.medium)
                        if (state.invalidQuery) InlineError(stringResource(R.string.dm_search_help))
                        // The button is there as soon as there's something to look for.
                        if (state.query.isNotBlank()) PrimaryButton(onClick = submit, enabled = ready && state.inbox != null && !state.stale && !state.searching) {
                            Text(stringResource(R.string.dm_search))
                        }
                        if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                        // #323b3b (PL): the people search's own wait; the persistent carrier.
                        // Brought into view when it appears (PL).
                        val searchReveal = io.github.thiesi.chitchat.core.ui.rememberRateLineReveal()
                        io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(session, state.searchLimit, R.string.rate_wait_search,
                            R.string.rate_wait_search_unknown, "dm_search_rate_line", Modifier.fillMaxWidth().then(searchReveal.modifier),
                            parity = state.searchLimitRepeats % 2 == 1, onShown = searchReveal.onShown)
                        state.searchError?.let { InlineError(directError(it)) }
                        if (state.searched && state.results.isEmpty()) Text(stringResource(R.string.dm_search_empty))
                    }
                }
                if (state.results.isNotEmpty()) item(key = "people") { ListSection(stringResource(R.string.dm_people)) }
                items(state.results, key = { "person:${it.id}" }) { person ->
                    val name = person.username.orEmpty()
                    ListRow(name, null, name, "dm_person:${person.id}", enabled = ready, onClick = { onSelect(person.id) }) {
                        Pebble(name, person.id, size = 48.dp)
                    }
                }
                // Every draft stands here too, so it can be discarded and one without a conversation isn't lost.
                if (drafts.isNotEmpty()) item(key = "drafts") { ListSection(stringResource(R.string.dm_drafts)) }
                items(drafts.values.toList(), key = { "draft:${it.peer}" }) { draft ->
                    DraftRow(draft, ready, onOpen = { onSelect(draft.peer) }) { if (isCurrentEntry()) discard = draft }
                }
                if (state.inbox == null && state.busy) item(key = "loading") {
                    io.github.thiesi.chitchat.core.ui.LoadingRows(io.github.thiesi.chitchat.core.theme.Lantern.person, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
                val conversations = state.inbox?.conversations.orEmpty()
                if (conversations.isNotEmpty() && (drafts.isNotEmpty() || state.results.isNotEmpty()))
                    item(key = "conversations") { ListSection(stringResource(R.string.dm_conversations)) }
                items(conversations, key = { "peer:${it.peer.id}" }) { conversation ->
                    ConversationRow(conversation, state.inbox?.display, drafts[conversation.peer.id], attention[conversation.peer.id], ready) {
                        onSelect(conversation.peer.id)
                    }
                }
                item(key = "footer") {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val muted = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted
                        if (state.inbox != null && conversations.isEmpty()) Text(stringResource(R.string.dm_inbox_empty))
                        if (conversations.size >= DIRECT_INBOX_LIMIT) Text(stringResource(R.string.dm_inbox_cap), style = MaterialTheme.typography.bodySmall, color = muted)
                        Text(stringResource(R.string.dm_no_push), style = MaterialTheme.typography.bodySmall, color = muted)
                        // The same refresh as pulling, for a keyboard, a switch or TalkBack.
                        TextButton(onClick = model::refresh, enabled = ready && !state.busy, modifier = Modifier.testTag("dm_inbox_refresh")) {
                            Text(stringResource(R.string.dm_refresh))
                        }
                    }
                }
            }
        }
        val originalDiscard = discard
        if (originalDiscard != null) DirectDiscardDraftDialog(onDiscard = {
                thread.discardSavedDraft(originalDiscard, isCurrentEntry)
                if (discard === originalDiscard) discard = null
            }, onCancel = { if (discard === originalDiscard) discard = null })
    }
}

/** The server lists this many conversations at most. */
private const val DIRECT_INBOX_LIMIT = 100
private const val PREVIEW_LIMIT = 160

/** What a draft holds, in one line: its text, or else its file or its reply. */
@Composable
private fun draftText(draft: DirectDraft): String = draft.body.trim().replace('\n', ' ').take(PREVIEW_LIMIT).ifEmpty {
    draft.attachment?.filename ?: stringResource(if (draft.composerReply != null) R.string.dm_draft_reply else R.string.dm_draft_empty)
}

@Composable
private fun draftLine(draft: DirectDraft, unsureLead: Boolean): AnnotatedString {
    val colors = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors
    val unsure = stringResource(R.string.dm_draft_uncertain)
    val lead = stringResource(R.string.dm_draft_lead)
    val text = draftText(draft)
    return buildAnnotatedString {
        if (unsureLead && draft.uncertain) {
            withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)) { append(unsure) }; append(" · ")
        }
        withStyle(SpanStyle(color = colors.signatureText, fontWeight = FontWeight.SemiBold)) { append(lead) }; append(" "); append(text)
    }
}

/** A draft kept on this phone. Discarding is beside the row, not in it, so a tap never throws anything away. */
@Composable
private fun DraftRow(draft: DirectDraft, enabled: Boolean, onOpen: () -> Unit, onDiscard: () -> Unit) {
    val name = draft.name ?: stringResource(R.string.dm_draft_peer, draft.peer)
    val line = draftLine(draft, unsureLead = true)
    val discard = stringResource(R.string.dm_discard_draft_for, name)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ListRow(name, line, "$name, $line", "dm_draft:${draft.peer}", Modifier.weight(1f), enabled = enabled, onClick = onOpen) {
            Pebble(name, draft.peer, size = 48.dp)
        }
        IconButton(onClick = onDiscard, Modifier.padding(end = 4.dp).testTag("dm_draft_discard:${draft.peer}")) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = discard)
        }
    }
}

/** At most one, in this order (lists-restyle.md). The last is neutral: it never says who blocked whom. */
internal enum class PeerState { INACTIVE, BLOCKED_BY_ME, UNAVAILABLE }

internal fun peerState(conversation: DirectConversation): PeerState? = when {
    conversation.available == false -> PeerState.INACTIVE
    conversation.relationship?.blockedByMe == true -> PeerState.BLOCKED_BY_ME
    conversation.relationship?.messagingAvailable == false -> PeerState.UNAVAILABLE
    else -> null
}

/** One conversation. Its state never stops it from opening: the history stays readable and the thread gates sending. */
@Composable
private fun ConversationRow(conversation: DirectConversation, preferences: DisplayPreferences?, draft: DirectDraft?,
    attention: DirectAttention?, enabled: Boolean, onOpen: () -> Unit) {
    val colors = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors
    val name = conversation.peer.username.orEmpty()
    val last = conversation.lastMessage
    val stateText = when (peerState(conversation)) {
        PeerState.INACTIVE -> stringResource(R.string.dm_state_inactive)
        PeerState.BLOCKED_BY_ME -> stringResource(R.string.dm_state_blocked)
        PeerState.UNAVAILABLE -> stringResource(R.string.dm_state_unavailable)
        null -> null
    }
    val preview = (if (last.deleted) stringResource(R.string.conversation_deleted)
        else last.body?.takeIf { it.isNotEmpty() } ?: last.attachment?.name.orEmpty()).replace('\n', ' ').take(PREVIEW_LIMIT)
    val message = if (last.outgoing) stringResource(R.string.dm_outgoing_preview, preview) else preview
    val draftPart = draft?.let { draftLine(it, unsureLead = false) }
    val line = buildAnnotatedString {
        if (stateText != null) { append(stateText); append(" · ") }
        if (draftPart != null) append(draftPart) else append(message)
    }
    val missed = attention?.takeIf { it.ids.isNotEmpty() || it.additionalMayBeRead }
    val spoken = listOfNotNull(name, stateText, (draftPart?.text ?: message).ifEmpty { null },
        listTime(last.createdAt, preferences, spoken = true),
        conversation.unreadCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.dm_unread_count, it, it) },
        missed?.ids?.size?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.dm_local_attention, it, it) },
        stringResource(R.string.dm_additional_read).takeIf { missed?.additionalMayBeRead == true }).joinToString(", ")
    ListRow(name, line, spoken, "dm_conversation:${conversation.peer.id}", time = listTime(last.createdAt, preferences), enabled = enabled, onClick = onOpen,
        badges = if (conversation.unreadCount <= 0) null else ({ CountBadge { Text(unreadText(conversation.unreadCount)) } })) {
        Box {
            Pebble(name, conversation.peer.id, size = 48.dp,
                muted = peerState(conversation).let { it == PeerState.INACTIVE || it == PeerState.BLOCKED_BY_ME })
            if (missed != null) Box(Modifier.align(Alignment.TopEnd).size(14.dp).background(colors.ground, CircleShape).padding(2.dp)
                .background(colors.signature, CircleShape).testTag("dm_row_attention:${conversation.peer.id}"))
        }
    }
}

@Composable
fun DirectThreadScreen(model: DirectThreadViewModel, peer: Long, onRefreshSession: () -> Unit,
    targets: MessageTargetViewModel? = null, obscured: Boolean = false, onProfile: ((Long) -> Boolean)? = null,
    completion: io.github.thiesi.chitchat.feature.completion.CompletionViewModel? = null, completionEntryId: String = "",
    onStopped: ((owner: Any) -> Unit)? = null,
    images: io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel? = null,
    /** Identity only: this nav entry is still the current one (a departure closes its viewer, F4). */
    isEntryCurrent: () -> Boolean = { true }, isCurrentEntry: () -> Boolean = { true }) {
    val session by model.session.collectAsStateWithLifecycle()
    val displayedSession = session
    val connection = model.realtime?.state?.collectAsStateWithLifecycle()?.value?.takeIf { it.generation == session.generation }
    key(peer, session.server, session.generation, session.user?.id, session.user?.sessionVersion) {
        val state by model.state.collectAsStateWithLifecycle()
        LaunchedEffect(peer) { model.open(peer, displayedSession) }
        val paneOwner = remember { Any() } // This screen instance; a late stop can't leave a newer screen's pane.
        DirectLifecycle({ model.foreground(paneOwner) }, { onStopped?.invoke(paneOwner) ?: model.background() }, model::invalidate)
        if (model.belongsTo(displayedSession) && state.peerId == peer) {
            val focus = LocalFocusManager.current
            val attention by model.attention.collectAsStateWithLifecycle()
            val now = rememberSessionNow(session.retryAtMillis)
            val ready = sessionReady(session, now)
            val timeline = rememberLazyListState()
            val received = io.github.thiesi.chitchat.core.ui.rememberReceivedImages(images, paneOwner, completionEntryId, timeline, "direct:", isEntryCurrent)
            var blockConfirm by remember { mutableStateOf(false) }
            var detailsOpen by remember { mutableStateOf(false) }
            var profileDetailsToken by remember { mutableStateOf<Any?>(null) }
            LaunchedEffect(state.scrollRequest) {
                if (state.scrollRequest > 0 && state.messages.isNotEmpty()) timeline.scrollToItem(state.messages.size + 1)
            }
            LaunchedEffect(state.anchor) { state.anchor?.let { anchor ->
                val index = state.messages.indexOfFirst { it.id == anchor.id }
                if (index >= 0) timeline.scrollToItem(index + 1, anchor.offset)
            } }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val lifecycleState by lifecycle.currentStateAsState()
            val window = LocalWindowInfo.current
            var actions by remember { mutableStateOf<MessageActionSelection?>(null) }
            // The request behind a tap in the actions' reaction row: its picker stays away while that one change is on its way.
            var quickReaction by remember { mutableStateOf<DirectReactionRequest?>(null) }
            // Only for that change: what follows in the picker (checking the history, a fresh choice) is the picker's own.
            LaunchedEffect(quickReaction) { if (quickReaction != null) { model.state.first { !it.busy }; quickReaction = null } }
            var replyOptions by remember { mutableStateOf<ComposerReply?>(null) }
            var focusReply by remember { mutableStateOf<ComposerReply?>(null) }
            val composerFocus = remember { FocusRequester() }
            val androidContext = LocalContext.current
            val attach = remember { DirectAttachmentControls() }
            // The full-screen viewer is a modal too: no read proof and no typing while it's open (TL, F4).
            val viewerEntry = images?.viewer?.state?.collectAsStateWithLifecycle()?.value?.entry
            val viewerOpen = viewerEntry != null && viewerEntry == completionEntryId
            // Reporting R2: this conversation's own report (its form or follow-up sheet) is a modal too.
            val reportOrigin = io.github.thiesi.chitchat.feature.reports.ReportOrigin.Direct(peer)
            val reportModal = io.github.thiesi.chitchat.feature.reports.reportModalOpen(reportOrigin)
            val reports = io.github.thiesi.chitchat.feature.reports.LocalReports.current
            val composerDialog = reportModal || actions != null || replyOptions != null || state.authorDialog != null || state.reactionDialog != null ||
                attach.modalOpen || state.attachmentReview != null || viewerOpen ||
                io.github.thiesi.chitchat.core.ui.LocalFileTransfers.current?.dialogOpen == true
            fun paneInteractive() = isCurrentEntry() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                !obscured && !blockConfirm && !detailsOpen
            fun interactive() = paneInteractive() && model.state.value.authorDialog == null && model.state.value.reactionDialog == null
            val checkAuthorHistory: (DirectAuthorUnknown) -> Unit = { original ->
                if (interactive()) model.checkAuthorHistory(displayedSession, original)
            }
            val checkReactionHistory: (DirectReactionUnknown) -> Unit = { original ->
                if (interactive() && actions == null && replyOptions == null)
                    model.checkReactionHistory(displayedSession, original)
            }
            fun openReactions(message: DirectMessage) {
                if (interactive() && actions == null && replyOptions == null && model.beginReactions(displayedSession, peer, message))
                    focus.clearFocus()
            }
            fun openActions(message: DirectMessage) {
                if (interactive() && actions == null && replyOptions == null && model.canUseMessage(displayedSession, peer, message)) {
                    focus.clearFocus(); actions = MessageActionSelection(message.id)
                }
            }
            val selectedReply = state.composerReply
            val original = selectedReply?.let { choice -> state.messages.firstOrNull { it.id == choice.messageId } }
            val replyTitle = if (original != null && !original.deleted)
                stringResource(R.string.composer_reply_author, original.sender.username ?: stringResource(R.string.conversation_unknown_user))
                else stringResource(R.string.composer_reply_id, selectedReply?.messageId ?: 0)
            val replyPreview = when {
                original?.deleted == true -> stringResource(R.string.conversation_deleted)
                original == null -> stringResource(R.string.composer_reply_not_visible)
                else -> messageExcerpt(original.body.orEmpty())
            }
            fun showReplyOptions(choice: ComposerReply) {
                if (interactive() && actions == null && replyOptions == null && model.state.value.composerReply === choice) {
                    focus.clearFocus(); replyOptions = choice
                }
            }
            LaunchedEffect(state.composerReply, obscured, lifecycleState, state.authorDialog, state.reactionDialog, state.busy) {
                if (replyOptions != null && replyOptions !== state.composerReply) replyOptions = null
                if (obscured || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    actions = null; replyOptions = null; focusReply = null; detailsOpen = false; blockConfirm = false
                    // Navigation/background retires a private proposal, never an active POST.
                    model.state.value.authorDialog?.let { if (!model.state.value.busy) model.dismissAuthor(it.request) }
                    model.state.value.reactionDialog?.let { if (!model.state.value.busy) model.dismissReactions(it.request) }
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
            LaunchedEffect(state.messages, state.busy, state.stale, state.latestWindow, obscured, composerDialog, detailsOpen, blockConfirm, lifecycle, lifecycleState) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    snapshotFlow {
                        val info = timeline.layoutInfo
                        val readable = canAcknowledgeVisibleRead(lifecycleState, window.isWindowFocused,
                            !obscured && !composerDialog && !detailsOpen && !blockConfirm)
                        val visible = info.visibleItemsInfo.filter { it.offset < info.viewportEndOffset && it.offset + it.size > info.viewportStartOffset }
                        val first = visible.firstOrNull { (it.key as? String)?.startsWith("direct:") == true }
                        val anchor = first?.let { DirectAnchor((it.key as String).substringAfter(':').toLong(), -it.offset) }
                        val newest = state.messages.lastOrNull()?.id
                        val last = visible.firstOrNull { it.key == "direct:$newest" }
                        val incoming = visible.mapNotNull { (it.key as? String)?.removePrefix("direct:")?.toLongOrNull() }
                            .filter { id -> state.messages.any { it.id == id && !it.outgoing } }.toSet()
                        DirectViewport(anchor, incoming.takeIf { readable }.orEmpty(),
                            newest.takeIf { readable && last != null && isReadEdgeVisible(last.offset, last.size, info.viewportStartOffset, info.viewportEndOffset) },
                            readable && !timeline.canScrollForward)
                    }.distinctUntilChanged().collect { model.viewport(it.anchor, it.incoming, it.newest, it.edge) }
                }
            }
            val dmDrafts by model.drafts.collectAsStateWithLifecycle()
            val attachPolicy = session.attachmentPolicy
            val attachAvailable = attachAvailability(attachPolicy)
            // #496: only while this account may upload; a file already attached keeps its card (Send, Remove).
            val attachVisible = session.user?.guest == false && session.uploadsAllowed == true && attachPolicy != AttachmentPolicy.Unavailable &&
                state.context?.let { it.relationship.messagingAvailable && it.mutedEverywhere == null } == true
            // The drafts flow is the recomposition signal; the VM's actual-entry query is the authority.
            val attachment = dmDrafts[peer]?.attachment?.let { model.visibleAttachment(displayedSession, peer, isCurrentEntry) }
            val longCaption = attachment != null && captionTooLong(state.draft)
            val attachmentFacts = attachment?.let { it.cardFacts(model.attachmentPolicyObservation(displayedSession, peer, it, isCurrentEntry), longCaption) }
            LaunchedEffect(attachAvailable) {
                if (attachAvailable == AttachAvailability.AVAILABLE) { attach.invalidChecked = false
                    if (attach.notice?.outcome != true) attach.notice = null }
            }
            val attachSettled = lifecycleState.isAtLeast(Lifecycle.State.STARTED) && model.canBeginAttachment()
            // Display gate only; sendAttachment rechecks the original entry, slot, READY bytes, disclosure and policy.
            val attachmentSendable = attachment?.phase == DirectAttachmentPhase.READY && !longCaption && ready && attachSettled &&
                attachmentFacts?.observation.let { it == AttachmentPolicyObservation.Unadvertised || it == AttachmentPolicyObservation.WithinAdvertisedFacts }
            // A confirmed upload adopts its canonical row only through a fresh actual entry; never a resend.
            LaunchedEffect(attachment, attachSettled, state.busy) {
                val confirmed = attachment?.takeIf { it.phase == DirectAttachmentPhase.CONFIRMED } ?: return@LaunchedEffect
                if (lifecycleState.isAtLeast(Lifecycle.State.STARTED) && !state.busy)
                    model.adoptConfirmedAttachment(displayedSession, peer, confirmed, isCurrentEntry)
            }
            val attachCannotWait = !attachVisible || attachAvailable != AttachAvailability.AVAILABLE || state.uncertainSend || state.uncertainBlock
            DirectAttachmentHost(attach, model, displayedSession, peer, completionEntryId, isCurrentEntry,
                interactive = { interactive() && actions == null && replyOptions == null }, settled = attachSettled, waitingCanEnd = attachCannotWait)
            io.github.thiesi.chitchat.feature.share.SharedContentHost(io.github.thiesi.chitchat.core.share.ShareTarget.Person(peer), attach,
                draftState = state, entered = state.peerId == peer && (state.context != null || (state.error != null && !state.busy))) { text ->
                isCurrentEntry() && model.updateDraft(displayedSession, peer, io.github.thiesi.chitchat.core.share.draftWithShared(model.state.value.draft, text))
            }
            fun onAttach() {
                if (!interactive() || actions != null || replyOptions != null) return
                when (attachAvailable) {
                    AttachAvailability.SERVER_OFF -> attach.notice = AttachNotice.SERVER_OFF
                    AttachAvailability.SETTINGS_UNREADABLE -> attach.notice = AttachNotice.SETTINGS_UNREADABLE
                    AttachAvailability.AVAILABLE -> {
                        if (!model.canBeginAttachment()) return
                        val current = model.visibleAttachment(displayedSession, peer, isCurrentEntry)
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
                AttachmentCard(facts, enabled = !obscured && !composerDialog && (!state.sending || original.phase == DirectAttachmentPhase.UPLOADING),
                    onRemove = original.takeIf { it.removable() }?.let { { if (interactive() && actions == null && replyOptions == null)
                        model.removeAttachment(displayedSession, peer, it, isCurrentEntry) } },
                    onSendAnyway = original.takeIf { it.phase == DirectAttachmentPhase.PRIVACY_CHOICE }?.let { { if (interactive() &&
                        actions == null && replyOptions == null) model.prepareOriginalPhoto(displayedSession, peer, it, isCurrentEntry) } },
                    // #442 (f): a local refusal of the upload reads as the text send's does on this screen (refreshShown, PL).
                    localRefusalText = { directError(it) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                    unknownActions = original.takeIf { it.phase == DirectAttachmentPhase.UNKNOWN }?.let { unknown -> {
                        TextButton(onClick = { if (interactive() && actions == null && replyOptions == null)
                            model.checkAttachmentHistory(displayedSession, peer, completionEntryId, unknown, isCurrentEntry) },
                            enabled = ready && !state.busy && !obscured && state.attachmentReview == null,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("attachment_card_check_history")) {
                            Text(stringResource(R.string.attach_check_history))
                        }
                    } },
                    onCancel = original.takeIf { it.phase == DirectAttachmentPhase.UPLOADING && it.transfer?.fullBodyReported != true }?.let { {
                        if (isCurrentEntry() && !obscured) model.cancelAttachmentUpload(displayedSession, peer, it, isCurrentEntry) } }, maxHeight = cardLimit)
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
                    if (rateFit.hidden && rateComposerFocused && !composerDialog && !detailsOpen && !blockConfirm && !obscured) rateKeyboard?.hide()
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxHeight < 240.dp
                // #323b refinement: the timeline's measured height, for the wait line's fit decision.
                // The fit decision's window: width, the height above the keyboard, font scale, and the reply chip's and the
                // attachment card's or notices' presence (layout, never draft content).
                val rateBoxWidth = maxWidth
                val rateWindow = listOf(maxWidth, maxHeight, androidx.compose.ui.platform.LocalDensity.current.fontScale,
                    selectedReply != null, attachment != null || attach.notice != null || attach.picked != null)
                val replyInline = compact
                val replyControl: @Composable (Boolean) -> Unit = { inline -> selectedReply?.let { choice ->
                    ComposerReplyControl(inline, replyTitle, replyPreview, !state.sending && !obscured && !composerDialog,
                        onOptions = { showReplyOptions(choice) }, onCancel = {
                            if (interactive() && actions == null && replyOptions == null) model.cancelReply(displayedSession, peer, choice)
                        })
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
                val completionSource=profileDetailsToken
                val completionPeerName=state.context?.peer?.username.orEmpty()
                fun completionAllowed(): Boolean {
                    val current=model.state.value;val owner=model.session.value
                    return isCurrentEntry() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        (window.isWindowFocused || detailsOpen && completionSource!=null && profileDetailsToken===completionSource) &&
                        !obscured && !blockConfirm && actions==null && replyOptions==null && model.belongsTo(displayedSession) &&
                        current.peerId==peer && current.context?.peer?.username==completionPeerName && current.loaded &&
                        !current.busy && !current.stale && !current.sending && current.authorDialog==null && current.reactionDialog==null &&
                        model.canEditDraft() && !owner.busy && !owner.refreshRequired && !owner.storageWarning && System.currentTimeMillis()>=owner.retryAtMillis
                }
                val completionComposer=io.github.thiesi.chitchat.feature.completion.rememberComposerCompletion(completion,displayedSession,
                    io.github.thiesi.chitchat.feature.completion.CompletionTarget.Direct(peer,completionPeerName),completionEntryId,state.draft,
                    currentBody={ model.state.value.takeIf { model.belongsTo(displayedSession) && it.peerId==peer }?.draft },
                    canEdit={ fromDetails -> if (fromDetails) completionAllowed() && detailsOpen && completionSource!=null && profileDetailsToken===completionSource
                        else interactive() && actions==null && replyOptions==null },canOffer=::completionAllowed,
                    write={ model.updateDraft(displayedSession,peer,it) },
                    onTextChanged={ model.typing?.input(displayedSession,TypingTarget.Direct(peer),hasTypingContent(it)) },inlineChoices=inlineCompletion && !detailsOpen)
                io.github.thiesi.chitchat.feature.status.ReportScreenStatus(syncing = false, stale = state.stale && state.loaded)
                io.github.thiesi.chitchat.core.ui.ReportConversationBar(completionEntryId, name = state.context?.peer?.takeIf { it.id == peer }?.username,
                    subtitle = stringResource(R.string.dm_bar_privacy), identity = peer, room = false,
                    onDetails = { if (!detailsOpen) profileDetailsToken = Any(); detailsOpen = true })
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // #364 (PL, TL): with the keyboard down, the header yields the wait line's shortfall.
                    if (!compact) io.github.thiesi.chitchat.core.ui.BoundedHeader(
                        io.github.thiesi.chitchat.core.ui.rateHeaderCap(rateFit, headerLimit, headerNatural),
                        Modifier.onSizeChanged { size ->
                            rateFit.headerGiven = if (rateFit.headerYield > 0) (headerNatural - size.height).coerceAtLeast(0) else 0
            },
            // The header's natural height (its content, or its limit when the content overflows), tagged with the
            // window of this layout pass: known without restoring its cap (no visible jump, PL; TL's tag).
                        onContentHeight = { content -> headerContent = content }) {
                        // The name and "Not end-to-end encrypted" stand in the top bar; how long messages are kept is in Details.
                        ThreadFeedback(model, state, attention[peer], ready, onAuthorCheck = checkAuthorHistory,
                            onReactionCheck = checkReactionHistory)
                    }
                    io.github.thiesi.chitchat.core.ui.TransferNotice(Modifier.padding(horizontal = 16.dp))
                    // Reporting R2: this conversation's report lines (PL).
                    io.github.thiesi.chitchat.feature.reports.ReportNotices(reportOrigin, io.github.thiesi.chitchat.feature.reports.ReportPlace.Direct, Modifier.padding(horizontal = 16.dp))
                    val rateLimit = state.sendLimit
                    // #323b (PL, TL): the timeline's block holds the typing line and the persistent wait line with their own top
                    // spacing, so the always-present (zero-height when empty) wait line adds no gap; spacing is unchanged otherwise.
                    // At least 1dp (TL, run 45244641951): squeezed to 0, the hidden 1dp strip had zero size and announced nothing.
                    Column(Modifier.weight(1f).fillMaxWidth().heightIn(min = 1.dp)) {
                    // Each message with its place, as one list, for the reason in ConversationScreen.
                    val rows = remember(state.messages, state.unreadDividerId, state.highlightedMessageId) {
                        val messages = state.messages
                        messages.zip(transcriptPlaces(messages.map { TranscriptItem(it.sender.id, it.createdAt,
                            alone = it.deleted || it.id == state.highlightedMessageId, startsSection = it.id == state.unreadDividerId) },
                            java.time.ZoneId.systemDefault()))
                    }
                    // The newest message isn't the last one here, so the way back to it stays even at the end of the list.
                    val elsewhere = state.newerAvailable || !state.latestWindow
                    val newestInView = rememberInView(timeline, "direct:${state.messages.lastOrNull()?.id}")
                    StayAtEnd(timeline)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(Modifier.fillMaxSize().rateFitTimeline(rateFit, rateWindow).testTag("dm_timeline"), timeline,
                        contentPadding = PaddingValues(horizontal = 16.dp)) {
                        item("older") { if (state.mayHaveOlder) TextButton(onClick = model::older, enabled = !state.busy && !state.stale) {
                            Text(stringResource(R.string.conversation_older))
                        }
                        else if (state.firstLoadPlaceholders) io.github.thiesi.chitchat.core.ui.LoadingBubbles(Modifier.padding(top = 8.dp)) }
                        if (state.loaded && state.messages.isEmpty()) item("empty") {
                            Text(when {
                                !state.latestWindow || state.newerAvailable -> stringResource(R.string.dm_empty_range)
                                state.mayHaveOlder -> stringResource(R.string.dm_empty_page)
                                else -> stringResource(R.string.dm_empty, state.context?.peer?.username ?: stringResource(R.string.conversation_unknown_user))
                            })
                        }
                        items(rows, key = { (message, _) -> "direct:${message.id}" }) { (message, place) ->
                            val highlighted = state.highlightedMessageId == message.id
                            val canReact = interactive() && actions == null && replyOptions == null &&
                                model.canBeginReactions(displayedSession, peer, message)
                            val bubbleLimit = io.github.thiesi.chitchat.core.ui.bubbleMaxWidthDp(rateBoxWidth.value, gutter = false,
                                androidx.compose.ui.platform.LocalDensity.current.fontScale).dp
                            Column(Modifier.fillMaxWidth().testTag("direct:${message.id}")
                                .then(if (highlighted) Modifier.semantics { selected = true } else Modifier).transcriptSpacing(place),
                                horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start) {
                                place.day?.let { DaySeparator(it, state.context?.display) }
                                if (message.id == state.unreadDividerId) NewMessagesLine()
                                if (highlighted) RequestedMessageMarker(message.id)
                                DirectMessageBubble(message, state.context, place, highlighted, bubbleLimit, targets?.let { coordinator -> { id ->
                                    if (interactive() && actions == null && replyOptions == null) {
                                        focus.clearFocus()
                                        coordinator.load(displayedSession, MessageTarget.DirectMessage(peer, id))
                                    }
                                    Unit
                                } }, onActions = { openActions(message) }, shortcuts = listOfNotNull(
                                    MessageShortcut(stringResource(R.string.room_reactions)) { openReactions(message) }.takeIf { canReact }),
                                    received = received)
                                ReactionChips(message.reactions, displayedSession.user?.id ?: 0, "dm_reaction:${message.id}", enabled = canReact,
                                    onClick = { openReactions(message) })
                            }
                        }
                        item("end") {
                            io.github.thiesi.chitchat.feature.status.OfflineLiveEdgeCaption(
                                connection?.phase == RealtimePhase.OFFLINE && state.loaded && state.latestWindow)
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
                    TypingStatus(model.typing, session, TypingTarget.Direct(peer),
                        viewing = state.loaded && !state.stale && !blockConfirm && !detailsOpen && !composerDialog && !obscured && state.context?.relationship?.messagingAvailable == true,
                        publishing = ready && !composerDialog && !detailsOpen && !blockConfirm && !obscured && model.canSend(), modifier = Modifier.padding(top = 6.dp))
                    // #323b (PL amendment): the send's own wait, directly above the composer block (above the reply chip),
                    // outside the top block, full text in every layout; the timeline gives up the space.
                    // PL refinement: the full line only where the timeline keeps one 48dp row beside it, else the short
                    // form here and the full line first in Details; decided per notice and window, never per draft.
                    io.github.thiesi.chitchat.core.ui.RateWaitSlot(rateFit, session, rateLimit, R.string.rate_wait_messages,
                        R.string.rate_wait_messages_unknown, rateWindow, rateBoxWidth - 24.dp, 6.dp,
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp), parity = state.sendLimitRepeats % 2 == 1,
                        // TL and PL (#364): hidden only while the keyboard is up; with it down the line always shows.
                        hiddenAllowed = androidx.compose.foundation.layout.WindowInsets.ime
                            .getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0, headerAllowance = headerAllowance)
                    }
                    io.github.thiesi.chitchat.core.ui.ReceivedViewerHost(received, settled = state.loaded && !state.busy) { id ->
                        state.messages.firstOrNull { it.attachment?.id == id && !it.deleted }?.let { message ->
                            Triple(message.sender.username ?: stringResource(R.string.conversation_unknown_user),
                                messageTime(message.createdAt, state.context?.display), message.body)
                        }
                    }
                    if (!replyInline) replyControl(false)
                    if (!compact) { attachNotices(headerLimit * 0.5f); attachmentCard(headerLimit * 0.5f) }
                    if (inlineCompletion && !detailsOpen) io.github.thiesi.chitchat.feature.completion.CompletionSuggestions(completionComposer)
                    // Send when back online (S4b): the draft waits only while this conversation stays on screen.
                    if (state.waitingToSend) io.github.thiesi.chitchat.core.ui.WaitingToSendNotice(stringResource(R.string.dm_waiting_to_send)) {
                        if (interactive()) model.cancelWaiting()
                    }
                    // One pinned block: a single row, or the field alone above Details/Attach/Send when narrow (P-216).
                    ComposerLayout(Modifier.fillMaxWidth().heightIn(max = composerLimit).padding(horizontal = if (compact) 4.dp else 12.dp, vertical = 4.dp),
                        leading = {
                        run {
                            val context = state.context
                            val profileSource = profileDetailsToken
                            DirectPrivacyNotice(context?.privacy, if (completionComposer.choice!=null) R.string.completion_details else R.string.dm_details, compact = true,
                                expanded = detailsOpen, onExpandedChange = {
                                    if (it && !detailsOpen) profileDetailsToken = Any()
                                    if (!it) profileDetailsToken = null
                                    detailsOpen = it
                                },
                                uncertain = state.uncertainSend || state.uncertainRead || state.uncertainBlock ||
                                    state.authorUnknown != null || state.reactionUnknown != null,
                                failed = state.error != null || state.validation != null || state.readError != null ||
                                    (compact && attachmentFacts?.needsAttention == true),
                                needsAttention = (compact && (attachmentFacts != null || attach.notice != null || attach.picked != null)) ||
                                    completionComposer.choice!=null || state.stale || state.error != null || state.validation != null || state.newerAvailable ||
                                    state.uncertainSend || state.uncertainRead || state.readError != null || state.uncertainBlock ||
                                    state.authorUnknown != null || state.authorLimit || state.authorNotice != null ||
                                    state.reactionUnknown != null || state.reactionLimit || state.reactionNotice != null ||
                                    attention[peer] != null || state.draftLimit || !model.canEditDraft() || rateFit.hidden ||
                                    context?.relationship?.messagingAvailable == false || context?.mutedEverywhere != null || !ready ||
                                    connection?.let { it.phase != RealtimePhase.LIVE || it.broadcasts.any { it.roomId == null } } == true,
                                peer = context?.peer, rows = { dismiss ->
                                    if (onProfile != null && context != null) SheetRow(R.drawable.ic_nav_you, stringResource(R.string.profile_open), {
                                        val current = model.state.value
                                        // Details is the producer modal. Keep it until the root accepts the exact peer.
                                        if (detailsOpen && profileSource != null && profileDetailsToken === profileSource &&
                                            isCurrentEntry() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                                            !obscured && model.belongsTo(displayedSession) && current.peerId == peer &&
                                            current.context === context && !current.busy && !current.stale &&
                                            current.authorDialog == null && current.reactionDialog == null && onProfile(peer)) {
                                            dismiss(); focus.clearFocus()
                                        }
                                    }, "dm_profile", enabled = ready && !state.busy && !state.stale && !obscured)
                                    SheetRow(R.drawable.ic_arrow_down, stringResource(R.string.dm_latest), { dismiss(); model.latest() }, "dm_details_latest",
                                        enabled = ready && !state.busy)
                                    SheetRow(R.drawable.ic_refresh, stringResource(R.string.dm_refresh), { dismiss(); model.refresh() }, "dm_details_refresh",
                                        enabled = ready && !state.busy)
                                    if (context != null) SheetRow(R.drawable.ic_block, stringResource(if (context.relationship.blockedByMe) R.string.dm_unblock
                                        else R.string.dm_block), { dismiss(); blockConfirm = true }, "dm_details_block",
                                        enabled = ready && !state.busy && !state.uncertainBlock, destructive = !context.relationship.blockedByMe)
                                }) { dismiss ->
                                // PL refinement: when the composer shows the short wait line or none, the full line comes first here (silent).
                                if (rateFit.detailsFirst) state.sendLimit?.let { limit ->
                                    io.github.thiesi.chitchat.core.ui.RateWaitLine(session, limit, R.string.rate_wait_messages,
                                        R.string.rate_wait_messages_unknown, Modifier.fillMaxWidth())
                                }
                                if (connection != null) {
                                    io.github.thiesi.chitchat.feature.status.StatusSlot(session, connection, model.realtime::retry, onRefreshSession, onRefreshSession,
                                        syncing = session.busy, stale = state.stale && state.loaded)
                                    io.github.thiesi.chitchat.feature.realtime.AnnouncementCard(connection, model.realtime::dismissBroadcast, roomId = null)
                                } else io.github.thiesi.chitchat.feature.status.StatusSlot(session, null, {}, onRefreshSession, onRefreshSession,
                                    syncing = session.busy, stale = state.stale && state.loaded, connection = false)
                                if (compact) { attachNotices(androidx.compose.ui.unit.Dp.Infinity); attachmentCard(androidx.compose.ui.unit.Dp.Infinity) }
                                if (completionComposer.choice!=null) {
                                    Text(stringResource(R.string.completion_title))
                                    io.github.thiesi.chitchat.feature.completion.CompletionSuggestions(completionComposer,fromDetails=true,onAccepted={
                                        if (detailsOpen && profileSource!=null && profileDetailsToken===profileSource) dismiss()
                                    })
                                }
                                ThreadFeedback(model, state, attention[peer], ready, true, dismiss, checkAuthorHistory, checkReactionHistory)
                            }
                        }
                        if (replyInline) replyControl(true)
                        }, field = {
                        MessageInput(completionComposer.value, completionComposer::input,
                            !state.sending && model.canEditDraft() && !composerDialog && !obscured,
                            stringResource(if (attachment != null) R.string.attach_caption else R.string.dm_message), compact, Modifier.onPreInterceptKeyBeforeSoftKeyboard(completionComposer::key).onPreviewKeyEvent(completionComposer::navigationKey).focusRequester(composerFocus).onFocusChanged { rateComposerFocused = it.hasFocus }.testTag("dm_composer"),
                            // Waiting text is read-only (selectable, normal ink), not a disabled field.
                            readOnly = state.waitingToSend)
                        }, trailing = {
                        if (attachVisible) AttachButton(attachAvailable, enabled = !obscured && !composerDialog && !detailsOpen && !blockConfirm &&
                            !state.sending && (attachAvailable != AttachAvailability.AVAILABLE || (ready && model.canBeginAttachment() &&
                                attachment?.removable() != false)), onClick = ::onAttach, modifier = Modifier.testTag("dm_attach"))
                        MessageSendButton(stringResource(when { state.waitingToSend -> R.string.send_waiting_label
                            state.sending -> R.string.conversation_sending; else -> R.string.dm_send }),
                            onClick = { if (interactive() && actions == null && replyOptions == null) {
                                val file = model.visibleAttachment(displayedSession, peer, isCurrentEntry)
                                if (file == null) model.send(displayedSession, peer)
                                else if (file === attachment && file.phase == DirectAttachmentPhase.READY)
                                    model.sendAttachment(displayedSession, peer, completionEntryId, file, isCurrentEntry)
                            } },
                            enabled = !composerDialog && !detailsOpen && !blockConfirm && !obscured && (attachmentSendable ||
                                (ready && model.canSend() && state.draft.phpTrim().isNotEmpty()) ||
                                (attachment == null && model.canWaitToSend())),
                            // Waiting shows the clock glyph, not progress: nothing has been attempted yet.
                            sending = state.sending || state.waitingToSend, modifier = Modifier.testTag("dm_send").then(
                                // #323b (PL, TL): Send reads the wait on focus (no live region); see rateWaitState.
                                Modifier.rateWaitState(io.github.thiesi.chitchat.core.ui.rateWaitSpoken(session, state.sendLimit, R.string.rate_wait_messages,
                                    R.string.rate_wait_messages_unknown))),
                            progress = attachment == null && !state.waitingToSend)
                    })
                }
            }
            model.visibleAttachmentReview(displayedSession, peer, completionEntryId, isCurrentEntry)?.takeIf { paneInteractive() }?.let { review ->
                AttachmentReviewDialog(review.phase.shared(),
                    review.evidence.map { AttachmentEvidenceRow(it, it.filename, messageTime(it.sentAt, state.context?.display)) },
                    review.error?.let { directError(it, refreshShown = false) }, ready && !state.busy && review.phase != DirectAttachmentReviewPhase.CHECKING,
                    onConfirm = { key -> (key as? DirectAttachmentEvidence)?.let {
                        model.confirmAttachmentEvidence(displayedSession, peer, completionEntryId, review, it, isCurrentEntry) } },
                    onReject = { model.rejectAttachmentEvidence(displayedSession, peer, completionEntryId, review, isCurrentEntry) },
                    onAccept = { model.acceptAttachmentDuplicateRisk(displayedSession, peer, completionEntryId, review, isCurrentEntry) },
                    onCheckAgain = { model.visibleAttachment(displayedSession, peer, isCurrentEntry)?.let {
                        model.checkAttachmentHistory(displayedSession, peer, completionEntryId, it, isCurrentEntry) } },
                    onClose = { model.closeAttachmentReview(displayedSession, peer, completionEntryId, review, isCurrentEntry) })
            }
            actions?.let { request ->
                val message = state.messages.firstOrNull { it.id == request.messageId }
                val available = message != null && model.canUseMessage(displayedSession, peer, message)
                val links = remember(message) { message?.body?.let { messageLinks(it) }.orEmpty() }
                MessageActions(attachment = message?.attachment?.let { io.github.thiesi.chitchat.core.media.AttachmentRef(it, direct = true) },
                    available = available, about = message?.let { stringResource(R.string.conversation_author_time,
                        it.sender.username ?: stringResource(R.string.conversation_unknown_user), messageTime(it.createdAt, state.context?.display)) },
                    edited = message?.editedAt != null, canReply = message?.let { model.canReplyTo(displayedSession, peer, it) } == true,
                    canCopy = !message?.body.isNullOrEmpty(), onReply = {
                        if (actions === request && interactive() && message != null && model.replyTo(displayedSession, peer, message)) {
                            actions = null; focusReply = model.state.value.composerReply
                        }
                    }, onCopy = {
                        if (actions === request && interactive() && message != null && model.canUseMessage(displayedSession, peer, message)) {
                            message.body?.takeIf { it.isNotEmpty() }?.let { copyMessage(androidContext, it) }
                            actions = null
                        }
                    }, onDismiss = { if (actions === request) actions = null },
                    onEdit = message?.takeIf { it.sender.id == displayedSession.user?.id && it.canEdit }?.let { original -> {
                        if (actions === request && interactive() && model.beginAuthor(displayedSession, peer, original, AuthorChangeKind.EDIT)) actions = null
                    } }, canEdit = message?.let { model.canBeginAuthor(displayedSession, peer, it, AuthorChangeKind.EDIT) } == true,
                    onDelete = message?.takeIf { it.sender.id == displayedSession.user?.id && it.canDelete }?.let { original -> {
                        if (actions === request && interactive() && model.beginAuthor(displayedSession, peer, original, AuthorChangeKind.DELETE)) actions = null
                    } }, canDelete = message?.let { model.canBeginAuthor(displayedSession, peer, it, AuthorChangeKind.DELETE) } == true,
                    onReactions = message?.let { original -> {
                        if (actions === request && interactive() &&
                            model.beginReactions(displayedSession, peer, original)) {
                            actions = null; focus.clearFocus()
                        }
                    } }, canReact = message?.let { model.canBeginReactions(displayedSession, peer, it) } == true,
                    quickReactions = message?.takeIf { !it.deleted }?.let { original -> io.github.thiesi.chitchat.core.ui.QuickReactions(original.reactions,
                        displayedSession.user?.id ?: 0, model.canBeginReactions(displayedSession, peer, original)) { emoji, selected ->
                        // One explicit Add or Remove through the picker's own path. The picker shows only if it can't be done at once.
                        if (actions === request && interactive() && model.beginReactions(displayedSession, peer, original)) {
                            actions = null; focus.clearFocus()
                            model.state.value.reactionDialog?.request?.let { quickReaction = it; model.setReaction(it, emoji, selected) }
                        }
                    } }, excerpt = message?.body,
                    links = links, onOpenLink = { target ->
                        if (actions === request && interactive() && message != null &&
                            model.canUseMessage(displayedSession, peer, message) && links.any { it.target == target }) {
                            openMessageLink(androidContext, target)
                        }
                    },
                    // Reporting R2 (P-160): only messages you received, never deleted; text or an attachment (TL).
                    onReport = message?.takeIf { reports != null && io.github.thiesi.chitchat.core.reports.canReportMessage(direct = true,
                        own = it.outgoing, deleted = it.deleted, system = false, hasBody = !it.body.isNullOrBlank(),
                        hasAttachment = it.attachment != null) }?.let { original -> {
                        if (actions === request && interactive()) {
                            actions = null
                            reports?.request(io.github.thiesi.chitchat.core.reports.ReportTarget.DirectMessage(original.id), reportOrigin)
                        }
                    } })
            }
            io.github.thiesi.chitchat.feature.reports.ReportHost(reportOrigin, io.github.thiesi.chitchat.feature.reports.ReportPlace.Direct,
                subject = { target ->
                    (target as? io.github.thiesi.chitchat.core.reports.ReportTarget.DirectMessage)?.let { t -> state.messages.firstOrNull { it.id == t.messageId } }
                        ?.let { m -> io.github.thiesi.chitchat.feature.reports.ReportSubject(m.sender.username.orEmpty(), io.github.thiesi.chitchat.feature.reports.reportExcerpt(m.body, m.attachment), m.attachment != null) }
                },
                // The follow-up only where Block applies: a known relationship and a peer not yet blocked (PL).
                // R3: a person report from this thread's card is the peer's, and gets the same Block; any other person none.
                followUp = { reported ->
                    val context = state.context
                    val person = reported.target as? io.github.thiesi.chitchat.core.reports.ReportTarget.Person
                    if (context == null || context.relationship.blockedByMe || person != null && person.userId != peer) null
                    else io.github.thiesi.chitchat.feature.reports.ReportFollowUp(context.peer.username.orEmpty(), direct = true) { blockConfirm = true }
                })
            state.authorDialog?.takeIf { paneInteractive() }?.let { dialog ->
                val request = dialog.request
                val pending = state.authorUnknown?.takeIf { it.peerId == peer && it.messageId == request.original.id && it.kind == request.kind }
                DirectAuthorChangeDialog(dialog, model.authorTargetCurrent(request), model.authorAvailable(request), state.busy,
                    onChange = { if (paneInteractive()) model.updateAuthorBody(request, it) },
                    onConfirm = { if (paneInteractive()) when {
                        pending != null -> model.checkAuthorHistory(displayedSession, pending)
                        dialog.checked -> model.reviewAuthorProposal(request)
                        else -> model.submitAuthor(request)
                    } }, onDismiss = { if (isCurrentEntry()) model.dismissAuthor(request) }, pending = pending,
                    canConfirm = when {
                        pending != null -> ready && !state.busy
                        dialog.checked -> model.canReviewAuthor(request)
                        else -> model.authorAvailable(request)
                    }, currentPreview = model.authorCurrentPreview(request), error = state.error?.let { directError(it, refreshShown = false) },
                    // #323b2: never on the Check history path (PL).
                    rateLine = { slot -> if (pending == null) io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(displayedSession,
                mutationNotice(displayedSession, state.mutationLimit, io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_MUTATION),
                R.string.rate_wait_mutations, R.string.rate_wait_mutations_unknown, "author_rate_line", parity = state.mutationLimitRepeats % 2 == 1,
                drawnPadding = slot.padding, modifier = slot.modifier, onShown = slot.onShown) })
            }
            state.reactionDialog?.takeIf { paneInteractive() && !(state.busy && quickReaction === it.request) }?.let { dialog ->
                val request = dialog.request
                val current = model.reactionCurrentRow(request)
                val pending = state.reactionUnknown?.takeIf { it.peerId == peer && it.messageId == request.original.id }
                MessageReactionPicker(request, request.original.id, current?.reactions, current?.deleted == true,
                    displayedSession.user?.id ?: 0, state.busy, dialog.checked,
                    current != null && current !== request.original, pending?.messageId,
                    "dm_reactions_dialog", "dm_reaction_choices", ready && !state.busy,
                    model.canReviewReactions(request), state.error?.let { directError(it, refreshShown = false) },
                    canChoose = { emoji, desired -> paneInteractive() && model.canSetReaction(request, emoji, desired) },
                    onChoose = { emoji, desired -> if (paneInteractive()) model.setReaction(request, emoji, desired) },
                    onCheck = { if (paneInteractive() && pending != null) model.checkReactionHistory(displayedSession, pending) },
                    onReview = { if (paneInteractive()) model.reviewReactions(request) },
                    onDismiss = { if (isCurrentEntry()) model.dismissReactions(request) },
                    rateLine = { slot -> if (pending == null) io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(displayedSession,
                mutationNotice(displayedSession, state.mutationLimit, io.github.thiesi.chitchat.core.session.RateBudget.DIRECT_MESSAGE_MUTATION),
                R.string.rate_wait_mutations, R.string.rate_wait_mutations_unknown, "reaction_rate_line", parity = state.mutationLimitRepeats % 2 == 1,
                drawnPadding = slot.padding, modifier = slot.modifier, onShown = slot.onShown) })
            }
            replyOptions?.let { choice ->
                val current = state.composerReply === choice
                ComposerReplyOptions(if (current) replyTitle else stringResource(R.string.composer_reply_id, choice.messageId),
                    if (current) replyPreview else stringResource(R.string.composer_reply_not_visible), current && !state.sending,
                    onOpenOriginal = targets?.takeIf { current && ready && !state.busy }?.let { coordinator -> {
                        if (replyOptions === choice && interactive() && model.state.value.composerReply === choice) {
                            replyOptions = null; focus.clearFocus()
                            coordinator.load(displayedSession, MessageTarget.DirectMessage(peer, choice.messageId))
                        }
                    } }, onCancel = {
                        if (replyOptions === choice && interactive() && model.state.value.composerReply === choice) {
                            model.cancelReply(displayedSession, peer, choice); replyOptions = null
                        }
                    }, onDismiss = { if (replyOptions === choice) replyOptions = null })
            }
            if (blockConfirm && state.context != null) {
                val blocked = state.context!!.relationship.blockedByMe
                DirectBlockDialog(state.context!!.peer.username ?: stringResource(R.string.conversation_unknown_user), blocked,
                    onConfirm = { blockConfirm = false; model.setBlocked(displayedSession, peer, !blocked) },
                    onCancel = { blockConfirm = false })
            }
        }
    }
}

@Composable
private fun ThreadFeedback(model: DirectThreadViewModel, state: DirectThreadState, attention: DirectAttention?,
    ready: Boolean, inDetails: Boolean = false, dismiss: () -> Unit = {}, onAuthorCheck: (DirectAuthorUnknown) -> Unit,
    onReactionCheck: (DirectReactionUnknown) -> Unit) {
    // A first load with nothing kept shows its placeholders in the transcript instead.
    if (state.showsBusyBar(inDetails)) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (state.anchorLost) Text(stringResource(R.string.conversation_anchor_unavailable))
    if (state.incompleteRange) Text(stringResource(R.string.conversation_range_unavailable))
    state.error?.let { InlineError(directError(it)) }
    state.validation?.let { InlineError(stringResource(if (it == "empty_message") R.string.dm_empty_body else R.string.dm_long_body)) }
    if (state.confirmedSendId != null && (state.error != null || state.stale)) Text(stringResource(R.string.dm_confirmed))
    if (state.uncertainSend) UnsureNotice(stringResource(R.string.dm_unknown),
        stringResource(if (state.checkedUnknown) R.string.send_unsure_checked else R.string.send_unsure_check), plain = inDetails) {
        // The explicit history check the duplicate-risk choice needs. Neither button sends anything.
        if (!state.checkedUnknown) TextButton(onClick = { dismiss(); model.latest() }, enabled = ready && !state.busy) { Text(stringResource(R.string.dm_check_latest)) }
        else TextButton(onClick = { dismiss(); model.allowDuplicateRisk() }, enabled = ready && !state.busy) { Text(stringResource(R.string.dm_allow_duplicate)) }
    }
    if (state.readError != null || state.uncertainRead) {
        Text(stringResource(R.string.dm_read_failed))
        TextButton(onClick = { dismiss(); model.retryRead() }, enabled = ready && !state.busy && state.latestWindow) { Text(stringResource(R.string.dm_retry_read)) }
    }
    attention?.let { LocalAttention(it)
        if (it.additionalMayBeRead) TextButton(onClick = model::acknowledgeAdditionalRead) { Text(stringResource(R.string.dm_checked_additional)) }
    }
    if (state.uncertainBlock) Text(stringResource(R.string.dm_block_unknown))
    if (state.authorLimit || model.authorCapacityFull()) Text(stringResource(R.string.author_limit))
    state.authorUnknown?.let { original -> UnsureNotice(stringResource(R.string.author_unconfirmed),
        stringResource(R.string.unsure_check_first), plain = inDetails) {
        if (state.authorDialog == null) TextButton(onClick = { dismiss(); onAuthorCheck(original) },
            enabled = ready && !state.busy, modifier = Modifier.testTag("author_check_history")) {
            Text(stringResource(R.string.author_check_history))
        }
    } }
    state.authorNotice?.let { notice -> Text(stringResource(when (notice) {
        "author_edited" -> R.string.author_edited
        "author_deleted" -> R.string.author_deleted
        else -> R.string.author_checked
    }), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    if (state.reactionLimit || model.reactionCapacityFull()) Text(stringResource(R.string.dm_reaction_limit))
    state.reactionUnknown?.let { original -> UnsureNotice(stringResource(R.string.reaction_unconfirmed),
        stringResource(R.string.unsure_check_first), plain = inDetails) {
        if (state.reactionDialog == null) TextButton(onClick = { dismiss(); onReactionCheck(original) },
            enabled = ready && !state.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("reaction_check_history")) {
            Text(stringResource(R.string.reaction_check_history))
        }
    } }
    state.reactionNotice?.let { notice -> Text(stringResource(if (notice == "reaction_changed")
        R.string.reaction_changed else R.string.reaction_checked), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    state.context?.let { context ->
        if (context.relationship.blockedByMe) Text(stringResource(R.string.dm_you_blocked))
        else if (!context.relationship.messagingAvailable) Text(stringResource(R.string.dm_unavailable))
        context.mutedEverywhere?.let { Text(stringResource(R.string.conversation_muted, it.reason,
            it.expiresAt?.let { expires -> messageTime(expires, context.display) } ?: stringResource(R.string.conversation_indefinite))) }
    }
    if (!inDetails && (state.stale || state.error != null)) TextButton(onClick = { dismiss(); model.refresh() }, enabled = ready && !state.busy) { Text(stringResource(R.string.dm_refresh)) }
    if (state.draftLimit || !model.canEditDraft()) Text(stringResource(R.string.dm_draft_limit))
}

@Composable
private fun DirectMessageBubble(message: DirectMessage, context: DirectContext?, place: TranscriptPlace, marked: Boolean,
    maxWidth: androidx.compose.ui.unit.Dp, onOpenReply: ((Long) -> Unit)?, onActions: () -> Unit, shortcuts: List<MessageShortcut>,
    received: io.github.thiesi.chitchat.core.ui.ReceivedImages?) {
    val mentionHints = remember(message.mentions) { MessageMentions.direct(message.mentions) }
    val sender = message.sender.username ?: stringResource(R.string.conversation_unknown_user)
    if (message.deleted) MessageBubble(sender, BubbleKind.DELETED, place.last, maxWidth, marked = marked) {
        Text(stringResource(R.string.conversation_deleted), fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        BubbleCaption(message.createdAt, context?.display, edited = false, own = false)
    } else MessageBubble(sender, if (message.outgoing) BubbleKind.OWN else BubbleKind.INCOMING, place.last, maxWidth, marked = marked,
        onActions = onActions, shortcuts = shortcuts) {
        message.replyTo?.let { reply ->
            val original = reply.message?.takeIf { reply.available }
            ReplyPreview(original?.takeIf { !it.deleted }?.sender?.username, when {
                original == null -> stringResource(R.string.conversation_reply_unavailable)
                original.deleted -> stringResource(R.string.conversation_deleted)
                else -> messageExcerpt(original.body)
            }, onOpenReply?.takeIf { original != null }?.let { open -> { open(reply.messageId) } }, Modifier.testTag("direct_reply:${message.id}"))
        }
        // A received file is its own node inside the actions target (TL/PL, F3 (b)).
        message.attachment?.let { io.github.thiesi.chitchat.core.ui.ReceivedAttachment(it, direct = true, messageId = message.id,
            sender = sender, time = messageTime(message.createdAt, context?.display), caption = message.body, images = received, onActions = onActions) }
        message.body?.let { MessageBody(it, mentions = mentionHints, own = message.outgoing) }
        BubbleCaption(message.createdAt, context?.display, edited = message.editedAt != null, own = message.outgoing,
            read = message.outgoing && message.readAt != null)
    }
}

@Composable
internal fun DirectPrivacyNotice(privacy: MessagePrivacy?, title: Int = R.string.dm_privacy, compact: Boolean = false,
    needsAttention: Boolean = false,
    expanded: Boolean, onExpandedChange: (Boolean) -> Unit,
    uncertain: Boolean = false, failed: Boolean = false,
    /** Whose conversation this is; null for the list of conversations. */
    peer: io.github.thiesi.chitchat.core.conversation.MessagePerson? = null,
    /** The sheet's choices, below what needs attention. */
    rows: @Composable (() -> Unit) -> Unit = {},
    actions: @Composable (() -> Unit) -> Unit = {}) {
    if (!compact) privacy?.let { Text(stringResource(R.string.dm_privacy_short, it.direct.retention), style = MaterialTheme.typography.bodySmall) }
    val label = stringResource(title)
    val status = stringResource(attentionDescription(attentionKind(uncertain, failed), R.string.dm_details_attention))
    BadgedBox(badge = { if (needsAttention) AttentionBadge(uncertain=uncertain,failed=failed) }) {
        if (!compact) TextButton(onClick = { onExpandedChange(true) }, modifier = Modifier.semantics {
            if (needsAttention) stateDescription = status
        }) { Text(label) }
        else {
            IconButton(onClick = { onExpandedChange(true) }, modifier = Modifier.semantics {
                contentDescription = label
                if (needsAttention) stateDescription = status
            }) { MoreIcon() }
        }
    }
    if (!expanded) return
    val close = { onExpandedChange(false) }
    ChoiceSheet(peer?.username ?: label, "dm_details_sheet", close, leading = peer?.let { person ->
        { Pebble(person.username ?: stringResource(R.string.conversation_unknown_user), person.id, size = 48.dp) } }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = SheetEdge, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions(close)
        }
        rows(close)
        // What the server does with the messages: always here, in full, below what can be done.
        Column(Modifier.fillMaxWidth().padding(start = SheetEdge, end = SheetEdge, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.dm_privacy), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            privacy?.let { privacy ->
                Text(stringResource(R.string.dm_privacy_short, privacy.direct.retention))
                Text(stringResource(R.string.dm_retained_edits))
                Text(if (privacy.direct.inspectionEnabled) stringResource(R.string.dm_inspection,
                    stringResource(if (privacy.direct.inspectionRole == "admin") R.string.dm_admin else R.string.dm_super_admin)) else stringResource(R.string.dm_no_inspection))
                Text(if (privacy.revisions.reviewEnabled) stringResource(R.string.dm_revision_review,
                    stringResource(if (privacy.revisions.reviewRole == "admin") R.string.dm_admin else R.string.dm_super_admin)) else stringResource(R.string.dm_no_revision_review))
                if (privacy.revisions.reviewEnabled) {
                    Text(stringResource(if (privacy.revisions.reasonRequired) R.string.dm_reason_required else R.string.dm_reason_not_required))
                    Text(stringResource(if (privacy.revisions.auditEachReview) R.string.dm_review_audited else R.string.dm_review_not_audited))
                    Text(stringResource(if (privacy.revisions.participantNotification) R.string.dm_participant_notice else R.string.dm_no_participant_notice))
                }
            }
            Text(stringResource(R.string.dm_read_policy))
            Text(stringResource(R.string.dm_no_push))
        }
    }
}

@Composable
private fun LocalAttention(value: DirectAttention) {
    if (value.ids.isNotEmpty()) Text(pluralStringResource(R.plurals.dm_local_attention, value.ids.size, value.ids.size),
        Modifier.testTag("dm_local_attention").semantics { liveRegion = LiveRegionMode.Polite })
    if (value.additionalMayBeRead) Text(stringResource(R.string.dm_additional_read))
}

@Composable
private fun DirectLifecycle(start: () -> Unit, stop: () -> Unit, refresh: () -> Unit) {
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentRefresh by rememberUpdatedState(refresh)
    LifecycleEventEffect(Lifecycle.Event.ON_START, onEvent = start)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) stop() }
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) { delay(60_000); currentRefresh() }
    } }
}

@Composable
private fun rememberSessionNow(retryAt: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(retryAt, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        do { now = System.currentTimeMillis(); if (now < retryAt) delay(1000) } while (now < retryAt)
    } }
    return now
}
private fun sessionReady(session: SessionState, now: Long) = !session.busy && !session.refreshRequired && !session.storageWarning && now >= session.retryAtMillis

@Composable
internal fun directError(error: ApiFailure, refreshShown: Boolean = true) = stringResource(when {
    error.code == "invalid_reply_target" -> R.string.composer_reply_invalid
    error.code == "direct_message_unavailable" -> R.string.dm_unavailable
    error.code == "username_change_required" -> R.string.username_change_refused
    error.status == 404 -> R.string.dm_peer_missing
    // #426: the short line in dialogs, where Refresh session isn't on screen; storage fails at openAccess, before a request.
    error.needsSessionRefresh() -> if (refreshShown) R.string.session_refresh_needed else R.string.session_refresh_needed_short
    error.kind == FailureKind.STORAGE -> R.string.session_storage_failed
    error.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready
    error.kind == FailureKind.TLS -> R.string.tls_error
    error.kind == FailureKind.REDIRECT -> R.string.redirect_error
    error.kind == FailureKind.INCOMPATIBLE -> R.string.dm_compat
    error.kind == FailureKind.TOO_LARGE -> R.string.dm_too_large
    error.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT) -> R.string.dm_network
    error.kind == FailureKind.EXPIRED || error.status == 401 -> R.string.session_expired
    error.status == 429 -> R.string.rate_limited
    error.status == 503 -> R.string.server_unavailable
    else -> R.string.request_rejected
})
private data class DirectViewport(val anchor: DirectAnchor?, val incoming: Set<Long>, val newest: Long?, val edge: Boolean)
