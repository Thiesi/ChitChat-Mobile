package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.rooms.RoomCandidate
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.RoomInvitation
import io.github.thiesi.chitchat.core.rooms.RoomMember
import io.github.thiesi.chitchat.core.rooms.RoomSnapshot
import io.github.thiesi.chitchat.core.rooms.RoomTransferMember
import io.github.thiesi.chitchat.core.rooms.RoomTransferSnapshot
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable internal class RoomsReply(val rooms: List<RoomInfo>)
@Serializable internal class RoomReply(val room: RoomInfo)
@Serializable internal class RoomIdRequest(@SerialName("room_id") val roomId: Long)
@Serializable internal class RoomLeftReply(val status: String)

// admin/rooms/snapshot.php, decoded as a subset: invitations, joins and connection counts are never read or kept.
@Serializable internal class TransferSnapshotRoom(val id: Long)
@Serializable internal class TransferSnapshotMember(val id: Long, val username: String, val role: String,
    @SerialName("can_transfer_ownership") @Serializable(with = StrictJsonBoolean::class) val canTransferOwnership: Boolean? = null)
@Serializable internal class TransferSnapshotReply(val room: TransferSnapshotRoom, val members: List<TransferSnapshotMember>)
@Serializable internal class TransferOwnershipRequest(@SerialName("room_id") val roomId: Long,
    @SerialName("target_user_id") val targetUserId: Long)

internal fun TransferSnapshotReply.transferSnapshot(expectedRoom: Long): RoomTransferSnapshot {
    incompatibleUnless(room.id == expectedRoom && members.map { it.id }.distinct().size == members.size &&
        members.all { it.id > 0 && it.username.isNotBlank() && it.role in setOf("owner", "moderator", "member") })
    val owners = members.filter { it.role == "owner" }
    // At most one owner (the server enforces it), and the owner's own row is never offered.
    incompatibleUnless(owners.size <= 1 && owners.none { it.canTransferOwnership == true })
    fun TransferSnapshotMember.member() = RoomTransferMember(id, username, role)
    // A missing flag is "not offered", never guessed (presentation lead, P-217).
    return RoomTransferSnapshot(room.id, owners.singleOrNull()?.member(),
        members.filter { it.canTransferOwnership == true }.map { it.member() })
}

// The same endpoint for the people who look after the room: its members, its open invitations and its settings.
@Serializable internal class SnapshotMember(val id: Long, val username: String, val role: String,
    @SerialName("joined_at") val joinedAt: String, @SerialName("active_connections") val activeConnections: Int)
@Serializable internal class SnapshotInvitation(val id: Long, val username: String,
    @SerialName("invited_by_username") val invitedBy: String, @SerialName("created_at") val createdAt: String)
@Serializable internal class SnapshotReply(val room: RoomInfo, val members: List<SnapshotMember>, val invitations: List<SnapshotInvitation>)
@Serializable internal class UpdateRoomRequest(@SerialName("room_id") val roomId: Long, val name: String,
    @SerialName("info_line") val infoLine: String, val visibility: String, @SerialName("minimum_age") val minimumAge: Int,
    @SerialName("inactivity_timeout_seconds") val inactivityTimeoutSeconds: Int, @SerialName("guest_access") val guestAccess: String)
@Serializable internal class RoomPersonRequest(@SerialName("room_id") val roomId: Long, @SerialName("target_user_id") val userId: Long)
@Serializable internal class RoomRoleRequest(@SerialName("room_id") val roomId: Long, @SerialName("target_user_id") val userId: Long, val role: String)
@Serializable internal class RemoveMemberRequest(@SerialName("room_id") val roomId: Long, @SerialName("target_user_id") val userId: Long, val announce: Boolean)
@Serializable internal class RoomStatusReply(val status: String)
@Serializable internal class CandidateRow(val id: Long, val username: String)
@Serializable internal class CandidatesReply(val users: List<CandidateRow>)

internal fun SnapshotReply.snapshot(expectedRoom: Long): RoomSnapshot {
    requireValidRoom(room, expectedRoom)
    incompatibleUnless(members.map { it.id }.distinct().size == members.size && invitations.map { it.id }.distinct().size == invitations.size &&
        members.all { it.id > 0 && it.username.isNotBlank() && it.role in setOf("owner", "moderator", "member") && it.activeConnections >= 0 } &&
        members.count { it.role == "owner" } <= 1 && invitations.all { it.id > 0 && it.username.isNotBlank() })
    // A date is only shown, so one that can't be read is left out rather than refused.
    return RoomSnapshot(room, members.map { RoomMember(it.id, it.username, it.role, serverInstant(it.joinedAt), it.activeConnections > 0) },
        invitations.map { RoomInvitation(it.id, it.username, it.invitedBy, serverInstant(it.createdAt)) })
}

internal fun CandidatesReply.candidates(): List<RoomCandidate> {
    incompatibleUnless(users.size <= ROOM_CANDIDATES && users.all { it.id > 0 && it.username.isNotBlank() } && users.map { it.id }.distinct().size == users.size)
    return users.map { RoomCandidate(it.id, it.username) }
}

/** How many names one lookup asks for. */
internal const val ROOM_CANDIDATES = 20

internal fun requireValidRoom(room: RoomInfo, expectedId: Long? = null) {
    // Displayed metadata is not a new creation request. Imported/existing strings need not
    // satisfy today's input limits; authorization and effective policy remain server-owned.
    if (room.id <= 0 || (expectedId != null && room.id != expectedId) || room.createdBy <= 0 ||
        room.visibility !in setOf("public", "unlisted", "private") ||
        room.guestAccess !in setOf("none", "read", "write") ||
        room.minimumAge < 0 || room.inactivityTimeoutSeconds < 0 ||
        room.memberRole !in setOf(null, "member", "moderator", "owner") || room.unreadCount < 0 ||
        (room.lastReadMessageId != null && room.lastReadMessageId < 0)) throw ApiFailure(FailureKind.INCOMPATIBLE)
    room.muted?.let { requireValidMute(it, room.id) }
}
