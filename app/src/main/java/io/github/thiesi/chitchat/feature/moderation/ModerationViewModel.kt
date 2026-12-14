package io.github.thiesi.chitchat.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.moderation.ModerationAction
import io.github.thiesi.chitchat.core.moderation.ModerationKind
import io.github.thiesi.chitchat.core.moderation.ModerationOperations
import io.github.thiesi.chitchat.core.moderation.ModerationSpan
import io.github.thiesi.chitchat.core.moderation.guestKinds
import io.github.thiesi.chitchat.core.moderation.moderationReasonTooLong
import io.github.thiesi.chitchat.core.moderation.roomKinds
import io.github.thiesi.chitchat.core.moderation.serverKinds
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.feature.account.answerLost
import io.github.thiesi.chitchat.feature.account.awaitReady
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What can be done to the person everywhere, with the picture, which the profile reports on its own. */
internal fun ProfileSnapshot.everywhereKinds(): List<ModerationKind> = moderation?.serverKinds().orEmpty().let { kinds ->
    if (!profile.canRemoveAvatar || !profile.hasAvatar) kinds
    else kinds.takeWhile { it != ModerationKind.SIGN_OUT && it != ModerationKind.BAN && it != ModerationKind.UNBAN }
        .let { it + ModerationKind.REMOVE_PICTURE + kinds.drop(it.size) }
}
internal fun ProfileSnapshot.kinds() = moderation?.roomKinds().orEmpty() + everywhereKinds() + moderation?.guestKinds().orEmpty()

/** Whether the card has anything to open. */
internal fun ProfileSnapshot.offersModeration() = kinds().isNotEmpty()

/** One decision being made. Nothing is chosen for the person except that the room isn't told. */
data class ModerationForm(val kind: ModerationKind, val span: ModerationSpan? = null, val reason: String = "", val announce: Boolean = false) {
    val tooLong get() = moderationReasonTooLong(reason)
    /** Only a length this kind offers: the server takes no other, and none may reach the request. */
    val spanValid get() = if (kind.spans.isEmpty()) span == null else span in kind.spans
    val complete get() = spanValid && !tooLong && (!kind.reasonRequired || reason.isNotBlank())
    override fun toString() = "ModerationForm($kind)"
}

enum class ModerationResult { DONE, REFUSED,
    /** The answer was lost, and the person's profile read afterwards says it didn't happen. */
    NOT_THERE,
    /** The answer was lost and the profile couldn't be read either: nothing more is sent until it has been. */
    UNSURE,
    /** The answer was lost, and a profile doesn't say whether this happened. */
    UNKNOWABLE }
/** [name] is the person's name when it was decided: requiring a new one changes it. */
class ModerationOutcome(val action: ModerationAction, val name: String, val result: ModerationResult, val failure: ApiFailure? = null)

data class ModerationUi(
    /** The screen the sheet belongs to; null while nothing is open. */
    val origin: String? = null, val snapshot: ProfileSnapshot? = null, val loading: Boolean = false, val loadError: ApiFailure? = null,
    /** The account or the visit is over: nothing is left to do. */
    val gone: Boolean = false,
    val form: ModerationForm? = null, val working: ModerationAction? = null, val outcome: ModerationOutcome? = null,
    val limit: RateLimitNotice? = null, val refusals: Int = 0,
) {
    val open get() = origin != null && snapshot != null
    /** One at a time, from current facts, and not while the last one's outcome is open. */
    val canAct get() = open && !gone && working == null && !loading && loadError == null && outcome?.result != ModerationResult.UNSURE
    override fun toString() = "ModerationUi"
}

/**
 * Whether [action] shows in the profile read afterwards, or null when a profile can't tell. [this] is that profile; [before]
 * is the one the decision was made from.
 */
internal fun ProfileSnapshot.shows(action: ModerationAction): Boolean? {
    val room = moderation?.room
    val all = moderation?.everywhere
    return when (action.kind) {
        ModerationKind.MAKE_MODERATOR -> room?.let { it.role == "moderator" }
        ModerationKind.REMOVE_MODERATOR -> room?.let { it.role != "moderator" }
        ModerationKind.REMOVE_FROM_ROOM -> room?.let { it.role == null }
        ModerationKind.MUTE_IN_ROOM -> room?.let { it.mute != null }
        ModerationKind.UNMUTE_IN_ROOM -> room?.let { it.mute?.id != action.restriction }
        ModerationKind.MUTE_EVERYWHERE -> all?.let { it.mute != null }
        ModerationKind.UNMUTE_EVERYWHERE -> all?.let { it.mute?.id != action.restriction }
        ModerationKind.BAN -> all?.let { it.ban != null }
        ModerationKind.UNBAN -> all?.let { it.ban == null }
        ModerationKind.REQUIRE_NAME -> all?.nameRequired
        ModerationKind.REMOVE_PICTURE -> !profile.hasAvatar
        ModerationKind.END_VISIT -> moderation?.guest?.let { !it.canEnd }
        ModerationKind.SIGN_OUT, ModerationKind.BLOCK_CONNECTION -> null
    }
}

/**
 * Moderating the person whose profile card it was opened from (docs/design/moderation.md). Memory only: the reason is never
 * saved. Each decision is one POST, never resent; then the profile is read once, which both refreshes what's offered and
 * settles a lost answer. A decision that was sent always finishes: leaving only stops showing it.
 */
