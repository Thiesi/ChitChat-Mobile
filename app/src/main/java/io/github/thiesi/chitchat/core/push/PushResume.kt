package io.github.thiesi.chitchat.core.push

import android.util.AtomicFile
import io.github.thiesi.chitchat.core.network.apiJson
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * What a sign-in that ended by itself leaves behind (#437): notifications were on for this account, through this delivery
 * app. No key, no address and no registration; those went with the sign-in. The same account's next sign-in on this phone
 * sets notifications up again from it, once.
 */
@Serializable
class PushResume(val origin: String, val userId: Long, val distributor: String) {
    fun belongsTo(origin: String, userId: Long) = this.origin == origin && this.userId == userId
    override fun toString() = "PushResume"
}

/** One note per phone. Reading and writing never fail the caller: without a note, notifications just stay off. */
interface PushResumeStore {
    fun read(): PushResume?
    fun save(note: PushResume)
    fun clear()
    companion object {
        val NONE = object : PushResumeStore {
            override fun read(): PushResume? = null
            override fun save(note: PushResume) {}
            override fun clear() {}
        }
    }
}

/** In `noBackupFilesDir`, so it never reaches another phone. */
class FilePushResumeStore(file: File) : PushResumeStore {
    private val atomic = AtomicFile(file)

    @Synchronized override fun read(): PushResume? = try {
        apiJson.decodeFromString<PushResume>(atomic.readFully().decodeToString())
            .takeIf { it.origin.startsWith("https://") && it.userId > 0 && it.distributor.isNotEmpty() }
    } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }

    @Synchronized override fun save(note: PushResume) {
        val bytes = apiJson.encodeToString(note).encodeToByteArray()
        try {
            val output = atomic.startWrite()
            try { output.write(bytes); atomic.finishWrite(output) } catch (failure: IOException) { atomic.failWrite(output); throw failure }
        } catch (_: IOException) { atomic.delete() }
    }

    @Synchronized override fun clear() = atomic.delete()
}
