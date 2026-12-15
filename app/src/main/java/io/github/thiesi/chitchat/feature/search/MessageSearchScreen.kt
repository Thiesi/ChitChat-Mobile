package io.github.thiesi.chitchat.feature.search

import io.github.thiesi.chitchat.core.ui.RoomLantern
import io.github.thiesi.chitchat.core.ui.Pebble
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.direct.validatedDirectPrivacy
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.search.*
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.feature.direct.DirectPrivacyNotice
import kotlinx.coroutines.delay

private fun privacyReady(scope: MessageSearchScope, session: SessionState) =
    scope == MessageSearchScope.ROOMS || runCatching { validatedDirectPrivacy(session.privacy) }.isSuccess

@Composable
private fun SearchLifecycle(model: MessageSearchViewModel, expected: SessionState, id: String, roomId: Long?, isCurrentEntry: () -> Boolean) {
    val activity = LocalActivity.current
    val value by model.state.collectAsStateWithLifecycle()
    val entry = value.entry?.takeIf { it.navigationEntryId == id && it.matches(expected) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (isCurrentEntry()) model.open(expected, id, roomId) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) entry?.let(model::background) }
    LaunchedEffect(id, expected.server, expected.generation, expected.user?.id, expected.user?.sessionVersion, expected.phase) {
        if (isCurrentEntry()) model.open(expected, id, roomId)
    }
    DisposableEffect(model, entry, id) { onDispose {
        if (activity?.isChangingConfigurations != true) entry?.let(model::close)
    } }
}