class ModerationViewModel(private val operations: ModerationOperations, private val profiles: ProfileOperations) : ViewModel() {
    val session = profiles.session
    private val mutable = MutableStateFlow(ModerationUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    /** Raised whenever the sheet closes or another account takes over, so a late answer reaches nobody. */
    private var visit = 0L
    private var reading: Job? = null

    init {
        viewModelScope.launch {
            session.collect { if (it.identity() != identity) { identity = it.identity(); clear() } }
        }
    }

    /** From the card's own rendered profile, for the session it was rendered in. */
    fun open(expected: SessionState, snapshot: ProfileSnapshot, origin: String): Boolean {
        val account = identity ?: return false
        if (expected.identity() != account || session.value.identity() != account || snapshot.profile.id == account.userId ||
            origin.isBlank() || snapshot.kinds().isEmpty()) return false
        clear()
        mutable.value = ModerationUi(origin, snapshot)
        return true
    }

    fun close() { if (mutable.value.working == null) clear() }
    /** Another screen is in front now. What was sent still finishes. */
    fun leave(current: String) { if (mutable.value.origin.let { it != null && it != current }) clear() }

    fun choose(kind: ModerationKind) {
        val value = mutable.value
        if (!value.canAct || kind !in value.snapshot?.kinds().orEmpty()) return
        if (kind.direct) act(ModerationForm(kind)) else mutable.value = value.copy(form = ModerationForm(kind), outcome = null, limit = null)
    }
    /** Always from the latest form, so two changes in one frame both count. */
    fun edit(change: (ModerationForm) -> ModerationForm) {
        val value = mutable.value
        val form = value.form ?: return
        if (value.working == null) mutable.value = value.copy(form = change(form), limit = value.limit?.takeIf { it.knownWait })
    }
    fun cancelForm() { if (mutable.value.working == null) mutable.value = mutable.value.copy(form = null, limit = null) }
    fun confirm() { mutable.value.form?.takeIf { it.complete }?.let(::act) }

    /** Try again after a failed read, and Check after a lost answer: one GET. */
    fun check() {
        val value = mutable.value
        if (!value.open || value.loading || value.working != null) return
        val here = visit
        mutable.value = value.copy(loading = true, loadError = null)
        reading = viewModelScope.launch { read(here) }
    }

    private fun act(form: ModerationForm) {
        val value = mutable.value
        val snapshot = value.snapshot ?: return
        if (!value.canAct || form.kind !in snapshot.kinds() || !form.spanValid) return
        val room = snapshot.moderation?.room
        val action = ModerationAction(form.kind, snapshot.profile.id, room?.roomId, when (form.kind) {
            ModerationKind.UNMUTE_IN_ROOM -> room?.mute?.id
            ModerationKind.UNMUTE_EVERYWHERE -> snapshot.moderation?.everywhere?.mute?.id
            else -> null
        }, form.span, form.reason, form.announce)
        val name = snapshot.profile.username
        val here = visit
        mutable.value = value.copy(working = action, outcome = null, limit = null)
        viewModelScope.launch {
            var sent = false
            fun settle(result: ModerationResult, failure: ApiFailure? = null) {
                if (here == visit) mutable.value = mutable.value.copy(working = null, form = null, outcome = ModerationOutcome(action, name, result, failure))
            }
            try {
                val ready = session.awaitReady(identity)
                if (here != visit) return@launch
                sent = true
                operations.act(ready, action)
                settle(ModerationResult.DONE)
            } catch (failure: ApiFailure) {
                if (here != visit) return@launch
                if (failure.isRateBudgetRefusal()) {
                    mutable.value = mutable.value.let { it.copy(working = null, refusals = it.refusals + 1,
                        limit = RateLimitNotice(RateBudget.MODERATION_ACTION, failure.retryAfterSeconds != null)) }
                    return@launch
                }
                settle(if (sent && failure.answerLost()) ModerationResult.UNSURE else ModerationResult.REFUSED, failure)
                // A refusal about the connection or the session says nothing new about the person.
                if (!sent || !failure.answerLost() && failure.status !in setOf(403, 404, 409)) return@launch
            } finally {
                if (here == visit && mutable.value.working === action) mutable.value = mutable.value.copy(working = null)
            }
            read(here)
        }
    }

    private suspend fun read(here: Long) {
        if (here != visit) return
        val before = mutable.value.snapshot ?: return
        mutable.value = mutable.value.copy(loading = true, loadError = null)
        try {
            val ready = session.awaitReady(identity)
            val fresh = profiles.load(ready, ProfileRequest(before.profile.id, before.roomId))
            if (here != visit) return
            val open = mutable.value.outcome?.takeIf { it.result == ModerationResult.UNSURE }
            mutable.value = mutable.value.let { it.copy(snapshot = fresh, outcome = if (open == null) it.outcome else
                ModerationOutcome(open.action, open.name, when (fresh.shows(open.action)) {
                    true -> ModerationResult.DONE; false -> ModerationResult.NOT_THERE; null -> ModerationResult.UNKNOWABLE })) }
        } catch (failure: ApiFailure) {
            if (here != visit) return
            if (failure.status != 404) { mutable.value = mutable.value.copy(loadError = failure); return }
            // Ending a visit, or blocking the connection, takes the guest away.
            mutable.value = mutable.value.let { it.copy(gone = true, outcome = it.outcome?.let { last -> if (last.result != ModerationResult.UNSURE) last else
                ModerationOutcome(last.action, last.name, if (last.action.kind == ModerationKind.END_VISIT || last.action.kind == ModerationKind.BLOCK_CONNECTION)
                    ModerationResult.DONE else ModerationResult.UNKNOWABLE) }) }
        } finally {
            if (here == visit) mutable.value = mutable.value.copy(loading = false)
        }
    }

    private fun clear() { visit++; reading?.cancel(); reading = null; mutable.value = ModerationUi() }

    companion object {
        fun factory(operations: ModerationOperations, profiles: ProfileOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { ModerationViewModel(operations, profiles) }
        }
    }
}
