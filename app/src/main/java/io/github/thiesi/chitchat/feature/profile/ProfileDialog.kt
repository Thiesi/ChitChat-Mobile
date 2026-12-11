package io.github.thiesi.chitchat.feature.profile

import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import androidx.compose.material3.MaterialTheme
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.ui.noBreakDate
import java.time.ZoneId

/**
 * The read-only profile card. R3 (P-165): [onReport] is Report {name}…, passed only when the server allows a report and
 * the card has a conversation to report from; [reported] shows "You've reported {name}." instead. Both come from the
 * rendered profile's own facts. Neither shows while loading or after an error.
 */
@Composable
fun ProfileDialog(state: ProfileState, canRefresh: Boolean, onRefresh: () -> Unit, onClose: () -> Unit,
    onReport: (() -> Unit)? = null, reported: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("profile_dialog").lanternDialogEdge(),
        title = { Text(stringResource(R.string.profile_title)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.loading) { CircularProgressIndicator(); Text(stringResource(R.string.profile_loading)) }
                state.snapshot?.profile?.let { person ->
                    val pictures = io.github.thiesi.chitchat.core.ui.LocalProfilePictures.current
                    androidx.compose.runtime.LaunchedEffect(pictures, state.snapshot) { pictures?.known(person.id, person.avatarVersion) }
                    io.github.thiesi.chitchat.core.ui.Pebble(person.username, person.id, Modifier.testTag("profile_initial"), size = 96.dp, guest = person.guest)
                    Text(person.username, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("profile_username"))
                    person.badge?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.testTag("profile_badge")) }
                    val date = serverInstant(person.memberSince)?.atZone(ZoneId.systemDefault())?.let {
                        noBreakDate(it, locale)
                    }
                    if (date != null) Text(stringResource(if (person.guest) R.string.profile_visit_since else R.string.profile_member_since, date))
                    // Reporting is a safety action, never destructive: a plain text row, not error-coloured (reporting.md).
                    if (!state.loading && state.error == null) {
                        if (onReport != null) TextButton(onClick = onReport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("profile_report")) {
                            Text(stringResource(R.string.report_person_action, person.username), modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.onSurface)
                        } else if (reported) Text(stringResource(R.string.report_person_reported, person.username),
                            color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted,
                            modifier = Modifier.testTag("profile_reported"))
                    }
                }
                state.error?.let { Text(profileError(it), color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = onRefresh, enabled = canRefresh && !state.loading,
                modifier = Modifier.heightIn(min = 48.dp).testTag("profile_refresh")) { Text(stringResource(R.string.profile_refresh)) }
        }, dismissButton = {
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp).testTag("profile_close")) { Text(stringResource(R.string.dm_close)) }
        })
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
