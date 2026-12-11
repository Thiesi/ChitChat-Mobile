package io.github.thiesi.chitchat.core.conversation

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository

/** No independent cookie jar or authentication path. Bootstrap/policy remain session-owned. */
internal class SessionConversationRepository(private val sessions: SessionRepository) : ConversationOperations {
    override val session = sessions.state

    override suspend fun context(roomId: Long): ConversationContext = context(roomId, fresh = true)
    override suspend fun context(roomId: Long, fresh: Boolean): ConversationContext {
        val access = if (fresh) sessions.refreshedAccess(guests = true) else sessions.joinedAccess(guests = true)
        val policy = session.value.chatPolicy ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
        return sessions.authorized(access) {
            val room = rooms().firstOrNull { it.id == roomId } ?: room(roomId)
            ConversationContext(room, policy)
        }
    }
    override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { roomHistory(roomId, beforeId, limit) }
    }
    override suspend fun window(roomId: Long, lowerInclusive: Long, upperInclusive: Long?): WindowSnapshot {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) {
            readCanonicalRoomWindow(roomId, lowerInclusive, upperInclusive) { before, limit ->
                sessions.ensureCurrent(access)
                roomHistory(roomId, before, limit).also { sessions.ensureCurrent(access) }
            }
        }
    }
    override suspend fun pings(roomId: Long): List<RoomPing> {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { roomPings(roomId, access.userId) }
    }
    override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult {
        val access = sessions.openAccess(guests = true)
        // #323b: rooms/send.php consumes room_ping or room_send by the same parse isPrivatePingCommand mirrors; #323b3: a
        // broadcast body also consumes room_broadcast_mention, so it's gated by a known room_send wait first.
        val budget = roomSendBudget(body)
        return sessions.authorized(access, budget, RateBudget.ROOM_SEND.takeIf { budget == RateBudget.ROOM_BROADCAST_MENTION }) {
            sendRoomMessage(roomId, body, access.csrf, access.userId, replyId) }
    }
    override suspend fun read(roomId: Long, messageId: Long): Long {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { readRoom(roomId, messageId, access.csrf) }
    }
}
