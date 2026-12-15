package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.realtime.RealtimeEvent
import io.github.thiesi.chitchat.core.realtime.RealtimeSignal
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

@Serializable private class EventEnvelope(val id: Long, val type: String,
    @SerialName("room_id") val roomId: Long?, @SerialName("actor_user_id") val actorUserId: Long?,
    val payload: JsonElement, @SerialName("created_at") val createdAt: String)

/**
 * OkHttp supplies SSE framing; this validates ChitChat's two control shapes and envelope.
 *
 * #431: a frame that fails validation but carries a valid position is [RealtimeSignal.Skipped], so the consumer moves
 * past it and reconciles instead of stopping for good. Still terminal (INCOMPATIBLE): a frame with no valid position
 * (nothing to move past, so a skip would loop) and a frame over the 1 MiB budget. OkHttp 5.4.0's ServerSentEventReader
 * buffers a frame's whole data before dispatching it, with `id:` in any order, so an oversized frame has already been
 * read past the budget (bounded only by the 8 MiB response budget); it isn't skipped.
 */
internal fun decodeRealtimeSignal(id: String?, type: String?, data: String): RealtimeSignal {
    incompatibleUnless(data.length <= 1_048_576 && data.toByteArray(Charsets.UTF_8).size <= 1_048_576)
    // Settled resume (v3.10.0): the frame id is a non-negative resume position. It may be lower than
    // data.id and is never compared with it; data.id stays the event's identity.
    val position = id?.takeIf { it.matches(Regex("[0-9]{1,19}")) }?.toLongOrNull()
    fun skipped(): RealtimeSignal = RealtimeSignal.Skipped(position ?: throw ApiFailure(FailureKind.INCOMPATIBLE))
    val root = try { apiJson.parseToJsonElement(data) as? JsonObject } catch (_: SerializationException) { null }
        ?: return skipped()
    // EventSource carries lastId into unnumbered frames. Inspect the control shape FIRST,
    // including after an ordinary numbered event, not only when callback id == null.
    // #431: every unnumbered forced_logout ends the session, whatever its reason (session_invalidated, the v3.22.1
    // server's session_revoked, none, or a future one). Only session_revoked is told apart; no other reason is kept.
    if (type == "forced_logout" && "id" !in root) return if ((root["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content == SESSION_REVOKED)
        RealtimeSignal.SignedOutElsewhere else RealtimeSignal.SessionInvalidated
    if (type == "error" && "id" !in root) {
        // #431 (b): an unknown code reconnects through the same capped backoff as the known ones; only a known code is
        // kept as the failure's code.
        val code = (root["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        throw ApiFailure(FailureKind.NETWORK, code = code?.takeIf { it in setOf("stream_error", "internal_error") })
    }
    val at = position ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
    return try { decodeEvent(root, type, at) } catch (failure: ApiFailure) {
        if (failure.kind == FailureKind.INCOMPATIBLE) RealtimeSignal.Skipped(at) else throw failure
    }
}

/** A stored event's envelope at frame position [position]; any failure is INCOMPATIBLE (the caller skips it). */
private fun decodeEvent(root: JsonObject, type: String?, position: Long): RealtimeSignal.Event {
    try {
        val envelope = apiJson.decodeFromJsonElement<EventEnvelope>(root)
        incompatibleUnless(position >= 0 && envelope.id > 0 && type == envelope.type &&
            envelope.type.isNotEmpty() && envelope.type.length <= 100 &&
            (envelope.roomId == null || envelope.roomId > 0) &&
            (envelope.actorUserId == null || envelope.actorUserId > 0))
        val created = serverInstant(envelope.createdAt) ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
        val payload = when (val value = envelope.payload) {
            is JsonObject -> value
            // PHP's empty array in RoomListSignal is encoded as [], not the documented {}.
            is JsonArray -> if (envelope.type == "rooms_changed" && value.isEmpty()) JsonObject(emptyMap())
                else throw ApiFailure(FailureKind.INCOMPATIBLE)
            else -> throw ApiFailure(FailureKind.INCOMPATIBLE)
        }
        if (envelope.type in setOf("room_message", "message_deleted", "room_broadcast", "presence_changed", "ping"))
            incompatibleUnless(envelope.roomId != null)
        if (envelope.type in setOf("global_broadcast", "direct_message", "forced_logout"))
            incompatibleUnless(envelope.roomId == null)
        val version = if (envelope.type == "forced_logout" && "session_version" in payload) {
            val value = payload["session_version"] as? JsonPrimitive
            incompatibleUnless(value != null && !value.isString && value.intOrNull != null && value.intOrNull!! > 0)
            value!!.intOrNull
        } else null
        return RealtimeSignal.Event(RealtimeEvent(envelope.id, envelope.type, envelope.roomId,
            envelope.actorUserId, payload, created, version, position = position))
    } catch (_: SerializationException) {
        throw ApiFailure(FailureKind.INCOMPATIBLE)
    }
}
