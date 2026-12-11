package io.github.thiesi.chitchat.feature.profile

import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.SheetNote
import io.github.thiesi.chitchat.core.ui.SheetRow
import io.github.thiesi.chitchat.core.ui.noBreakDate
import java.time.ZoneId

/**
 * The read-only profile card (modals-restyle.md "Profile card"). R3 (P-165): [onReport] is Report {name}…, passed only
 * when the server allows a report and the card has a conversation to report from; [reported] shows "You've reported
 * {name}." instead. [onMessage] is Message {name}, the way from a room into a direct conversation; it opens and sends nothing.
 * [onModerate] is Moderate {name}…, passed only when this account may do something to the person. All come
 * from the rendered profile's own facts. None shows while loading or after an error.
 */
@Composable
fun ProfileDialog(state: ProfileState, canRefresh: Boolean, onRefresh: () -> Unit, onClose: () -> Unit,
    onReport: (() -> Unit)? = null, reported: Boolean = false, onModerate: (() -> Unit)? = null,
    onMessage: (() -> Unit)? = null) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = ChitChatTheme.colors
    val shown = state.snapshot?.profile
    ChoiceSheet(shown?.username ?: stringResource(R.string.profile_title), "profile_dialog", onClose,
        titleTag = "profile_username".takeIf { shown != null }, closeTag = "profile_close") {
        if (state.loading) Row(Modifier.padding(horizontal = SheetEdge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
            Text(stringResource(R.string.profile_loading))
        }
        shown?.let { person ->
            val pictures = io.github.thiesi.chitchat.core.ui.LocalProfilePictures.current
            androidx.compose.runtime.LaunchedEffect(pictures, state.snapshot) { pictures?.known(person.id, person.avatarVersion) }
            Row(Modifier.fillMaxWidth().padding(start = SheetEdge, end = SheetEdge, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                io.github.thiesi.chitchat.core.ui.Pebble(person.username, person.id, Modifier.testTag("profile_initial"), size = 96.dp, guest = person.guest)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    person.badge?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.testTag("profile_badge")
                        .border(1.dp, colors.steward, Lantern.field).padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = colors.steward) }
                    val date = serverInstant(person.memberSince)?.atZone(ZoneId.systemDefault())?.let { noBreakDate(it, locale) }
                    if (date != null) Text(stringResource(if (person.guest) R.string.profile_visit_since else R.string.profile_member_since, date),
                        style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                }
            }
        }
        state.error?.let { SheetNote(profileError(it), error = true) }
        if (shown != null && onMessage != null) SheetRow(R.drawable.ic_nav_direct, stringResource(R.string.profile_message, shown.username),
            onMessage, "profile_message", enabled = !state.loading && state.error == null)
        SheetRow(R.drawable.ic_refresh, stringResource(R.string.profile_refresh), onRefresh, "profile_refresh", enabled = canRefresh && !state.loading)
        // Reporting is a safety action, never destructive: not error-coloured (reporting.md).
        if (shown != null && !state.loading && state.error == null) {
            if (onReport != null) SheetRow(R.drawable.ic_report, stringResource(R.string.report_person_action, shown.username), onReport, "profile_report")
            else if (reported) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = SheetEdge, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(24.dp), tint = colors.textMuted)
                Text(stringResource(R.string.report_person_reported, shown.username), Modifier.weight(1f).testTag("profile_reported"),
                    style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
            }
            if (onModerate != null) SheetRow(R.drawable.ic_steward, stringResource(R.string.moderation_open, shown.username), onModerate,
                "profile_moderate", iconTint = colors.steward)
        }
    }
}

/** Preserve supplementary Unicode characters rather than slicing a UTF-16 surrogate. */
internal fun profileInitial(username: String): String = username.trim().takeIf { it.isNotEmpty() }
    ?.let { String(Character.toChars(it.codePointAt(0))) } ?: "?"

@Composable
private fun profileError(failure: ApiFailure): String = stringResource(profileErrorRes(failure))

/** #442: the string the mapper shows, as a plain id so JVM tests can read every row. */
internal fun profileErrorRes(failure: ApiFailure): Int = when {
    failure.status in setOf(403,404) -> R.string.profile_unavailable
    failure.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready_plain // #442 (PL): the card GET
    failure.kind in setOf(FailureKind.NETWORK,FailureKind.TIMEOUT) -> R.string.profile_network
    failure.kind == FailureKind.TLS -> R.string.tls_error
    failure.kind == FailureKind.REDIRECT -> R.string.redirect_error
    failure.kind in setOf(FailureKind.INCOMPATIBLE,FailureKind.TOO_LARGE) -> R.string.incompatible_server
    failure.kind == FailureKind.EXPIRED || failure.status == 401 -> R.string.session_expired
    failure.kind == FailureKind.STORAGE -> R.string.session_storage_failed // #426: openAccess, before any request
    failure.needsSessionRefresh() -> R.string.session_refresh_needed_short // A dialog: no Refresh session in view
    failure.status == 429 -> R.string.rate_limited
    failure.status == 503 -> R.string.server_unavailable
    else -> R.string.request_rejected
}
