package io.github.thiesi.chitchat.feature.rooms

import io.github.thiesi.chitchat.core.session.notReadyFailure
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.realtime.RealtimeController
import io.github.thiesi.chitchat.core.realtime.RealtimePhase
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.rooms.RoomOwnershipOperations
import io.github.thiesi.chitchat.core.rooms.canCreateRooms
import io.github.thiesi.chitchat.core.rooms.validateRoomCreation
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Deliberately only VM memory: room drafts and lookup IDs never enter saved-instance state. */
data class RoomDraft(
    val key: String = "", val name: String = "", val info: String = "",
    val visibility: String = "public", val minimumAge: String = "",
    val quietSeconds: Int = 0, val guestAccess: String = "none",
    /** The short name was typed by hand, so it no longer follows the room's name. */
    val ownKey: Boolean = false,
) {
    fun form() = RoomForm(name, info, visibility, minimumAge, quietSeconds, guestAccess)
    fun with(form: RoomForm) = copy(key = if (ownKey) key else suggestedRoomKey(form.name), name = form.name, info = form.info,
        visibility = form.visibility, minimumAge = form.minimumAge, quietSeconds = form.quietSeconds, guestAccess = form.guests)
    /** Null while the age isn't a number. The guest choice only goes out while the room qualifies for it. */
    fun request(): CreateRoom? = form().settings()?.let {
        CreateRoom(key, it.name, it.infoLine, it.visibility, it.minimumAge, it.inactivityTimeoutSeconds, it.guestAccess) }
}

/** A short name the server accepts, made from the room's name; empty when there's nothing to make one of. */
internal fun suggestedRoomKey(name: String): String {
    val plain = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("ß", "ss")
    val key = plain.lowercase(java.util.Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).trimEnd('-')
    return key.takeIf { it.length >= 3 }.orEmpty()
}

data class RoomsUiState(
    val rooms: List<RoomInfo> = emptyList(), val loaded: Boolean = false,
    val busy: Boolean = false, val stale: Boolean = true,
    val selected: RoomInfo? = null, val detailOpen: Boolean = false,
    val leaveConfirmation: Boolean = false, val lookup: String = "",
    val draft: RoomDraft? = null, val error: ApiFailure? = null,
    val validation: String? = null, val mutationUncertain: Boolean = false,
    val notice: String? = null,
    val syncing: Boolean = false,
    val syncError: ApiFailure? = null,
    /** Find your people (O2b): the listed room whose Join was chosen last; its row shows that attempt's outcome. */
    val joinTarget: Long? = null,
    /** A definite refusal of [joinTarget]'s join, already reconciled by a list GET; Join stays a fresh explicit choice. */
    val joinRefusal: ApiFailure? = null,
)

