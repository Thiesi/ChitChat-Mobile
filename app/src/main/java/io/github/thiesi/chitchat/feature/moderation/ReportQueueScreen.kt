package io.github.thiesi.chitchat.feature.moderation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.moderation.CaseFilter
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.ReportCase
import io.github.thiesi.chitchat.core.moderation.looksAfterEveryRoom
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PullRefreshList
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.listTime
import io.github.thiesi.chitchat.feature.account.AccountRow
import io.github.thiesi.chitchat.feature.account.accountError
import io.github.thiesi.chitchat.feature.auth.installationOf

/** The You tab's entry. It's there only once the server has said that this account looks after reports. */
@Composable
internal fun ReportsEntry(open: OpenReports, session: SessionState, onOpen: () -> Unit) = Column(Modifier.testTag("you_looking_after")) {
    Text(stringResource(R.string.cases_looking_after, installationOf(session)), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = ChitChatTheme.colors.steward)
    AccountRow(stringResource(R.string.cases_title), when {
        open.more -> stringResource(R.string.cases_open_more, open.count)
        open.count == 0 -> stringResource(R.string.cases_none_open)
        else -> pluralStringResource(R.plurals.cases_open, open.count, open.count)
    }, "you_reports", onOpen)
}

/**
 * What people reported, newest first. Rows say what a report is about and where, never what it contains. Pulling down or
 * Refresh reads the first page again for the same filters; nothing reads on its own while the screen stays open.
 */
@Composable
fun ReportQueueScreen(model: ReportQueueViewModel, session: SessionState, onOpen: (Long) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    val cases = state.cases
    val canRead = !state.refused && !state.loading && !state.loadingMore
    PullRefreshList(state.loading, { model.state.value.loading }, enabled = canRead && cases != null, onRefresh = model::load) {
        LazyColumn(Modifier.fillMaxSize().testTag("report_queue")) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.refused) { Text(stringResource(R.string.cases_refused), Modifier.testTag("queue_refused")); return@Column }
                    Filters(state, model)
                    // The same read as pulling, for a keyboard, a switch or TalkBack.
                    if (cases != null) LanternTextButton(onClick = model::load, enabled = canRead,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("queue_refresh")) { Text(stringResource(R.string.cases_refresh)) }
                    if (state.loading && cases != null) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("queue_busy"))
                    RateWaitDialogLine(session, state.limit, R.string.moderation_rate, R.string.moderation_rate_unknown, "queue_rate", parity = state.refusals % 2 == 1)
                    state.error?.let { Retry(it, R.string.cases_load_failed, !state.loading && !state.loadingMore, "queue_retry", model::load) }
                    if (cases?.isEmpty() == true && !state.loading) Text(stringResource(when {
                        state.filter != CaseFilter() -> R.string.cases_empty_filter
                        looksAfterEveryRoom(session.user) -> R.string.cases_none_open
                        else -> R.string.cases_empty_rooms
                    }), Modifier.padding(vertical = 8.dp).testTag("queue_empty"), color = ChitChatTheme.colors.textMuted)
                }
            }
            if (cases == null) {
                if (state.loading) item(key = "loading") { LoadingRows(Lantern.person, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                return@LazyColumn
            }
            items(cases, key = { it.id }) { row -> CaseRow(row, session, onOpen) }
            if (state.nextBefore != null) item(key = "more") {
                LanternOutlinedButton(onClick = model::more, enabled = !state.loading && !state.loadingMore,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("queue_more")) { Text(stringResource(R.string.cases_more)) }
            }
        }
    }
}

@Composable
private fun Filters(state: ReportQueueUi, model: ReportQueueViewModel) {
    val person = state.person
    if (person != null) {
        Text(stringResource(R.string.cases_person_filter, person.username), Modifier.testTag("queue_person").semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        LanternTextButton(onClick = { model.about(null) }, modifier = Modifier.heightIn(min = 48.dp).testTag("queue_everyone")) {
            Text(stringResource(R.string.cases_person_filter_clear))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (status in CaseStatus.entries + null) Chip(statusLabel(status), state.status == status, "queue_status:${status?.name ?: "ALL"}") { model.showStatus(status) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((people, label) in listOf(null to R.string.cases_kind_all, false to R.string.cases_kind_messages, true to R.string.cases_kind_people))
            Chip(label, state.people == people, "queue_kind:${people ?: "ALL"}") { model.showKind(people) }
    }
}

@Composable
private fun Chip(@StringRes label: Int, selected: Boolean, tag: String, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(stringResource(label)) }, Modifier.heightIn(min = 48.dp).testTag(tag))

@StringRes
internal fun statusLabel(status: CaseStatus?) = when (status) {
    null -> R.string.cases_status_all
    CaseStatus.OPEN -> R.string.cases_status_open
    CaseStatus.IN_REVIEW -> R.string.cases_status_review
    CaseStatus.RESOLVED -> R.string.cases_status_resolved
    CaseStatus.DISMISSED -> R.string.cases_status_dismissed
}

@Composable
internal fun caseTitle(case: ReportCase) =
    if (case.about == CaseSubject.PERSON) case.person.username else stringResource(R.string.cases_about_message, case.person.username)

@Composable
internal fun caseScope(case: ReportCase): String {
    val room = case.room
    return when {
        case.about == CaseSubject.DIRECT_MESSAGE -> stringResource(R.string.cases_direct)
        room == null -> stringResource(R.string.cases_everywhere)
        else -> stringResource(if (room.available) R.string.cases_in_room else R.string.cases_room_gone, room.name)
    }
}

/** "Open", "Claimed by Mara", "Resolved". */
@Composable
internal fun caseStatus(case: ReportCase, me: Long?): String {
    val by = case.assignedTo
    return when {
        case.status != CaseStatus.IN_REVIEW || by == null -> stringResource(statusLabel(case.status))
        by.id == me -> stringResource(R.string.cases_claimed_by_you)
        else -> stringResource(R.string.cases_claimed_by, by.username)
    }
}

@Composable
private fun CaseRow(case: ReportCase, session: SessionState, onOpen: (Long) -> Unit) {
    val title = caseTitle(case)
    val count = pluralStringResource(R.plurals.cases_reports, case.reports, case.reports)
    val line = listOf(caseStatus(case, session.user?.id), caseScope(case), count).joinToString(" · ")
    val display = session.chatPolicy?.display
    val at = case.lastAt.toString()
    ListRow(title, AnnotatedString(line), listOfNotNull(title, line, listTime(at, display, spoken = true)).joinToString(", "), "report_case:${case.id}",
        time = listTime(at, display), onClick = { onOpen(case.id) }) { Pebble(case.person.username, case.person.id, size = 48.dp) }
}

/** A read that failed, in plain words, with Try again. */
@Composable
internal fun ColumnScope.Retry(failure: ApiFailure, @StringRes offline: Int, enabled: Boolean, tag: String, onRetry: () -> Unit) {
    InlineError(if (failure.kind == FailureKind.NETWORK || failure.kind == FailureKind.TIMEOUT) stringResource(offline) else accountError(failure, refreshShown = false))
    LanternTextButton(onClick = onRetry, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(R.string.retry)) }
}
