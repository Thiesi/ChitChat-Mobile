package io.github.thiesi.chitchat.feature.notifications

import io.github.thiesi.chitchat.core.ui.listTime
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.core.ui.PullRefreshList
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton

import androidx.compose.material3.MaterialTheme
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.notifications.AccountNotification
import io.github.thiesi.chitchat.core.notifications.NotificationDestination
import io.github.thiesi.chitchat.core.notifications.notificationDestination
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.ui.InlineError
import kotlinx.coroutines.delay

/** Root lifecycle, never a back-stack pane's disposal, owns synchronization. */
@Composable
internal fun NotificationLifecycle(model: NotificationCenterViewModel, expected: SessionState, center: Boolean, entry: Any?) {
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.foreground(center) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) model.background() }
    LaunchedEffect(entry, expected.noticeIdentity()) { model.show(expected, center) }
}

@Composable
internal fun NotificationCenterScreen(model: NotificationCenterViewModel, expected: SessionState,
    refreshSession: () -> Unit, onOpen: ((AccountNotification, NotificationDestination) -> Unit)? = null,
    isCurrentEntry: () -> Boolean) {
    val observed by model.state.collectAsStateWithLifecycle()
    val value = observed.takeIf { model.belongsTo(expected) } ?: NotificationCenterState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expected.retryAtMillis, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { now = System.currentTimeMillis(); if (now < expected.retryAtMillis) delay(1000) }
            while (now < expected.retryAtMillis)
        }
    }
    val ready = model.belongsTo(expected) && !expected.busy && !expected.refreshRequired &&
        !expected.storageWarning && now >= expected.retryAtMillis
    val canGet = ready && !value.busy
    val canRead = canGet && value.loaded && !value.stale && !value.unknownRead
    val list = rememberLazyListState()
    io.github.thiesi.chitchat.core.ui.OnTabReselect { list.animateScrollToItem(0) }
    LaunchedEffect(value.scrollRequest) { if (value.scrollRequest > 0) list.scrollToItem(0) }
    // Session and stale notices live in the status slot under the top bar (S1b).
    io.github.thiesi.chitchat.feature.status.ReportScreenStatus(syncing = false,
        stale = value.loaded && value.stale && !value.incompleteRange)
    PullRefreshList(value.busy, { model.state.value.busy }, enabled = canGet && !value.unknownRead,
        onRefresh = { if (isCurrentEntry()) model.refresh(expected) }) {
        LazyColumn(Modifier.fillMaxSize().testTag("notification_list"), state = list) {
            item(key = "controls") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (value.busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                        if (value.writing) Text(stringResource(R.string.notifications_writing), Modifier.padding(horizontal = 16.dp))
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NotificationCount(value)
                        value.error?.let { InlineError(notificationError(it)) }
                    }
                    // Until this is checked no read choice is offered, and pulling never counts as the check.
                    if (value.unknownRead) WarningNotice(stringResource(R.string.notifications_unknown_read),
                        stringResource(R.string.notifications_unknown_read_body)) {
                        TextButton(onClick = { if (isCurrentEntry()) model.refresh(expected) }, enabled = canGet,
                            modifier = Modifier.testTag("notifications_refresh")) { Text(stringResource(R.string.notifications_check)) }
                    }
                    if (value.incompleteRange) Text(stringResource(R.string.notifications_incomplete), Modifier.padding(horizontal = 16.dp))
                    if (!value.latestWindow) Text(stringResource(R.string.notifications_historical), Modifier.padding(horizontal = 16.dp))
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        TextButton(onClick = { if (isCurrentEntry()) model.requestAll(expected) },
                            enabled = canRead && (value.unreadCount ?: 0) > 0,
                            modifier = Modifier.testTag("notifications_all")) { Text(stringResource(R.string.notifications_mark_all)) }
                        // The same refresh as pulling, for a keyboard, a switch or TalkBack.
                        if (!value.unknownRead) TextButton(onClick = { if (isCurrentEntry()) model.refresh(expected) }, enabled = canGet,
                            modifier = Modifier.testTag("notifications_refresh")) { Text(stringResource(R.string.notifications_refresh)) }
                        if (!value.latestWindow || value.incompleteRange) TextButton(onClick = {
                            if (isCurrentEntry()) model.latest(expected)
                        }, enabled = canGet, modifier = Modifier.testTag("notifications_latest")) { Text(stringResource(R.string.notifications_latest)) }
                    }
                    if (value.loaded && value.notifications.isEmpty()) Text(stringResource(
                        if (value.latestWindow) R.string.notifications_empty else R.string.notifications_empty_range), Modifier.padding(horizontal = 16.dp))
                }
            }
            if (value.busy && !value.loaded && value.notifications.isEmpty()) item(key = "loading") {
                io.github.thiesi.chitchat.core.ui.LoadingRows(io.github.thiesi.chitchat.core.theme.Lantern.person, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            items(value.notifications, key = { "notification:${it.id}" }) { item ->
                val destination = expected.server?.let { notificationDestination(it, item.link) }
                val supported = destination != null && opensFor(expected.user, destination)
                NotificationRow(item, read = value.isRead(item), time = listTime(item.createdAt, expected.chatPolicy?.display),
                    pending = when { item.link == null || supported && onOpen != null -> null
                        onOpen == null -> R.string.notifications_link_pending
                        else -> R.string.notifications_link_unsupported },
                    canOpen = canGet, canRead = canRead,
                    onOpen = if (!supported || onOpen == null) null else ({
                        if (isCurrentEntry() && model.belongsTo(expected) && model.state.value.notifications.any { it === item })
                            onOpen(item, checkNotNull(destination))
                    }), onRead = { if (isCurrentEntry()) model.markRead(expected, item.id) })
            }
            item(key = "older") {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (value.busy && value.notifications.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (value.notifications.isNotEmpty() && (value.stale || value.error != null)) {
                        Text(stringResource(R.string.notifications_stale))
                        LanternOutlinedButton(onClick = { if (isCurrentEntry()) model.refresh(expected) }, enabled = canGet,
                            modifier = Modifier.fillMaxWidth().testTag("notifications_footer_refresh")) { Text(stringResource(R.string.notifications_refresh)) }
                    }
                    if (value.mayHaveOlder) LanternOutlinedButton(onClick = { if (isCurrentEntry()) model.older(expected) },
                        enabled = canGet && value.loaded && !value.stale,
                        modifier = Modifier.fillMaxWidth().testTag("notifications_more")) { Text(stringResource(R.string.notifications_more)) }
                    Text(stringResource(R.string.notifications_read_scope), style = MaterialTheme.typography.bodySmall, color = ChitChatTheme.colors.textMuted)
                }
            }
        }
    }
    value.allChoice?.let { choice ->
        AlertDialog(onDismissRequest = { if (isCurrentEntry()) model.cancelAll(choice) },
            title = { Text(stringResource(R.string.notifications_all_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.notifications_all_body)) } },
            confirmButton = { TextButton(onClick = { if (isCurrentEntry()) model.confirmAll(choice) },
                enabled = canRead, modifier = Modifier.testTag("notifications_all_confirm")) { Text(stringResource(R.string.notifications_mark_all)) } },
            dismissButton = { TextButton(onClick = { if (isCurrentEntry()) model.cancelAll(choice) }) { Text(stringResource(R.string.cancel)) } }, modifier = Modifier.lanternDialogEdge())
    }
}

