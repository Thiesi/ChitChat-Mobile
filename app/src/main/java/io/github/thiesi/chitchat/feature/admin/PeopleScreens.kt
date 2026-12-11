package io.github.thiesi.chitchat.feature.admin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.admin.DirectoryBan
import io.github.thiesi.chitchat.core.admin.DirectoryMute
import io.github.thiesi.chitchat.core.admin.DirectoryPerson
import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeopleSort
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.ExternalLinkChoice
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.ListRow
import io.github.thiesi.chitchat.core.ui.LoadingRows
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.RateWaitDialogLine
import io.github.thiesi.chitchat.core.ui.listTime
import io.github.thiesi.chitchat.core.ui.messageTime
import io.github.thiesi.chitchat.core.ui.noBreakDate
import io.github.thiesi.chitchat.feature.account.AccountRow
import io.github.thiesi.chitchat.feature.moderation.Retry
import io.github.thiesi.chitchat.feature.moderation.offersModeration
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId

/** The server-wide roles, highest first; anything else (member, unknown) has no name here. */
private val GLOBAL_ROLES = listOf("super_admin" to R.string.role_super_admin, "admin" to R.string.role_admin,
    "chat_admin" to R.string.role_chat_admin, "global_moderator" to R.string.role_global_moderator)
/** A pill on one line; a name that wraps at large text keeps its letters inside the corners (P-78). */
internal val RolePill = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
@StringRes internal fun highestRole(roles: List<String>): Int? = GLOBAL_ROLES.firstOrNull { it.first in roles }?.second

/** A row that leads to the server's own administration pages, after the explicit choice that every link out of the app has. */
@Composable
internal fun AdminWebsite(session: SessionState, tag: String, entry: @Composable (onOpen: () -> Unit) -> Unit) {
    val origin = session.server?.value ?: return
    var choosing by rememberSaveable { mutableStateOf(false) }
    entry { choosing = true }
    if (choosing) ExternalLinkChoice(origin + "admin.php", stringResource(R.string.admin_website), tag) { choosing = false }
}

/** Everyone with an account: search, a filter with the server's counts, two orders, and More. */
@Composable
fun PeopleScreen(model: PeopleViewModel, session: SessionState, onOpen: (Long) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.load() }
    val people = state.people
    LazyColumn(Modifier.fillMaxSize().testTag("people")) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.refused) { Text(stringResource(R.string.people_refused), Modifier.testTag("people_refused")); return@Column }
                SearchField(state, model)
                Choices(state, model)
                if (state.loading && people != null) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("people_busy"))
                RateWaitDialogLine(session, state.limit, R.string.people_rate, R.string.people_rate_unknown, "people_rate", parity = state.refusals % 2 == 1)
                state.error?.let { Retry(it, R.string.people_load_failed, !state.loading && !state.loadingMore, "people_retry", model::load) }
                if (people?.isEmpty() == true && !state.loading) Text(stringResource(R.string.people_empty), Modifier.padding(vertical = 8.dp).testTag("people_empty"),
                    color = ChitChatTheme.colors.textMuted)
            }
        }
        if (people == null) {
            if (state.loading) item(key = "loading") { LoadingRows(Lantern.person, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            return@LazyColumn
        }
        items(people, key = { it.id }) { PersonRow(it, session, onOpen) }
        if (state.next != null) item(key = "more") {
            LanternOutlinedButton(onClick = model::more, enabled = !state.loading && !state.loadingMore,
                modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("people_more")) { Text(stringResource(R.string.cases_more)) }
        }
    }
}

@Composable
private fun SearchField(state: PeopleUi, model: PeopleViewModel) {
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); model.search() }
    OutlinedTextField(state.typed, model::type, Modifier.fillMaxWidth().testTag("people_query"), label = { Text(stringResource(R.string.people_search)) },
        singleLine = true, shape = MaterialTheme.shapes.medium, isError = state.invalid,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }))
    if (state.invalid) InlineError(stringResource(R.string.people_search_invalid))
    // Only there when it would do something: the keyboard's own Search key does the same.
    if (state.typed.trim() != state.query.search) PrimaryButton(onClick = submit, Modifier.testTag("people_search")) { Text(stringResource(R.string.people_search_button)) }
}

