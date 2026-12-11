package io.github.thiesi.chitchat.feature.rooms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.rooms.RoomCandidate
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomInvitation
import io.github.thiesi.chitchat.core.rooms.RoomManagementOperations
import io.github.thiesi.chitchat.core.rooms.RoomMember
import io.github.thiesi.chitchat.core.rooms.RoomSettings
import io.github.thiesi.chitchat.core.rooms.RoomSnapshot
import io.github.thiesi.chitchat.core.rooms.guestsQualify
import io.github.thiesi.chitchat.core.rooms.settings
import io.github.thiesi.chitchat.core.rooms.validRoomPersonSearch
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.core.session.notReadyFailure
import io.github.thiesi.chitchat.feature.account.AccountIdentity
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The room form as it's being filled in. Guest access is kept as chosen and only counts while the room qualifies. */
data class RoomForm(val name: String, val info: String, val visibility: String, val minimumAge: String, val quietSeconds: Int, val guests: String) {
    private val age get() = if (minimumAge.isBlank()) 0 else minimumAge.trim().toIntOrNull()
    val guestsAllowed get() = age?.let { guestsQualify(visibility, it) } == true
    /** Null while the age isn't a number. */
    fun settings(): RoomSettings? = age?.let { RoomSettings(name, info, visibility, it, quietSeconds, if (guestsAllowed) guests else "none") }
    /** The server's refusal code for what has to be fixed first. */
    fun problem(): String? = settings().let { if (it == null) "invalid_minimum_age" else it.problem() }
    override fun toString() = "RoomForm"
    companion object {
        fun of(room: RoomInfo) = RoomForm(room.name, room.infoLine, room.visibility, if (room.minimumAge == 0) "" else room.minimumAge.toString(),
            room.inactivityTimeoutSeconds, room.guestAccess)
    }
}

/** One thing to change about a room, with the people it concerns as they were shown. */
sealed interface RoomChange {
    val name: String
    class Settings(val settings: RoomSettings) : RoomChange { override val name get() = settings.name }
    class Moderator(val member: RoomMember, val moderator: Boolean) : RoomChange { override val name get() = member.username }
    class Remove(val member: RoomMember, val announce: Boolean) : RoomChange { override val name get() = member.username }
    class Invite(val person: RoomCandidate) : RoomChange { override val name get() = person.username }
    class Withdraw(val invitation: RoomInvitation) : RoomChange { override val name get() = invitation.username }
}

/** Whether the room already is the way [change] asked for. */
internal fun RoomSnapshot.has(change: RoomChange): Boolean = when (change) {
    is RoomChange.Settings -> room.settings() == change.settings.normalized()
    is RoomChange.Moderator -> members.any { it.id == change.member.id && it.role == if (change.moderator) "moderator" else "member" }
    is RoomChange.Remove -> members.none { it.id == change.member.id }
    is RoomChange.Invite -> invitations.any { it.id == change.person.id } || members.any { it.id == change.person.id }
    is RoomChange.Withdraw -> invitations.none { it.id == change.invitation.id }
}

/** The room after a change the server confirmed. [saved] is what it returned for a settings change. */
internal fun RoomSnapshot.after(change: RoomChange, saved: RoomInfo?, by: String): RoomSnapshot = when (change) {
    is RoomChange.Settings -> RoomSnapshot(saved ?: room, members, invitations)
    is RoomChange.Moderator -> RoomSnapshot(room, members.map { if (it.id != change.member.id) it else
        RoomMember(it.id, it.username, if (change.moderator) "moderator" else "member", it.joinedAt, it.here) }.sortedWith(compareBy({ ORDER.indexOf(it.role) }, { it.username.lowercase() })), invitations)
    is RoomChange.Remove -> RoomSnapshot(room, members.filterNot { it.id == change.member.id }, invitations)
    is RoomChange.Invite -> RoomSnapshot(room, members, listOf(RoomInvitation(change.person.id, change.person.username, by, null)) +
        invitations.filterNot { it.id == change.person.id })
    is RoomChange.Withdraw -> RoomSnapshot(room, members, invitations.filterNot { it.id == change.invitation.id })
}
private val ORDER = listOf("owner", "moderator", "member")

enum class ChangeResult { DONE, REFUSED,
    /** The answer was lost, and the room read afterwards isn't the way that was asked for. */
    NOT_THERE,
    /** The answer was lost and the room couldn't be read either: nothing more is sent until it has been. */
    UNSURE }
class RoomChangeOutcome(val change: RoomChange, val result: ChangeResult, val failure: ApiFailure? = null)

