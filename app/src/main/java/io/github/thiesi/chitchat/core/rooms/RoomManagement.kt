package io.github.thiesi.chitchat.core.rooms

import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/** Someone in a room, as the people who run it see them. [here] was true when the list was read; it isn't live. */
class RoomMember(val id: Long, val username: String, val role: String, val joinedAt: Instant?, val here: Boolean)

/** An invitation nobody has answered yet. */
class RoomInvitation(val id: Long, val username: String, val invitedBy: String, val at: Instant?)

/** An account that could be invited. */
class RoomCandidate(val id: Long, val username: String)

/** `admin/rooms/snapshot.php`: private facts for the room's owner and global room managers. Memory only. */
class RoomSnapshot(val room: RoomInfo, val members: List<RoomMember>, val invitations: List<RoomInvitation>)

/** Everything about a room that can be edited. The server takes it as a whole, so nothing is ever left out. */
data class RoomSettings(val name: String, val infoLine: String, val visibility: String, val minimumAge: Int,
    val inactivityTimeoutSeconds: Int, val guestAccess: String) {
    /** As the server stores it: trimmed the way it trims. */
    fun normalized(): RoomSettings = request().normalized().let { RoomSettings(it.name, it.infoLine, it.visibility, it.minimumAge,
        it.inactivityTimeoutSeconds, it.guestAccess) }
    /** The server's own refusal code for what's wrong, before anything is sent. */
    fun problem(): String? = validateRoomCreation(request())
    // The key can't be edited; any valid one lets the creation rules check the rest.
    private fun request() = CreateRoom("room", name, infoLine, visibility, minimumAge, inactivityTimeoutSeconds, guestAccess)
    override fun toString() = "RoomSettings"
}

fun RoomInfo.settings() = RoomSettings(name, infoLine, visibility, minimumAge, inactivityTimeoutSeconds, guestAccess)

/** Guests can only be let into public rooms without a minimum age. */
fun guestsQualify(visibility: String, minimumAge: Int) = visibility == "public" && minimumAge == 0

/** Who the server lets manage [room]: its owner, and the roles that manage every room. Never a room moderator. */
fun canManageRoom(user: SessionUser?, room: RoomInfo) = user != null && !user.guest &&
    (room.memberRole == "owner" || user.roles.any { it in setOf("super_admin", "admin", "chat_admin") })

/** The server looks for names starting with these 2–32 characters. */
fun validRoomPersonSearch(text: String) = Regex("[A-Za-z0-9_.-]{2,32}").matches(text)

/**
 * Looking after one room. Every write is one CSRF POST, never replayed, and every refusal stays typed. None of them needs
 * a fresh proof of who you are (only deleting and handing on a room do).
 */
interface RoomManagementOperations {
    val session: StateFlow<SessionState>
    suspend fun snapshot(roomId: Long): RoomSnapshot
    suspend fun update(roomId: Long, settings: RoomSettings): RoomInfo
    suspend fun setModerator(roomId: Long, userId: Long, moderator: Boolean)
    /** [announce] posts the server's fixed line in the room. */
    suspend fun remove(roomId: Long, userId: Long, announce: Boolean)
    suspend fun invite(roomId: Long, userId: Long)
    suspend fun withdraw(roomId: Long, userId: Long)
    suspend fun candidates(roomId: Long, name: String): List<RoomCandidate>
}
