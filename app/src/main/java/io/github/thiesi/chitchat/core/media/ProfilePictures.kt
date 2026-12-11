package io.github.thiesi.chitchat.core.media

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The server's answer about one account's picture (`avatars/show.php`, account.md). No string form of its bytes. */
internal sealed interface PictureReply {
    class Found(val bytes: ByteArray, val etag: String?) : PictureReply { override fun toString() = "PictureReply.Found" }
    data object NotModified : PictureReply
    /** 404: the account shows its initial. */
    data object None : PictureReply
}

internal fun interface ProfilePictureSource {
    suspend fun load(userId: Long, expected: SessionState, ifNoneMatch: String?): PictureReply
}

/** One GET through the session it was asked for. The server names no limiter for it; a proxy's refusal stays with the pictures. */
internal class SessionProfilePictures(private val sessions: SessionRepository) : ProfilePictureSource {
    override suspend fun load(userId: Long, expected: SessionState, ifNoneMatch: String?): PictureReply {
        val access = sessions.openAccess(expected)
        return sessions.authorized(access, decoration = true) { profilePicture(userId, ifNoneMatch) }
    }
}

/**
 * Profile pictures beside names. Messages and lists don't say who has one, so a picture is asked for when its place first
 * shows, and the initial stays until it's there (and for good on a 404). Memory only: at most [HELD] pictures that aren't
 * on screen are kept, and everything goes with the session, account or server.
 *
 * A picture or a "none" is asked about again after [FRESH_MILLIS], with its ETag, the next time its place shows; a failure
 * after [RETRY_MILLIS]. A 429 or 503 pauses every picture for as long as it says, and nothing else in the app. Nothing is
 * timed or polled, and nothing starts offline, during a rate wait, or while the session refreshes or needs attention. Main
 * thread only.
 */
