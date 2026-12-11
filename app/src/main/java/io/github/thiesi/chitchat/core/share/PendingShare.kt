package io.github.thiesi.chitchat.core.share

import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A file another app shared. Opening it only asks for its name and type; the bytes are read once, by the conversation's draft. */
internal fun interface SharedFile { suspend fun open(): PickedAttachmentRead }

/** What another app shared (docs/milestones/share-in.md). Memory only, and never part of a log line. */
internal class SharedContent(val text: String?, val file: SharedFile?, val problem: Problem? = null) {
    /** Nothing of it can be used: more text than anyone would shorten, or nothing this app can read. */
    enum class Problem { TOO_LONG, UNREADABLE }
    override fun toString() = "SharedContent"
}

internal sealed interface ShareTarget {
    class Room(val id: Long) : ShareTarget {
        override fun equals(other: Any?) = other is Room && other.id == id
        override fun hashCode() = id.hashCode()
        override fun toString() = "Room"
    }
    class Person(val id: Long) : ShareTarget {
        override fun equals(other: Any?) = other is Person && other.id == id
        override fun hashCode() = id.hashCode() * 31 + 1
        override fun toString() = "Person"
    }
}

/** What still has to go into the chosen conversation's message field. */
internal class SharePlacement(val target: ShareTarget, val text: String?, val file: SharedFile?) {
    override fun toString() = "SharePlacement"
}

/**
 * The process's one share, from the share sheet to a message field. It waits while nobody is signed in, is offered once,
 * and ends when it's placed, when the person goes back, or when the chosen conversation is left. It never sends anything.
 */
internal class PendingShare {
    private val offered = MutableStateFlow<SharedContent?>(null)
    private val placing = MutableStateFlow<SharePlacement?>(null)
    val state: StateFlow<SharedContent?> = offered.asStateFlow()
    val placement: StateFlow<SharePlacement?> = placing.asStateFlow()

    /** A newer share replaces one nobody has chosen a place for. */
    fun offer(content: SharedContent?) { if (content != null) { placing.value = null; offered.value = content } }

    fun drop(content: SharedContent): Boolean = offered.compareAndSet(content, null)

    /** Moves exactly this share to [target], with only what may go there; false if it was already used or replaced. */
    fun place(content: SharedContent, target: ShareTarget, withFile: Boolean): Boolean {
        val text = content.text
        val file = content.file.takeIf { withFile }
        if (content.problem != null || (text == null && file == null) || !offered.compareAndSet(content, null)) return false
        placing.value = SharePlacement(target, text, file)
        return true
    }

    fun textPlaced(original: String) = settle { if (it.text === original) SharePlacement(it.target, null, it.file) else it }
    fun filePlaced(original: SharedFile) = settle { if (it.file === original) SharePlacement(it.target, it.text, null) else it }
    fun abandon(original: SharePlacement) { placing.compareAndSet(original, null) }

    private fun settle(change: (SharePlacement) -> SharePlacement) {
        while (true) {
            val before = placing.value ?: return
            val after = change(before).takeUnless { it.text == null && it.file == null }
            if (after === before || placing.compareAndSet(before, after)) return
        }
    }
}

/** The most text taken over. A message holds far less, so this leaves room to shorten it, not to paste a book. */
internal const val MAX_SHARED_TEXT = 20_000

/** A title is only used when there's no text: browsers send the page's title beside its address. */
internal fun sharedText(text: CharSequence?, title: CharSequence?): String? =
    listOf(text, title).firstNotNullOfOrNull { value -> value?.toString()?.trim()?.ifEmpty { null } }

/** What's already written stays, and the shared text goes under it. */
internal fun draftWithShared(draft: String, shared: String): String = if (draft.isBlank()) shared else draft.trimEnd() + "\n" + shared

/**
 * Only another app's content address is ever opened. Anything of this app's own is refused (the sender could otherwise
 * have us attach our own files), also behind a user prefix ("0@..."), which Android strips before it looks the app up.
 */
internal fun sharedAddressAllowed(scheme: String?, authority: String?, ownPackage: String): Boolean {
    val owner = authority?.substringAfterLast('@')?.lowercase()
    return scheme?.lowercase() == "content" && !owner.isNullOrEmpty() && owner != ownPackage.lowercase() &&
        !owner.startsWith(ownPackage.lowercase() + ".")
}
