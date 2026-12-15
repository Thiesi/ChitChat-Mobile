package io.github.thiesi.chitchat.core.conversation

import io.github.thiesi.chitchat.core.media.AttachmentDimensions
import io.github.thiesi.chitchat.core.media.AttachmentPreview
import io.github.thiesi.chitchat.core.network.MessageAttachmentSerializer

import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.mutations.AuthorMessageActions
import io.github.thiesi.chitchat.core.network.StrictJsonBoolean
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.OffsetDateTime

// Private conversation content has no generated string representation or saved/disk state.
@Serializable class RoomMessage(
    val id: Long,
    @SerialName("room_id") val roomId: Long,
    @SerialName("sender_id") val senderId: Long?,
    val username: String?, val type: String, val body: String?, val deleted: Boolean,
    @SerialName("created_at") val createdAt: String,
    val attachment: MessageAttachment? = null,
    @SerialName("reply_to") val replyTo: MessageReply? = null,
    val mentions: List<MessageMention> = emptyList(), val reactions: List<MessageReaction> = emptyList(),
    @SerialName("edited_at") val editedAt: String? = null,
    @SerialName("deletion_kind") val deletionKind: String? = null,
    // Client enrichment from message-mutations.php, NOT a room-history wire field.
    @kotlinx.serialization.Transient val authorActions: AuthorMessageActions? = null,
)
@Serializable(with = MessageAttachmentSerializer::class)
class MessageAttachment(val id: Long, val name: String,
    @SerialName("mime_type") val mimeType: String, @SerialName("size_bytes") val sizeBytes: Long,
    val sha256: String, val previewable: Boolean, val width: Int? = null, val height: Int? = null,
    val preview: AttachmentPreview? = null,
    val dimensionsAdvertised: Boolean = width != null && height != null) {
    val displayDimensions: AttachmentDimensions?
        get() = if (dimensionsAdvertised && width != null && height != null && width > 0 && height > 0)
            AttachmentDimensions(width, height) else null
    override fun toString() = "MessageAttachment"
}
@Serializable class MessageReply(val kind: String, @SerialName("message_id") val messageId: Long,
    val available: Boolean, val message: ReplyMessage?)
@Serializable class ReplyMessage(val id: Long, val sender: MessagePerson?, val type: String,
    val body: String?, val deleted: Boolean)
@Serializable class MessagePerson(val id: Long, val username: String?)
@Serializable class MessageMention(@SerialName("user_id") val userId: Long, val username: String, val broadcast: Boolean)
@Serializable class MessageReaction(val emoji: String, val users: List<MessagePerson>,
    @SerialName("reacted_by_me") @Serializable(with = StrictJsonBoolean::class) val reactedByMe: Boolean)
@Serializable class RoomPing(val id: Long, @SerialName("room_id") val roomId: Long,
    val sender: MessagePerson, val target: MessagePerson, val message: String,
    @SerialName("created_at") val createdAt: String)
@Serializable class RoomMute(val id: Long, val scope: String,
    @SerialName("room_id") val roomId: Long?, @SerialName("expires_at") val expiresAt: String?, val reason: String)
/** How the account shows dates and times; null is Automatic, as the phone does it (date-format.md). */
@Serializable data class DisplayPreferences(@SerialName("date_locale") val dateLocale: String? = null,
    @SerialName("hour_cycle") val hourCycle: String? = null)
class ChatPolicy(val ignoredUserIds: Set<Long>, val mutedEverywhere: RoomMute?, val display: DisplayPreferences)
class ConversationContext(val room: RoomInfo, val policy: ChatPolicy) {
    val mute get() = policy.mutedEverywhere ?: room.muted
}
class MessagePage(val messages: List<RoomMessage>, val olderCursor: Long?, val mayHaveOlder: Boolean)
sealed interface SendResult {
    class Message(val message: RoomMessage) : SendResult
    class Ping(val ping: RoomPing) : SendResult
}