data class ManageRoomUi(
    val roomId: Long = 0, val snapshot: RoomSnapshot? = null, val loading: Boolean = false, val loadError: ApiFailure? = null,
    /** The server no longer lets this account look after the room, or the room is gone. */
    val lost: ApiFailure? = null,
    val working: RoomChange? = null, val outcome: RoomChangeOutcome? = null,
    /** What has been changed in the form; null while it matches the room. */
    val form: RoomForm? = null, val problem: String? = null,
    val query: String = "", val searching: Boolean = false, val results: List<RoomCandidate>? = null, val invalidQuery: Boolean = false,
    val searchError: ApiFailure? = null, val searchLimit: RateLimitNotice? = null, val searchRefusals: Int = 0,
    val inviteLimit: RateLimitNotice? = null, val inviteRefusals: Int = 0,
) {
    /** One change at a time, and none while the last one's outcome is open. */
    val canChange get() = snapshot != null && lost == null && working == null && outcome?.result != ChangeResult.UNSURE
    override fun toString() = "ManageRoomUi"
}

/**
 * Looking after one room: its settings, members and invitations. Memory only, and only for the room that is open. Each
 * change is one POST, never resent. A confirmed one is applied to what's shown. When an answer is lost the room is read
 * again, once, and says what happened; if that fails too, nothing more can be sent until Check has read it.
 *
 * A change that was sent always finishes: leaving the screen, or the app, only stops showing it.
 */