/** What a kind looks like. The words always say it too, so an unknown kind only loses its picture. */
internal fun notificationIcon(kind: String): Int = when {
    kind == "mentioned" -> R.drawable.ic_mention
    kind == "pinged" -> R.drawable.ic_ping
    kind == "direct_message_received" -> R.drawable.ic_nav_direct
    kind == "privacy_policy_updated" -> R.drawable.ic_document
    kind.startsWith("room_") -> R.drawable.ic_nav_rooms
    else -> R.drawable.ic_info
}

/**
 * One notification, in the server's own words and never cut: some of them, such as a moderator's reason, can be read
 * nowhere else. A tap opens what it's about and marks nothing read; that has its own button. An unread one has a tint and
 * a dot, and TalkBack hears "Unread" first.
 */
@Composable
private fun NotificationRow(item: AccountNotification, read: Boolean, time: String?, pending: Int?, canOpen: Boolean, canRead: Boolean,
    onOpen: (() -> Unit)?, onRead: () -> Unit) {
    val colors = ChitChatTheme.colors
    val unread = stringResource(R.string.notifications_unread)
    Row(Modifier.fillMaxWidth().then(if (read) Modifier else Modifier.background(colors.signature.copy(alpha = 0.07f)))
        .testTag("notification:${item.id}"), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f)
            .then(if (onOpen == null) Modifier else Modifier.clickable(enabled = canOpen, role = Role.Button,
                onClickLabel = stringResource(R.string.notifications_view), onClick = onOpen).testTag("notification_view:${item.id}"))
            .semantics(mergeDescendants = true) { if (!read) text = AnnotatedString(unread) }
            .heightIn(min = 68.dp).padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(colors.raised, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(notificationIcon(item.kind)), contentDescription = null, tint = colors.text)
                if (!read) Box(Modifier.align(Alignment.TopEnd).size(12.dp).background(colors.ground, CircleShape).padding(2.dp)
                    .background(colors.signature, CircleShape).testTag("notification_unread:${item.id}"))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                if (item.message.isNotBlank()) Text(item.message, style = MaterialTheme.typography.bodyMedium)
                item.details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted) }
                if (pending != null) Text(stringResource(pending), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                if (time != null) Text(time, style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
            }
        }
        if (!read) IconButton(onClick = onRead, enabled = canRead, modifier = Modifier.padding(end = 4.dp).testTag("notification_read:${item.id}")) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.notifications_mark_read, item.title))
        }
    }
}