class RoomsViewModel(private val operations: RoomOperations, private val realtime: RealtimeController? = null,
    ownership: RoomOwnershipOperations? = null, account: AccountOperations? = null) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(RoomsUiState())
    val state = mutable.asStateFlow()

    /** Ownership transfer for the open detail (P-217); absent without its capabilities. */
    private val transferFlow = if (ownership != null && account != null) RoomTransferFlow(viewModelScope, ownership, account,
        identity = { session.value.identity() }, reread = ::rereadRoom, unavailable = ::roomUnavailable,
        adopt = { room -> if (mutable.value.selected?.id == room.id) mutable.value = mutable.value.copy(selected = room) }) else null
    val transfer: StateFlow<RoomTransferUi?> = transferFlow?.state ?: MutableStateFlow(null)
    fun retryTransferCheck() { transferFlow?.retry() }
    fun openTransferPicker() { transferFlow?.openPicker() }
    fun closeTransferPicker() { transferFlow?.closePicker() }
    fun filterTransfer(text: String) { transferFlow?.filter(text) }
    fun chooseTransferTarget(member: io.github.thiesi.chitchat.core.rooms.RoomTransferMember) { transferFlow?.choose(member) }
    fun cancelTransferConfirm() { transferFlow?.cancelConfirm() }
    fun confirmTransfer() { if (canMutate()) transferFlow?.confirm() }
    fun verifyTransfer(secret: String, proof: io.github.thiesi.chitchat.core.account.StepUpProof) { transferFlow?.verify(secret, proof) }
    fun cancelTransferVerification() { transferFlow?.cancelVerification() }
    fun checkTransferRoom() { transferFlow?.checkRoom() }
    private fun openTransfer(room: RoomInfo?) {
        if (room != null && mutable.value.detailOpen) transferFlow?.open(room, session.value.user?.roles.orEmpty())
    }
    private var identity = session.value.identity()
    private var sequence = 0L
    private var job: Job? = null
    private var mutationInFlight = false
    private var foreground = false
    private var pendingSync = 0L
    private var attemptedSync = 0L

    init {
        viewModelScope.launch {
            session.collect { current ->
                if (current.identity() != identity) {
                    transferFlow?.retire()
                    retire()
                    identity = current.identity()
                    mutable.value = RoomsUiState()
                    if (foreground && identity != null) refresh()
                } else drainSync()
            }
        }
    }

    /** The screen that last brought this model to the foreground; only its departure may end that (no late-stop race). */
    private var foregroundOwner: Any? = null

    fun foreground(owner: Any = Unit) {
        foregroundOwner = owner
        foreground = true; if (realtime != null && mutable.value.loaded) invalidate() else refresh()
    }

    /**
     * A navigation departure, not an app stop: nothing is cancelled (a POST or GET in flight finishes and reconciles),
     * and only the screen that last foregrounded the model ends its foreground. A screen whose exit transition ends after
     * a newer screen sharing this model has started (Rooms under Find your people) changes nothing (defect found
     * post-merge in O2b, unreleased).
     */
    fun departed(owner: Any) {
        if (foregroundOwner !== owner) return
        foreground = false
        foregroundOwner = null
        transferFlow?.retire() // Private transfer facts never outlive the screen that showed them.
    }

    fun invalidate() {
        if (session.value.identity() == null || session.value.identity() != identity) return
        pendingSync++
        drainSync()
    }

    fun connectionLost() { if (mutable.value.loaded) mutable.value = mutable.value.copy(stale = true) }

    private fun drainSync() {
        if (!foreground || mutable.value.busy || mutable.value.syncing || pendingSync <= attemptedSync ||
            session.value.busy || realtime?.state?.value?.phase == RealtimePhase.OFFLINE) return
        attemptedSync = pendingSync
        start(false, automatic = true) { current -> reconcile(current, automatic = true) }
    }

    /** A genuine app stop: cancels what is running (M3a), whichever screen owned the foreground. */
    fun background() {
        foreground = false
        foregroundOwner = null
        transferFlow?.background() // Private transfer facts outlive the foreground only under a waiting proof.
        cancelRequest()
    }

    fun cancelRequest() {
        val uncertain = mutationInFlight || mutable.value.mutationUncertain
        retire()
        mutable.value = mutable.value.copy(busy = false, syncing = false, stale = true, leaveConfirmation = false,
            mutationUncertain = uncertain, notice = if (uncertain) "unconfirmed" else "cancelled")
    }

    /** Navigation uses the same cancellation rule as a real background transition. */
    fun cancel() { transferFlow?.retire(); background() }

    fun refresh() {
        if (mutable.value.busy || session.value.identity() == null) return
        start(false) { current -> reconcile(current) }
    }

    fun updateLookup(value: String) {
        if (!mutable.value.busy) mutable.value = mutable.value.copy(lookup = value, validation = null)
    }

    fun lookup() {
        val id = mutable.value.lookup.trim().toLongOrNull()
        if (id == null || id <= 0) { mutable.value = mutable.value.copy(validation = "invalid_room_id"); return }
        select(id)
    }

    fun select(id: Long) {
        if (mutable.value.busy || id <= 0) return
        mutable.value = mutable.value.copy(selected = null, detailOpen = true, validation = null, error = null)
        start(false) { current ->
            val room = try { operations.detail(id) }
            catch (failure: ApiFailure) {
                current()
                if (failure.status in setOf(403, 404)) mutable.value = mutable.value.copy(rooms = mutable.value.rooms.filterNot { it.id == id })
                throw failure
            }
            current()
            mutable.value = mutable.value.copy(selected = room)
            openTransfer(room)
        }
    }

    fun closeDetail() {
        if (mutable.value.busy) return
        transferFlow?.retire()
        mutable.value = mutable.value.copy(selected = null, detailOpen = false, leaveConfirmation = false, error = null)
    }

    fun confirmLeave(show: Boolean) {
        if (!mutable.value.busy && mutable.value.selected?.memberRole != "owner")
            mutable.value = mutable.value.copy(leaveConfirmation = show)
    }

    fun join() {
        val room = mutable.value.selected ?: return
        if (room.isMember || !canMutate()) return
        start(true) { current ->
            val joined = operations.join(room.id)
            current()
            mutable.value = mutable.value.copy(selected = joined, notice = "joined")
            openTransfer(joined)
            mutationInFlight = false
            reconcile(current)
        }
    }

    /**
     * Find your people (onboarding.md step 5, P-54): one explicit, confirmed join of a listed public room. One POST,
     * then the ordinary list reconcile; "Joined" comes only from that confirmed membership.
     * - A definite refusal has a known outcome: the list GET reconciles at once (M3a), the refusal shows on its row, and
     *   other rooms stay joinable. Joining that room again is a fresh explicit choice, never a resend.
     * - An ambiguous failure leaves the directory uncertain, so canMutate refuses any join until Check room (a GET).
     */
    fun joinListed(id: Long) {
        val room = mutable.value.rooms.firstOrNull { it.id == id } ?: return
        if (room.isMember || room.visibility != "public" || !canMutate()) return
        mutable.value = mutable.value.copy(joinTarget = id, joinRefusal = null)
        start(true) { current ->
            try { operations.join(id) }
            catch (failure: ApiFailure) {
                if (failure.isAmbiguous()) throw failure
                current()
                mutationInFlight = false
                reconcile(current)
                mutable.value = mutable.value.copy(joinRefusal = failure)
                return@start
            }
            current()
            mutationInFlight = false
            mutable.value = mutable.value.copy(notice = "joined")
            reconcile(current)
        }
    }

    fun leave() {
        val room = mutable.value.selected ?: return
        if (!room.isMember || room.memberRole == "owner" || !mutable.value.leaveConfirmation || !canMutate()) return
        mutable.value = mutable.value.copy(leaveConfirmation = false)
        start(true) { current ->
            operations.leave(room.id)
            current()
            mutationInFlight = false
            mutable.value = mutable.value.copy(selected = null, detailOpen = false, notice = "left")
            reconcile(current)
        }
    }

    fun showCreate() {
        if (!mutable.value.busy && canCreateRooms(session.value.user))
            mutable.value = mutable.value.copy(draft = mutable.value.draft ?: RoomDraft(), validation = null, error = null)
    }

    fun updateDraft(value: RoomDraft) {
        if (!mutable.value.busy && mutable.value.draft != null) mutable.value = mutable.value.copy(draft = value, validation = null)
    }

    fun closeCreate() {
        if (!mutable.value.busy) mutable.value = mutable.value.copy(draft = null, validation = null, error = null)
    }

    fun create() {
        if (!canMutate() || !canCreateRooms(session.value.user)) return
        val request = mutable.value.draft?.request()
        val invalid = if (request == null) "invalid_minimum_age" else validateRoomCreation(request)
        if (invalid != null) { mutable.value = mutable.value.copy(validation = invalid); return }
        start(true) { current ->
            val created = operations.create(checkNotNull(request))
            current()
            mutationInFlight = false
            mutable.value = mutable.value.copy(draft = null, selected = created, detailOpen = true, notice = "created")
            reconcile(current)
        }
    }

    private fun canMutate(): Boolean {
        val current = session.value
        return current.identity() != null && !current.busy && !current.refreshRequired && !current.storageWarning &&
            current.retryAtMillis <= System.currentTimeMillis() && !mutable.value.busy &&
            !mutable.value.stale && !mutable.value.mutationUncertain
    }

    private suspend fun reconcile(current: () -> Unit, automatic: Boolean = false) {
        val revision = pendingSync
        var rooms = operations.list()
        current()
        val selectedId = mutable.value.selected?.id
        var selected = mutable.value.selected
        if (mutable.value.detailOpen && selectedId != null) {
            try { selected = operations.detail(selectedId) }
            catch (failure: ApiFailure) {
                current()
                if (failure.status !in setOf(403, 404)) throw failure
                selected = null
                rooms = rooms.filterNot { it.id == selectedId }
            }
        }
        current()
        mutable.value = mutable.value.copy(rooms = rooms, loaded = true, stale = false, selected = selected,
            detailOpen = mutable.value.detailOpen && selected != null,
            mutationUncertain = automatic && mutable.value.mutationUncertain, syncError = null)
        attemptedSync = maxOf(attemptedSync, revision)
        if (mutable.value.detailOpen) openTransfer(selected) else transferFlow?.retire()
    }

    /**
     * The transfer flow's explicit re-read of the room and the directory. It never throws a request failure into the
     * flow. A failed GET is reported as unconfirmed (the current room stays, the directory is marked stale); a 403/404
     * is a confirmed answer that the room is gone.
     */
    private suspend fun rereadRoom(id: Long): RoomReread {
        val expected = session.value.identity()
        return try {
            val room = operations.detail(id)
            val rooms = operations.list()
            if (session.value.identity() != expected) throw CancellationException("Session changed")
            mutable.value = mutable.value.copy(rooms = rooms, loaded = true, stale = false,
                selected = if (mutable.value.selected?.id == id) room else mutable.value.selected)
            RoomReread(room, confirmed = true)
        } catch (failure: ApiFailure) {
            if (session.value.identity() != expected) throw CancellationException("Session changed")
            if (failure.status in setOf(403, 404)) { roomUnavailable(id, failure); RoomReread(null, confirmed = true) }
            else { mutable.value = mutable.value.copy(stale = true); RoomReread(mutable.value.selected?.takeIf { it.id == id }, confirmed = false) }
        }
    }

    /** The existing room-unavailable path, as for a failed detail GET. */
    private fun roomUnavailable(id: Long, failure: ApiFailure) {
        transferFlow?.retire()
        mutable.value = mutable.value.copy(rooms = mutable.value.rooms.filterNot { it.id == id },
            selected = if (mutable.value.selected?.id == id) null else mutable.value.selected, error = failure)
    }

    private fun start(mutation: Boolean, automatic: Boolean = false, action: suspend (() -> Unit) -> Unit) {
        if (mutable.value.busy) return
        val expected = session.value.identity() ?: return
        if (expected != identity) return
        if (mutable.value.syncing) {
            if (automatic) return
            sequence++; job?.cancel(); attemptedSync = 0 // A user action can cancel a GET, never a POST.
        }
        val attempt = ++sequence
        mutable.value = mutable.value.copy(busy = !automatic, syncing = automatic,
            error = if (automatic) mutable.value.error else null,
            validation = if (automatic) mutable.value.validation else null,
            notice = if (automatic) mutable.value.notice else null)
        mutationInFlight = false
        job = viewModelScope.launch {
            try {
                // App-level foreground validation owns the session. Never race a POST against it.
                val ready = withTimeoutOrNull(30_000) { session.first { !it.busy || it.identity() != expected } }
                    ?: throw session.value.notReadyFailure() // #426: still connecting, never a network failure
                if (ready.identity() != expected || attempt != sequence) throw CancellationException("Session changed")
                if (ready.refreshRequired || ready.storageWarning) throw ready.notReadyFailure()
                if (ready.retryAtMillis > System.currentTimeMillis()) throw ApiFailure(FailureKind.HTTP, 429)
                mutationInFlight = mutation
                action { ensureCurrent(expected, attempt) }
            } catch (cancelled: CancellationException) {
                if (attempt == sequence) mutable.value = mutable.value.copy(stale = true,
                    mutationUncertain = mutable.value.mutationUncertain || mutationInFlight)
                throw cancelled
            } catch (failure: ApiFailure) {
                if (attempt == sequence && session.value.identity() == expected) {
                    mutable.value = if (automatic) mutable.value.copy(syncError = failure, stale = true)
                    else mutable.value.copy(error = failure, stale = true,
                        mutationUncertain = mutable.value.mutationUncertain || (mutationInFlight && failure.isAmbiguous()))
                }
            } finally {
                if (attempt == sequence) {
                    mutationInFlight = false; mutable.value = mutable.value.copy(busy = false, syncing = false)
                    drainSync()
                }
            }
        }
    }

    private fun ensureCurrent(expected: Identity, attempt: Long) {
        if (attempt != sequence || session.value.identity() != expected) throw CancellationException("Session changed")
    }

    private fun retire() { sequence++; job?.cancel(); job = null; mutationInFlight = false; pendingSync = 0; attemptedSync = 0 }

    private data class Identity(val server: String?, val generation: Long, val id: Long, val version: Int)
    private fun SessionState.identity(): Identity? = user?.takeIf { signedIn }
        ?.let { Identity(server?.value, generation, it.id, it.sessionVersion) }
    private fun ApiFailure.isAmbiguous() = kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT,
        FailureKind.TLS, FailureKind.REDIRECT, FailureKind.INCOMPATIBLE, FailureKind.TOO_LARGE) || (status ?: 0) >= 500

    companion object {
        fun factory(operations: RoomOperations, realtime: RealtimeController? = null,
            ownership: RoomOwnershipOperations? = null, account: AccountOperations? = null): ViewModelProvider.Factory = viewModelFactory {
            initializer { RoomsViewModel(operations, realtime, ownership, account) }
        }
    }
}