class ProfilePictures internal constructor(private val scope: CoroutineScope, private val session: StateFlow<SessionState>,
    private val network: StateFlow<NetworkState>, private val source: ProfilePictureSource,
    private val decode: (ByteArray) -> ImageBitmap? = { decodePicture(it) }, private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val wallClock: () -> Long = System::currentTimeMillis) {

    private class Entry {
        val image = MutableStateFlow<ImageBitmap?>(null)
        var etag: String? = null
        var version: Long? = null
        /** When to ask again; null: never asked. */
        var staleAt: Long? = null
        var job: Job? = null
        var shown = 0
    }

    private data class Scope(val generation: Long, val server: String?, val userId: Long, val version: Int)
    private var current: Scope? = scopeOf(session.value)
    /** Least recently shown first. */
    private val entries = LinkedHashMap<Long, Entry>()
    /** No picture is asked for before this: the server, or something in front of it, is busy. */
    private var pausedUntil = 0L

    init {
        scope.launch { session.collect { next ->
            val to = scopeOf(next)
            if (to != current) {
                current = to; pausedUntil = 0L
                entries.values.forEach { it.job?.cancel(); it.job = null; it.image.value = null; it.etag = null; it.version = null; it.staleAt = null }
                entries.values.removeAll { it.shown == 0 }
            }
            loadShown()
        } }
        scope.launch { network.collect { loadShown() } }
    }

    private fun scopeOf(state: SessionState): Scope? = state.user?.takeIf { state.phase == SessionPhase.AUTHENTICATED }
        ?.let { Scope(state.generation, state.server?.value, it.id, it.sessionVersion) }

    /** Its entry, now the most recently used, so [trim] never takes one that's about to show. */
    private fun entry(userId: Long): Entry = (entries.remove(userId) ?: Entry()).also { entries[userId] = it }

    fun picture(userId: Long): StateFlow<ImageBitmap?> = entry(userId).image.asStateFlow()

    /** Its place is on screen (possibly more than once). Every call is matched by one [hidden]. */
    fun shown(userId: Long) {
        val entry = entry(userId)
        entry.shown++
        load(userId, entry)
    }

    fun hidden(userId: Long) {
        entries[userId]?.let { if (it.shown > 0) it.shown-- }
        trim()
    }

    /** A profile just read says which picture the account has ([version]), or that it has none. */
    fun known(userId: Long, version: Long?) {
        val entry = entry(userId)
        if (version == null) {
            entry.job?.cancel(); entry.job = null
            entry.image.value = null; entry.etag = null; entry.version = null; entry.staleAt = now() + FRESH_MILLIS
        } else if (entry.version != version) {
            entry.version = version; entry.staleAt = null
            // A request already on its way may answer with the picture from before.
            entry.job?.cancel(); entry.job = null
            load(userId, entry)
        }
    }

    private fun loadShown() { entries.entries.toList().forEach { (id, entry) -> if (entry.shown > 0) load(id, entry) } }

    private fun load(userId: Long, entry: Entry) {
        val expected = session.value
        if (userId <= 0 || entry.job?.isActive == true || entry.staleAt?.let { now() < it } == true || now() < pausedUntil) return
        if (current == null || current != scopeOf(expected) || !network.value.online || expected.busy || expected.updateRequired || expected.refreshRequired ||
            expected.storageWarning || expected.retryAtMillis > wallClock()) return
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val mine = coroutineContext[Job]
            try {
                when (val reply = source.load(userId, expected, entry.etag.takeIf { entry.image.value != null })) {
                    is PictureReply.Found -> {
                        val bitmap = withContext(Dispatchers.Default) { decode(reply.bytes) }
                        if (entry.job !== mine) return@launch
                        entry.image.value = bitmap; entry.etag = reply.etag.takeIf { bitmap != null }
                    }
                    PictureReply.NotModified -> Unit
                    PictureReply.None -> { entry.image.value = null; entry.etag = null }
                }
                if (entry.job === mine) entry.staleAt = now() + FRESH_MILLIS
            } catch (cancelled: CancellationException) { throw cancelled }
            // Decoration: a failure keeps what shows, says nothing, and waits before its place may ask again.
            // Refused because the session had just started refreshing: its end asks again.
            catch (failure: ApiFailure) {
                if (entry.job === mine && failure.code != LocalRefusal.SESSION_NOT_READY) {
                    entry.staleAt = now() + RETRY_MILLIS
                    if (failure.status == 429 || failure.status == 503) pause(failure.retryAfterSeconds)
                }
            }
            trim()
        }
        entry.job = job
        job.start()
    }

    /** The others on their way would only hear the same. They're asked for again when their place next shows. */
    private fun pause(seconds: Long?) {
        pausedUntil = now() + maxOf(RETRY_MILLIS, (seconds ?: 0) * 1000)
        entries.values.forEach { it.job?.cancel(); it.job = null }
    }

    private fun trim() {
        val idle = entries.entries.filter { it.value.shown == 0 && it.value.job?.isActive != true }
        val drop = idle.filter { it.value.image.value != null }.dropLast(HELD) + idle.filter { it.value.image.value == null }.dropLast(REMEMBERED)
        drop.forEach { entries.remove(it.key) }
    }

    internal companion object {
        const val HELD = 64
        /** Accounts remembered as having none, so scrolling back doesn't ask again. */
        const val REMEMBERED = 500
        const val FRESH_MILLIS = 10 * 60_000L
        const val RETRY_MILLIS = 60_000L
        /** The server stores 256 x 256; anything far beyond isn't one of its pictures. Also bounds what [HELD] can add up to. */
        const val MAX_SIDE = 512
        const val MAX_BYTES = 1_048_576L

        fun decodePicture(bytes: ByteArray): ImageBitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..MAX_SIDE || bounds.outHeight !in 1..MAX_SIDE) return null
            return try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() } catch (_: OutOfMemoryError) { null }
        }
    }
}

/** Activity-scoped, so a rotation asks for nothing again. */
class ProfilePicturesViewModel internal constructor(session: StateFlow<SessionState>, network: NetworkConditions,
    source: ProfilePictureSource) : ViewModel() {
    val pictures = ProfilePictures(viewModelScope, session, network.state, source)

    companion object {
        internal fun factory(context: android.content.Context, sessions: SessionRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ProfilePicturesViewModel(sessions.state, AndroidNetworkConditions(context.applicationContext), SessionProfilePictures(sessions)) }
        }
    }
}