@Composable
private fun Choices(state: PeopleUi, model: PeopleViewModel) {
    val number = remember { NumberFormat.getIntegerInstance() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (filter in PeopleFilter.entries) {
            val label = stringResource(filterLabel(filter))
            val count = state.counts?.get(filter)
            FilterChip(state.query.filter == filter, { model.show(filter) },
                { Text(if (count == null) label else stringResource(R.string.people_count, label, number.format(count))) },
                Modifier.heightIn(min = 48.dp).testTag("people_filter:${filter.name}"))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((sort, label) in listOf(PeopleSort.ACCOUNT to R.string.people_sort_account, PeopleSort.RECENT to R.string.people_sort_recent))
            FilterChip(state.query.sort == sort, { model.order(sort) }, { Text(stringResource(label)) }, Modifier.heightIn(min = 48.dp).testTag("people_sort:${sort.name}"))
    }
}

@StringRes
private fun filterLabel(filter: PeopleFilter) = when (filter) {
    PeopleFilter.EVERYONE -> R.string.people_everyone
    PeopleFilter.STAFF -> R.string.people_staff
    PeopleFilter.BANNED -> R.string.people_banned
    PeopleFilter.MUTED -> R.string.people_muted
    PeopleFilter.CLOSING -> R.string.people_closing
}

@Composable private fun moment(at: Instant, session: SessionState) = messageTime(at.toString(), session.chatPolicy?.display)
@Composable private fun date(at: Instant) = noBreakDate(at.atZone(ZoneId.systemDefault()), io.github.thiesi.chitchat.core.ui.shownLocale())

@Composable
private fun banLine(ban: DirectoryBan, session: SessionState) =
    ban.until?.let { stringResource(R.string.moderation_banned_until, moment(it, session)) } ?: stringResource(R.string.moderation_banned_open)

@Composable
private fun muteLine(mute: DirectoryMute, session: SessionState): String {
    val until = mute.until?.let { moment(it, session) }
    val room = mute.room ?: return until?.let { stringResource(R.string.moderation_muted_until, it) } ?: stringResource(R.string.moderation_muted_open)
    val line = until?.let { stringResource(R.string.people_muted_room_until, room, it) } ?: stringResource(R.string.people_muted_room_open, room)
    return if (mute.rooms > 1) pluralStringResource(R.plurals.people_muted_more_rooms, mute.rooms - 1, line, mute.rooms - 1) else line
}

/** The one thing to know about someone at a glance: what stops them, then that they're leaving, then when they were here. */
@Composable
private fun personLine(person: DirectoryPerson, session: SessionState, spoken: Boolean): String {
    val ban = person.ban
    val mute = person.mute
    val closes = person.closes
    return when {
        ban != null -> banLine(ban, session)
        mute != null -> muteLine(mute, session)
        closes != null -> stringResource(R.string.people_closes, date(closes))
        else -> signedInLine(person, session, spoken)
    }
}

@Composable
private fun signedInLine(person: DirectoryPerson, session: SessionState, spoken: Boolean) =
    listTime(person.lastSignIn?.toString(), session.chatPolicy?.display, spoken)?.let { stringResource(R.string.people_signed_in, it) } ?: stringResource(R.string.people_never)

@Composable
private fun PersonRow(person: DirectoryPerson, session: SessionState, onOpen: (Long) -> Unit) {
    val steward = SpanStyle(color = ChitChatTheme.colors.steward)
    val alert = SpanStyle(color = MaterialTheme.colorScheme.error)
    val role = highestRole(person.roles)?.let { stringResource(it) }
    val line = personLine(person, session, spoken = false)
    val spoken = personLine(person, session, spoken = true)
    ListRow(person.username, buildAnnotatedString {
        if (role != null) { withStyle(steward) { append(role) }; append(" · ") }
        if (person.ban != null || person.mute != null) withStyle(alert) { append(line) } else append(line)
    }, listOfNotNull(person.username, role, spoken).joinToString(", "), "person:${person.id}", wholeLine = true, onClick = { onOpen(person.id) }) {
        Pebble(person.username, person.id, size = 48.dp)
    }
}

/**
 * Someone, for whoever looks after the server: what applies to them now, and the way to the moderation sheet, which says
 * what may be done. [sheetOpen] is that sheet over this screen; once it's closed, what it changed is read again.
 */
@Composable
fun PersonScreen(model: PeopleViewModel, session: SessionState, id: Long, sheetOpen: Boolean, onModerate: (ProfileSnapshot) -> Unit, onReports: ((Long, String) -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.open(id) }
    var covered by remember { mutableStateOf(false) }
    LaunchedEffect(sheetOpen) { if (sheetOpen) covered = true else if (covered) { covered = false; model.open(id) } }
    val colors = ChitChatTheme.colors
    val shown = state.open?.takeIf { it.id == id } ?: return
    val person = shown.person
    val profile = shown.profile
    val name = person?.username ?: profile?.profile?.username
    Column(Modifier.fillMaxWidth().testTag("person"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (name != null) Row(Modifier.semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Pebble(name, id, size = 64.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleLarge)
                person?.roles?.let(::highestRole)?.let { Text(stringResource(it), Modifier.testTag("person_role").background(colors.steward, RolePill)
                    .padding(horizontal = 10.dp, vertical = 2.dp), color = colors.onSteward, style = MaterialTheme.typography.labelMedium) }
            }
        }
        if (shown.gone) Text(stringResource(R.string.person_gone), Modifier.testTag("person_gone").semantics { liveRegion = LiveRegionMode.Polite })
        if (shown.loading) { if (name == null) LoadingRows(Lantern.person) else LinearProgressIndicator(Modifier.fillMaxWidth().testTag("person_busy")) }
        shown.error?.let { Retry(it, R.string.person_load_failed, !shown.loading, "person_retry") { model.open(id) } }
        if (person != null) {
            person.ban?.let { ban -> Restriction(banLine(ban, session), "person_ban") {
                if (ban.reason.isNotBlank()) Text(stringResource(R.string.person_reason, ban.reason))
                Text(stringResource(R.string.person_banned_by, ban.by, date(ban.since)), color = colors.textMuted)
            } }
            person.mute?.let { mute -> Restriction(muteLine(mute, session), "person_mute") }
            person.closes?.let { Text(stringResource(R.string.person_closing, date(it)), Modifier.testTag("person_closing")) }
            Column(Modifier.testTag("person_facts"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.person_joined, date(person.joined)))
                Text(signedInLine(person, session, spoken = false))
            }
        }
        if (name != null && profile != null && profile.offersModeration()) PrimaryButton(onClick = { onModerate(profile) }, Modifier.fillMaxWidth().testTag("person_moderate"),
            enabled = !shown.loading && shown.error == null) { Text(stringResource(R.string.moderation_open, name)) }
        if (name != null && onReports != null) AccountRow(stringResource(R.string.person_reports, name), null, "person_reports") { onReports(id, name) }
        if (person != null) Column {
            Text(stringResource(R.string.person_website), color = colors.textMuted)
            AdminWebsite(session, "person_website") { open ->
                LanternTextButton(onClick = open, modifier = Modifier.heightIn(min = 48.dp).testTag("person_website")) { Text(stringResource(R.string.admin_open_website)) }
            }
        }
    }
}

@Composable
private fun Restriction(title: String, tag: String, more: @Composable () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().background(ChitChatTheme.colors.raised, MaterialTheme.shapes.medium).padding(16.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        more()
    }