@Composable
internal fun NotificationCount(value: NotificationCenterState) {
    val text = value.unreadCount?.let { pluralStringResource(if (value.countStale) R.plurals.notifications_last_count else R.plurals.notifications_count, it, it) }
        ?: stringResource(R.string.notifications_count_unknown)
    Text(text, Modifier.testTag("notifications_count"), style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun notificationError(error: ApiFailure): String = stringResource(notificationErrorRes(error))

/** #442: the string the mapper shows, as a plain id so JVM tests can read every row. */
internal fun notificationErrorRes(error: ApiFailure): Int = when {
    error.needsSessionRefresh() -> R.string.session_refresh_needed
    error.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready_plain // #442 (PL): reads and read-marks
    error.kind == FailureKind.STORAGE -> R.string.session_storage_failed // #426: openAccess, before any request
    error.kind == FailureKind.TLS -> R.string.tls_error
    error.kind == FailureKind.REDIRECT -> R.string.redirect_error
    error.kind == FailureKind.INCOMPATIBLE -> R.string.incompatible_server
    error.kind == FailureKind.EXPIRED || error.status == 401 -> R.string.session_expired
    error.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT) -> R.string.notifications_network
    error.status == 429 -> R.string.rate_limited
    error.status == 503 -> R.string.server_unavailable
    else -> R.string.request_rejected
}

/** Creating an account is only for a guest, and nobody writes to themselves. Anything else has somewhere to go. */
internal fun opensFor(user: io.github.thiesi.chitchat.core.network.SessionUser?, destination: NotificationDestination): Boolean = when (destination) {
    NotificationDestination.Registration -> user?.guest == true
    is NotificationDestination.Direct -> destination.peerId != user?.id
    else -> true
}