/** All methods reuse the existing session capability. History is oldest-to-newest, exclusive before-ID. */
interface ConversationOperations {
    val session: StateFlow<SessionState>
    suspend fun context(roomId: Long): ConversationContext
    /**
     * #447: fresh = false is an invalidation sync's read (events, the periodic tick, reconcile hints, the reload after a
     * confirmed write). It joins a running bootstrap and reads the session's current policy without starting one. Entry,
     * explicit reads and unknown-write reconciliation stay fresh. A fake that doesn't distinguish inherits the fresh read.
     * A wrapper written with `by` delegation forwards this overload to its delegate as well: one that overrides
     * context(roomId) must override this too, or the model (which calls only this) bypasses it.
     */
    suspend fun context(roomId: Long, fresh: Boolean): ConversationContext = context(roomId)
    suspend fun history(roomId: Long, beforeId: Long? = null, limit: Int = 50): MessagePage
    suspend fun window(roomId: Long, lowerInclusive: Long, upperInclusive: Long? = null): WindowSnapshot =
        readCanonicalRoomWindow(roomId, lowerInclusive, upperInclusive) { before, limit -> history(roomId, before, limit) }
    suspend fun pings(roomId: Long): List<RoomPing>
    suspend fun send(roomId: Long, body: String, replyId: Long? = null): SendResult
    suspend fun read(roomId: Long, messageId: Long): Long
}

internal fun String.phpTrim() = trim { it in " \t\n\r\u0000\u000B" }
internal fun isPrivatePingCommand(input: String) = input.phpTrim().let { it == "/ping" || it.startsWith("/ping ") }

/**
 * #323b3: `MentionParser::containsBroadcastToken` (`src/Mentions/MentionParser.php:13–70` at b2791a0), exactly: every
 * `@`-word not preceded by `[A-Za-z0-9_.-]`, lowercased, then its candidates (longest first, one trailing `.`, `-` or `_`
 * removed per step, each `[A-Za-z0-9][A-Za-z0-9_.-]{2,31}`); broadcast if any candidate is `room` or `here`. Raw text: no
 * exemption for code or quotes, as on the server.
 */
internal fun containsBroadcastToken(body: String): Boolean = BROADCAST_WORD.findAll(body).any { match ->
    var token = match.groupValues[1].lowercase(java.util.Locale.ROOT)
    var found = false
    while (token.length >= 3) {
        if (BROADCAST_CANDIDATE.matches(token) && (token == "room" || token == "here")) { found = true; break }
        if (token.last() !in "._-") break
        token = token.dropLast(1)
    }
    found
}
private val BROADCAST_WORD = Regex("(?<![A-Za-z0-9_.-])@([A-Za-z0-9][A-Za-z0-9_.-]{2,})")
private val BROADCAST_CANDIDATE = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{2,31}")

/** #323b3: the policy a room send's `429 rate_limited` belongs to (`rooms/send.php:29–41`), narrowest when unsure. */
internal fun roomSendBudget(body: String) = when {
    isPrivatePingCommand(body) -> io.github.thiesi.chitchat.core.session.RateBudget.ROOM_PING
    containsBroadcastToken(body) -> io.github.thiesi.chitchat.core.session.RateBudget.ROOM_BROADCAST_MENTION
    else -> io.github.thiesi.chitchat.core.session.RateBudget.ROOM_SEND
}

/** PDO history timestamps use a space and may end in +00; pings use DATE_ATOM. */
fun serverInstant(value: String): Instant? = runCatching {
    OffsetDateTime.parse(value.replace(' ', 'T').replace(Regex("([+-]\\d{2})$"), "$1:00")).toInstant()
}.getOrNull()

/** Only the two server commands are interpreted here; other client commands belong to M5. */
fun validateMessageBody(input: String): String? {
    val body = input.phpTrim()
    if (body.isEmpty()) return "empty_message"
    if (isPrivatePingCommand(body)) {
        val arguments = body.substring(5).phpTrim()
        if (arguments.isEmpty()) return "invalid_ping_command"
        val message = arguments.split(Regex("\\s+"), limit = 2).getOrElse(1) { "" }.phpTrim()
        return if (message.codePointCount(0, message.length) > 500) "ping_too_long" else null
    }
    val text = if (body == "/me" || body.startsWith("/me ")) body.substring(3).phpTrim()
        else if (body.startsWith('/')) return "unknown_command" else body
    return when {
        text.isEmpty() -> "empty_message"
        text.codePointCount(0, text.length) > 4000 -> "message_too_long"
        else -> null
    }
}