class ManageRoomViewModel(private val operations: RoomManagementOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(ManageRoomUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    /** Raised whenever another room or account takes over, so a late answer reaches nobody. */
    private var visit = 0L
    private var reading: Job? = null
    private var search: Job? = null

    init {
        viewModelScope.launch {
            session.collect { if (it.identity() != identity) { identity = it.identity(); clear() } }
        }
    }

    /** One of the room's management screens came up: reads the room. Coming back keeps what was typed. */
    fun open(roomId: Long) {
        if (roomId <= 0 || identity == null) return
        if (mutable.value.roomId != roomId) { clear(); mutable.value = ManageRoomUi(roomId = roomId) }
        load()
    }

    /** Opening, returning, Try again, and Check after a lost answer: one GET. */
    fun load() {
        val value = mutable.value
        if (value.roomId == 0L || value.working != null || value.loading) return
        val here = visit
        mutable.value = value.copy(loading = true, loadError = null)
        reading = viewModelScope.launch {
            try { read(here) } finally { if (here == visit) mutable.value = mutable.value.copy(loading = false) }
        }
    }

    /** Left for good: the other screens of this room are gone too. */
    fun leave() { if (mutable.value.roomId != 0L) clear() }

    private suspend fun read(here: Long) {
        try {
            awaitSession()
            val fresh = operations.snapshot(mutable.value.roomId)
            if (here != visit) return
            val open = mutable.value.outcome?.takeIf { it.result == ChangeResult.UNSURE }
            settle(fresh, open)
        } catch (failure: ApiFailure) {
            if (here != visit) return
            mutable.value = if (failure.status == 403 || failure.status == 404)
                ManageRoomUi(roomId = mutable.value.roomId, lost = failure) else mutable.value.copy(loadError = failure)
        }
    }

    /** [fresh] answers what became of a change whose own answer was lost. */
    private fun settle(fresh: RoomSnapshot, open: RoomChangeOutcome?) {
        val outcome = if (open == null) mutable.value.outcome else
            RoomChangeOutcome(open.change, if (fresh.has(open.change)) ChangeResult.DONE else ChangeResult.NOT_THERE)
        val saved = outcome?.result == ChangeResult.DONE && open?.change is RoomChange.Settings
        val form = mutable.value.form?.takeIf { !saved && it != RoomForm.of(fresh.room) }
        mutable.value = mutable.value.copy(snapshot = fresh, loadError = null, outcome = outcome, form = form)
    }

    fun edit(form: RoomForm) {
        val room = mutable.value.snapshot?.room ?: return
        if (mutable.value.working is RoomChange.Settings) return
        mutable.value = mutable.value.copy(form = form.takeIf { it != RoomForm.of(room) }, problem = null,
            outcome = mutable.value.outcome?.takeIf { it.result == ChangeResult.UNSURE || it.change !is RoomChange.Settings })
    }
    fun discardEdits() { if (mutable.value.working == null) mutable.value = mutable.value.copy(form = null, problem = null) }

    fun save() {
        val form = mutable.value.form ?: return
        form.problem()?.let { mutable.value = mutable.value.copy(problem = it); return }
        change(RoomChange.Settings(form.settings() ?: return))
    }
    fun setModerator(member: RoomMember, moderator: Boolean) = change(RoomChange.Moderator(member, moderator))
    fun remove(member: RoomMember, announce: Boolean) = change(RoomChange.Remove(member, announce))
    fun invite(person: RoomCandidate) = change(RoomChange.Invite(person))
    fun withdraw(invitation: RoomInvitation) = change(RoomChange.Withdraw(invitation))

    private fun change(change: RoomChange) {
        val value = mutable.value
        if (!value.canChange) return
        val here = visit
        reading?.cancel() // It would show the room from before.
        mutable.value = value.copy(working = change, loading = false, outcome = null, problem = null, loadError = null)
        viewModelScope.launch {
            var sent = false
            var saved: RoomInfo? = null
            try {
                awaitSession()
                if (here != visit) return@launch
                sent = true
                saved = send(value.roomId, change)
                if (here != visit) return@launch
                val by = session.value.user?.username.orEmpty()
                mutable.value = mutable.value.let { it.copy(working = null, snapshot = it.snapshot?.after(change, saved, by),
                    outcome = RoomChangeOutcome(change, ChangeResult.DONE), form = if (change is RoomChange.Settings) null else it.form,
                    results = if (change is RoomChange.Invite) it.results?.filterNot { row -> row.id == change.person.id } else it.results,
                    inviteLimit = if (change is RoomChange.Invite) null else it.inviteLimit) }
            } catch (failure: ApiFailure) {
                if (here != visit) return@launch
                if (sent && failure.answerLost()) {
                    mutable.value = mutable.value.copy(working = null, loading = true, outcome = RoomChangeOutcome(change, ChangeResult.UNSURE, failure))
                    read(here)
                    if (here == visit) mutable.value = mutable.value.copy(loading = false)
                } else refused(here, change, failure)
            } finally {
                if (here == visit && mutable.value.working === change) mutable.value = mutable.value.copy(working = null)
            }
        }
    }

    private suspend fun refused(here: Long, change: RoomChange, failure: ApiFailure) {
        if (change is RoomChange.Invite && failure.isRateBudgetRefusal()) {
            mutable.value = mutable.value.let { it.copy(working = null, inviteRefusals = it.inviteRefusals + 1,
                inviteLimit = RateLimitNotice(RateBudget.ROOM_INVITE, failure.retryAfterSeconds != null)) }
            return
        }
        mutable.value = mutable.value.copy(working = null, outcome = RoomChangeOutcome(change, ChangeResult.REFUSED, failure))
        // The room changed under the list that was shown, or this account lost it: read it again.
        if (failure.status in setOf(403, 404, 409)) {
            mutable.value = mutable.value.copy(loading = true)
            read(here)
            if (here == visit) mutable.value = mutable.value.copy(loading = false)
        }
    }

    private suspend fun send(roomId: Long, change: RoomChange): RoomInfo? {
        when (change) {
            is RoomChange.Settings -> return operations.update(roomId, change.settings)
            is RoomChange.Moderator -> operations.setModerator(roomId, change.member.id, change.moderator)
            is RoomChange.Remove -> operations.remove(roomId, change.member.id, change.announce)
            is RoomChange.Invite -> operations.invite(roomId, change.person.id)
            is RoomChange.Withdraw -> operations.withdraw(roomId, change.invitation.id)
        }
        return null
    }

    fun updateQuery(text: String) {
        search?.cancel()
        mutable.value = mutable.value.let { it.copy(query = text, results = null, searching = false, invalidQuery = false, searchError = null,
            searchLimit = it.searchLimit?.takeIf { limit -> limit.knownWait }, inviteLimit = it.inviteLimit?.takeIf { limit -> limit.knownWait },
            outcome = it.outcome?.takeIf { last -> last.result == ChangeResult.UNSURE }) }
    }

    /** One explicit lookup of names starting with the text. */
    fun search() {
        val value = mutable.value
        val name = value.query.trim()
        if (value.roomId == 0L || value.searching || value.lost != null) return
        if (!validRoomPersonSearch(name)) { mutable.value = value.copy(invalidQuery = true); return }
        val here = visit
        mutable.value = value.copy(searching = true, invalidQuery = false, searchError = null)
        search = viewModelScope.launch {
            try {
                awaitSession()
                val found = operations.candidates(value.roomId, name)
                if (here == visit) mutable.value = mutable.value.copy(searching = false, results = found, searchLimit = null)
            } catch (failure: ApiFailure) {
                if (here != visit) return@launch
                mutable.value = mutable.value.let {
                    if (failure.isRateBudgetRefusal()) it.copy(searching = false, searchRefusals = it.searchRefusals + 1,
                        searchLimit = RateLimitNotice(RateBudget.ROOM_INVITABLE_USER_SEARCH, failure.retryAfterSeconds != null))
                    else it.copy(searching = false, searchError = failure) }
            }
        }
    }

    /** A session update on returning to the app isn't a failure: wait for it, then say what's wrong if anything is. */
    private suspend fun awaitSession() {
        val expected: AccountIdentity = identity ?: throw CancellationException("No account")
        val ready = withTimeoutOrNull(30_000) { session.first { !it.busy || it.identity() != expected } } ?: throw session.value.notReadyFailure()
        if (ready.identity() != expected) throw CancellationException("Session changed")
    }

    private fun clear() { visit++; reading?.cancel(); search?.cancel(); mutable.value = ManageRoomUi() }

    companion object {
        fun factory(operations: RoomManagementOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { ManageRoomViewModel(operations) }
        }
    }
}

/** The change may have happened even though nothing usable came back. */
private fun ApiFailure.answerLost() = kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.TLS, FailureKind.REDIRECT,
    FailureKind.INCOMPATIBLE, FailureKind.TOO_LARGE) || (status ?: 0) >= 500