@Composable
internal fun MessageSearchScreen(model: MessageSearchViewModel, expected: SessionState, navigationEntryId: String,
    refreshSession: () -> Unit,
    onOpen: ((MessageSearchEntry, MessageSearchResults, MessageSearchHit) -> Unit)? = null,
    /** Opened from this room's details: only it is searched until the person says otherwise. */
    roomId: Long? = null, roomName: (Long) -> String? = { null },
    isCurrentEntry: () -> Boolean) {
    SearchLifecycle(model, expected, navigationEntryId, roomId, isCurrentEntry)
    val observed by model.state.collectAsStateWithLifecycle()
    val entry = observed.entry?.takeIf { it.navigationEntryId == navigationEntryId && it.matches(expected) }
    if (entry == null) CircularProgressIndicator()
    else {
        val value = observed
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(expected.retryAtMillis, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { now = System.currentTimeMillis(); if (now < expected.retryAtMillis) delay(1000) } while (now < expected.retryAtMillis)
        } }
        var details by remember(entry) { mutableStateOf(false) }
        val privacy = runCatching { validatedDirectPrivacy(expected.privacy) }.getOrNull()
        val ready = !expected.busy && !expected.refreshRequired && !expected.storageWarning && now >= expected.retryAtMillis
        val permitted: (MessageSearchScope) -> Boolean = { scope ->
            isCurrentEntry() && entry.matches(model.session.value) && privacyReady(scope, model.session.value)
        }
        val submit = {
            if (permitted(value.scope) && model.state.value.query == value.query && model.state.value.scope == value.scope)
                model.search(entry)
            Unit
        }
        Column(Modifier.fillMaxSize().testTag("message_search_screen")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(value.query, onValueChange = { if (isCurrentEntry()) model.query(entry, it) },
                    label = { Text(stringResource(R.string.message_search_query)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("message_search_query"), shape = MaterialTheme.shapes.medium)
                val pending = value.pending
                if (pending != null) key(pending) {
                    val cancelLabel = stringResource(R.string.message_search_cancel)
                    IconButton(onClick = { if (isCurrentEntry()) model.cancel(pending) },
                        modifier = Modifier.size(48.dp).testTag("message_search_cancel").semantics {
                            contentDescription = cancelLabel
                        }) { Icon(painterResource(R.drawable.ic_close), contentDescription = null) }
                } else key(value.query, value.scope) {
                    val searchLabel = stringResource(R.string.message_search_submit)
                    IconButton(onClick = submit, enabled = ready && privacyReady(value.scope, expected) &&
                        value.query.isNotBlank() && !value.inputTooLong,
                        modifier = Modifier.size(48.dp).testTag("message_search_submit").semantics { contentDescription = searchLabel }) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                    }
                }
                DirectPrivacyNotice(privacy, R.string.message_search_options, compact = true,
                    needsAttention = value.error != null || value.inputTooLong || !ready || !privacyReady(value.scope, expected),
                    expanded = details, onExpandedChange = { details = it }, actions = {
                        if (privacy == null) Text(stringResource(R.string.message_search_privacy_missing))
                        TextButton(onClick = { if (isCurrentEntry() && entry.matches(model.session.value)) refreshSession() },
                            enabled = !expected.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_refresh")) {
                            Text(stringResource(R.string.refresh_session))
                        }
                        Text(stringResource(R.string.message_search_limit))
                        Text(stringResource(R.string.message_search_moving))
                        Text(stringResource(if (onOpen == null) R.string.message_search_open_pending else R.string.message_search_open_notice))
                    })
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val room = value.roomId
                if (room != null) {
                    val everywhere = stringResource(R.string.message_search_everywhere)
                    InputChip(selected = true, onClick = { if (isCurrentEntry()) model.everywhere(entry) },
                        label = { Text(placeName(MessageSearchScope.ROOMS, room, roomName), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null, Modifier.size(18.dp)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_room").semantics { onClick(everywhere, null) })
                } else MessageSearchScope.entries.forEach { scope -> key(scope) {
                    FilterChip(selected = value.scope == scope, onClick = {
                        if (isCurrentEntry()) model.scope(entry, scope)
                    }, label = { Text(scopeName(scope)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_scope_${scope.name}"))
                } }
            }
            if (value.inputTooLong) Text(stringResource(R.string.message_search_input_limit), color = MaterialTheme.colorScheme.error)
            if (!privacyReady(value.scope, expected)) Text(stringResource(R.string.message_search_privacy_missing),
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
            if (!ready) Text(stringResource(if (now < expected.retryAtMillis) R.string.message_search_rate else R.string.message_search_session),
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
            if (value.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("message_search_loading"))
            // #323b3b (PL): message_search's own wait, in place of message_search_rate, on the persistent carrier. Outside
            // the result list (review of 027dc35): Next and Previous sit below the list, so a refusal after scrolling the
            // results must still show and announce; here it's always composed and in view, above the list.
            io.github.thiesi.chitchat.core.ui.RateWaitDialogLine(expected, value.rateLimit, R.string.rate_wait_search,
                R.string.rate_wait_search_unknown, "message_search_rate_line", Modifier.fillMaxWidth(),
                parity = value.rateRepeats % 2 == 1,
                // TL (#348's A2): empty, it's the zero-footprint 1dp strip (no padding, no space, no stop); padded only drawn.
                drawnPadding = PaddingValues(horizontal = 12.dp))
            // TL and PL (#365): the strip's 1dp overhang needs a gap where no node sits (a node a later one fully covers is
            // dropped, run 45570081543, and raising it would reorder the traversal). The list's 12dp top padding moves
            // here, out of the list's node: unscrolled, its content starts exactly where it did.
            Spacer(Modifier.height(12.dp))
            val result = value.results
            val visible = result?.takeIf { privacyReady(it.attempt.request.scope, expected) }
            key(result) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("message_search_results"),
                    contentPadding = PaddingValues(bottom = 12.dp)) {
                    item { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        value.error?.let(::searchErrorRes)?.let { InlineError(stringResource(it)) }
                        val failed = value.failedAttempt
                        if (failed != null) key(failed) {
                            Text(stringResource(R.string.message_search_results_for, failed.request.query,
                                placeName(failed.request.scope, failed.request.roomId, roomName)),
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { if (permitted(failed.request.scope)) model.retry(failed) },
                                enabled = ready && !value.busy && privacyReady(failed.request.scope, expected) && !value.inputTooLong,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_retry")) { Text(stringResource(R.string.retry)) }
                        }
                        if (visible != null) {
                            Text(stringResource(R.string.message_search_results_for, visible.attempt.request.query,
                                placeName(visible.attempt.request.scope, visible.attempt.request.roomId, roomName)),
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (visible.attempt.request.scope != MessageSearchScope.ROOMS && privacy != null)
                                Text(stringResource(R.string.dm_privacy_short, privacy.direct.retention), style = MaterialTheme.typography.bodySmall)
                            if (onOpen == null) Text(stringResource(R.string.message_search_open_pending), style = MaterialTheme.typography.bodySmall)
                            if (visible.page.results.isEmpty()) Text(stringResource(if (visible.accessFiltered)
                                R.string.message_search_removed_page else R.string.message_search_empty))
                            if (visible.page.hasMore && !visible.page.canLoadMore) Text(stringResource(R.string.message_search_ceiling))
                        } else Text(stringResource(if (result != null) R.string.message_search_privacy_missing else R.string.message_search_hint))
                    } }
                    if (visible != null) items(visible.page.results, key = { row ->
                        (if (row is MessageSearchHit.Room) "room:" else "direct:") + row.messageId
                    }) { row ->
                        SearchResultRow(row, messageTime(row.createdAt, expected.chatPolicy?.display),
                            enabled = ready && !value.busy && value.targetBinding == null, onOpen = if (onOpen == null) null else ({
                                if (permitted(visible.attempt.request.scope)) onOpen(entry, visible, row)
                            }))
                    }
                }
                if (visible != null) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { if (permitted(visible.attempt.request.scope)) model.previous(entry, visible) },
                        enabled = ready && !value.busy && visible.attempt.request.offset > 0,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_previous")) { Text(stringResource(R.string.message_search_previous)) }
                    Text(stringResource(R.string.message_search_offset,
                        visible.attempt.request.offset / MessageSearchViewModel.PAGE_SIZE + 1), Modifier.align(Alignment.CenterVertically),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { if (permitted(visible.attempt.request.scope)) model.next(entry, visible) },
                        enabled = ready && !value.busy && visible.page.canLoadMore,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("message_search_next")) { Text(stringResource(R.string.message_search_next)) }
                }
            }
        }
    }
}

/** One found message: where it is, what it says, who wrote it and when. A tap opens it in its conversation. */
@Composable
private fun SearchResultRow(row: MessageSearchHit, time: String, enabled: Boolean, onOpen: (() -> Unit)?) {
    val kind = if (row is MessageSearchHit.Room) "room" else "direct"
    Row(Modifier.fillMaxWidth()
        .then(if (onOpen == null) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button,
            onClickLabel = stringResource(R.string.message_search_open_original), onClick = onOpen).testTag("message_search_open:$kind:${row.messageId}"))
        .heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (row) {
            is MessageSearchHit.Room -> RoomLantern(row.room.name, row.room.id)
            is MessageSearchHit.Direct -> Pebble(row.peer.username, row.peer.id, size = 48.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { SearchResultText(row, time) }
    }
}

/** "In {room}" for a search of one room, else the scope's name. */
@Composable private fun placeName(scope: MessageSearchScope, roomId: Long?, roomName: (Long) -> String?): String =
    if (roomId == null) scopeName(scope)
    else roomName(roomId)?.let { stringResource(R.string.message_search_in_room, it) } ?: stringResource(R.string.message_search_in_this_room)

@Composable private fun scopeName(scope: MessageSearchScope) = stringResource(when (scope) {
    MessageSearchScope.ALL -> R.string.message_search_all
    MessageSearchScope.ROOMS -> R.string.message_search_rooms
    MessageSearchScope.DIRECT -> R.string.message_search_direct_scope
})

/**
 * The inline line for a failed search, or null for none. #442 (h), PL: the app's refusal while a refresh is needed, or
 * while this phone's secure storage isn't saving the session, gives no line: `message_search_session` already shows for
 * the same cause with Search and Retry disabled, and its advice (refresh in search details) is the action. Still
 * connecting gets the plain line; it stays until the next search.
 */
internal fun searchErrorRes(failure: ApiFailure): Int? = when {
    failure.code == LocalRefusal.SESSION_REFRESH_REQUIRED || failure.code == LocalRefusal.SESSION_STORAGE_UNAVAILABLE -> null
    failure.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready_plain
    failure.status == 400 -> R.string.message_search_validation
    failure.status == 429 -> R.string.message_search_rate
    failure.status == 404 && failure.code == MessageSearchViewModel.ROOM_GONE -> R.string.message_search_room_gone
    failure.status in setOf(403, 404) && failure.code != "csrf_failed" -> R.string.message_search_access_lost
    failure.kind == FailureKind.INCOMPATIBLE -> R.string.message_search_incompatible
    else -> R.string.message_search_error
}
