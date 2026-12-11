package io.github.thiesi.chitchat.feature.picture

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.media.ProfilePictures
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the server has for this account: its picture's version, or null for the initial. */
internal data class OwnPicture(val supported: Boolean, val version: Long?)

internal interface OwnPictureOperations {
    val session: StateFlow<SessionState>
    suspend fun read(expected: SessionState): OwnPicture
    suspend fun upload(expected: SessionState, jpeg: ByteArray): Long
    suspend fun remove(expected: SessionState)
}

internal class SessionOwnPicture(private val sessions: SessionRepository) : OwnPictureOperations {
    override val session = sessions.state
    override suspend fun read(expected: SessionState): OwnPicture {
        val access = sessions.openAccess(expected)
        val snapshot = sessions.authorized(access) { profile(access.userId, null) }
        return OwnPicture(snapshot.avatarsAvailable, snapshot.profile.avatarVersion)
    }
    override suspend fun upload(expected: SessionState, jpeg: ByteArray): Long {
        val access = sessions.openAccess(expected)
        return sessions.authorized(access, RateBudget.ATTACHMENT_UPLOAD) { uploadProfilePicture(jpeg, access.csrf) }
    }
    override suspend fun remove(expected: SessionState) {
        val access = sessions.openAccess(expected)
        sessions.authorized(access) { removeProfilePicture(access.csrf) }
    }
}

internal enum class PictureWork { READING, OPENING, SAVING, REMOVING, CHECKING }
internal enum class PictureNotice { SAVED, REMOVED, NOT_SAVED, NOT_REMOVED, UNREADABLE, REFUSED }
/** A change whose answer was lost. */
internal enum class PictureUnknown { SAVE, REMOVAL }

internal data class PictureUiState(val own: OwnPicture? = null, val work: PictureWork? = null, val picked: PickedPicture? = null,
    val crop: PictureCrop? = null, val notice: PictureNotice? = null, val unknown: PictureUnknown? = null, val error: ApiFailure? = null)

/**
 * Your own profile picture. One request per tap, never resent. A change already sent finishes when the screen or the app is
 * left; the picked photo lives in memory only and goes when the screen is left. A lost answer offers Check, which reads the
 * profile and compares.
 */
