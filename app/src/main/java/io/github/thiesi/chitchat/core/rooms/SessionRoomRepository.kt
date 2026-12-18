package io.github.thiesi.chitchat.core.rooms

import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository

/** The existing origin-bound transport and generation fence own authorization. No separate jar. */
internal class SessionRoomRepository(private val sessions: SessionRepository) : RoomOperations, RoomOwnershipOperations,
    RoomManagementOperations {
    override val session = sessions.state
    override suspend fun list(): List<RoomInfo> {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { rooms() }
    }
    override suspend fun detail(roomId: Long): RoomInfo {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { room(roomId) }
    }
    override suspend fun join(roomId: Long): RoomInfo {
        val access = sessions.openAccess(guests = true)
        return sessions.authorized(access) { joinRoom(roomId, access.csrf) }
    }
    override suspend fun leave(roomId: Long) {
        val access = sessions.openAccess(guests = true)
        sessions.authorized(access) { leaveRoom(roomId, access.csrf) }
    }
    override suspend fun transferSnapshot(roomId: Long): RoomTransferSnapshot {
        val access = sessions.openAccess()
        return sessions.authorized(access) { roomTransferSnapshot(roomId) }
    }
    override suspend fun transferOwnership(roomId: Long, targetUserId: Long): RoomInfo {
        val access = sessions.openAccess()
        return sessions.authorized(access) { transferRoomOwnership(roomId, targetUserId, access.csrf) }
    }
    override suspend fun snapshot(roomId: Long): RoomSnapshot {
        val access = sessions.openAccess()
        return sessions.authorized(access) { roomSnapshot(roomId) }
    }
    override suspend fun update(roomId: Long, settings: RoomSettings): RoomInfo {
        val access = sessions.openAccess()
        return sessions.authorized(access) { updateRoom(roomId, settings, access.csrf) }
    }
    override suspend fun setModerator(roomId: Long, userId: Long, moderator: Boolean) {
        val access = sessions.openAccess()
        sessions.authorized(access) { setRoomRole(roomId, userId, if (moderator) "moderator" else "member", access.csrf) }
    }
    override suspend fun remove(roomId: Long, userId: Long, announce: Boolean) {
        val access = sessions.openAccess()
        sessions.authorized(access) { removeRoomMember(roomId, userId, announce, access.csrf) }
    }
    override suspend fun invite(roomId: Long, userId: Long) {
        val access = sessions.openAccess()
        sessions.authorized(access, RateBudget.ROOM_INVITE) { inviteToRoom(roomId, userId, access.csrf) }
    }
    override suspend fun withdraw(roomId: Long, userId: Long) {
        val access = sessions.openAccess()
        sessions.authorized(access) { withdrawRoomInvitation(roomId, userId, access.csrf) }
    }
    override suspend fun candidates(roomId: Long, name: String): List<RoomCandidate> {
        val access = sessions.openAccess()
        return sessions.authorized(access, RateBudget.ROOM_INVITABLE_USER_SEARCH) { roomCandidates(roomId, name, access.csrf) }
    }
    override suspend fun create(input: CreateRoom): RoomInfo {
        val access = sessions.openAccess()
        return sessions.authorized(access) { createRoom(input, access.csrf, access.userId) }
    }
}