class PictureViewModel<S> internal constructor(private val operations: OwnPictureOperations, private val codec: PictureCodec<S>,
    private val pictures: ProfilePictures?) : ViewModel() {
    private val mutable = MutableStateFlow(PictureUiState())
    internal val state = mutable.asStateFlow()
    val session get() = operations.session
    private data class Identity(val generation: Long, val userId: Long, val version: Int)
    private fun SessionState.identity() = user?.takeIf { phase == SessionPhase.AUTHENTICATED }?.let { Identity(generation, it.id, it.sessionVersion) }
    private var identity = operations.session.value.identity()
    private var job: Job? = null

    init {
        viewModelScope.launch { operations.session.collect { next ->
            val to = next.identity()
            if (to != identity) { identity = to; job?.cancel(); job = null; mutable.value = PictureUiState() }
        } }
    }

    /** The screen is on: read what the server has, unless something is going on. */
    fun load() {
        if (mutable.value.let { it.work != null || it.crop != null || it.unknown != null }) return
        work(PictureWork.READING) { expected -> settled(operations.read(expected)); mutable.value = mutable.value.copy(work = null) }
    }

    /** The photo picker's answer. */
    fun picked(source: S) {
        if (mutable.value.let { it.work != null && it.work != PictureWork.READING || it.unknown != null }) return
        job?.cancel(); mutable.value = mutable.value.copy(work = null)
        work(PictureWork.OPENING) {
            val photo = codec.open(source)
            mutable.value = if (photo == null) mutable.value.copy(work = null, notice = PictureNotice.UNREADABLE)
                else mutable.value.copy(work = null, picked = photo, crop = PictureCrop(photo.width, photo.height))
        }
    }

    internal fun crop(change: (PictureCrop) -> PictureCrop) {
        val current = mutable.value
        if (current.work == null && current.crop != null) mutable.value = current.copy(crop = change(current.crop))
    }

    fun cancelCrop() {
        if (mutable.value.work == null) mutable.value = mutable.value.copy(picked = null, crop = null, notice = null, error = null)
    }

    /** Use photo: one upload of the chosen square. A refusal keeps the photo, so it can be tried again. */
    fun save() {
        val photo = mutable.value.picked ?: return
        val crop = mutable.value.crop ?: return
        work(PictureWork.SAVING) { expected ->
            val jpeg = codec.render(photo, crop)
            if (jpeg == null) { mutable.value = mutable.value.copy(work = null, picked = null, crop = null, notice = PictureNotice.UNREADABLE); return@work }
            change(PictureUnknown.SAVE) {
                val version = operations.upload(expected, jpeg)
                settled(OwnPicture(true, version))
                mutable.value = mutable.value.copy(work = null, picked = null, crop = null, notice = PictureNotice.SAVED)
            }
        }
    }

    fun remove() {
        if (mutable.value.own?.version == null || mutable.value.unknown != null || mutable.value.crop != null) return
        work(PictureWork.REMOVING) { expected ->
            change(PictureUnknown.REMOVAL) {
                try { operations.remove(expected) }
                // Already gone, from another device perhaps: that's what was asked for.
                catch (failure: ApiFailure) { if (failure.code != "avatar_not_found") throw failure }
                settled(mutable.value.own!!.copy(version = null))
                mutable.value = mutable.value.copy(work = null, notice = PictureNotice.REMOVED)
            }
        }
    }

    /** After a lost answer: one profile read, compared with what was there before. */
    fun check() {
        val unknown = mutable.value.unknown ?: return
        val before = mutable.value.own?.version
        work(PictureWork.CHECKING) { expected ->
            val now = operations.read(expected)
            settled(now)
            mutable.value = mutable.value.copy(work = null, unknown = null, notice = when (unknown) {
                PictureUnknown.SAVE -> if (now.version != null && now.version != before) PictureNotice.SAVED else PictureNotice.NOT_SAVED
                PictureUnknown.REMOVAL -> if (now.version == null) PictureNotice.REMOVED else PictureNotice.NOT_REMOVED
            })
        }
    }

    /** The screen was left, so the photo goes now, whatever comes of a change that's under way. That settles by itself. */
    fun leave() {
        val current = mutable.value
        if (current.work == PictureWork.READING || current.work == PictureWork.OPENING) { job?.cancel(); job = null }
        mutable.value = if (current.work in setOf(PictureWork.SAVING, PictureWork.REMOVING, PictureWork.CHECKING)) current.copy(picked = null, crop = null)
            else PictureUiState(own = current.own, unknown = current.unknown)
    }

    private fun settled(own: OwnPicture) {
        mutable.value = mutable.value.copy(own = own)
        identity?.let { pictures?.known(it.userId, own.version) }
    }

    private suspend fun change(unknown: PictureUnknown, request: suspend () -> Unit) {
        try { request() } catch (failure: ApiFailure) {
            when {
                failure.code == "avatars_unavailable" -> mutable.value = mutable.value.copy(work = null, picked = null, crop = null,
                    own = (mutable.value.own ?: OwnPicture(false, null)).copy(supported = false))
                failure.status in setOf(413, 415) || failure.code == "avatar_invalid_image" ->
                    mutable.value = mutable.value.copy(work = null, picked = null, crop = null, notice = PictureNotice.REFUSED)
                lost(failure) -> mutable.value = mutable.value.copy(work = null, picked = null, crop = null, unknown = unknown)
                else -> throw failure
            }
        }
    }

    /** Sent, but without a usable answer. Local refusals carry their own code and were never sent. */
    private fun lost(failure: ApiFailure) = failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.INCOMPATIBLE,
        FailureKind.REDIRECT) || (failure.status ?: 0) >= 500

    private fun work(kind: PictureWork, block: suspend (SessionState) -> Unit) {
        val expected = operations.session.value
        if (mutable.value.work != null || identity == null || expected.identity() != identity) return
        mutable.value = mutable.value.copy(work = kind, notice = null, error = null)
        job = viewModelScope.launch {
            try { block(expected) }
            catch (cancelled: CancellationException) { if (mutable.value.work == kind) mutable.value = mutable.value.copy(work = null); throw cancelled }
            catch (failure: ApiFailure) { mutable.value = mutable.value.copy(work = null, error = failure) }
        }
    }

    companion object {
        internal fun factory(operations: OwnPictureOperations, codec: PictureCodec<Uri>, pictures: ProfilePictures): ViewModelProvider.Factory = viewModelFactory {
            initializer { PictureViewModel(operations, codec, pictures) }
        }
    }
}
