package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.moderation.GuestPowers
import io.github.thiesi.chitchat.core.moderation.PersonModeration
import io.github.thiesi.chitchat.core.moderation.Restriction
import io.github.thiesi.chitchat.core.moderation.RoomPowers
import io.github.thiesi.chitchat.core.moderation.ServerPowers
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable internal class RestrictionDto(val id: Long, val reason: String, @SerialName("expires_at") val expiresAt: String?)

@Serializable internal class RoomPowersDto(val id: Long, val name: String, @SerialName("member_role") val memberRole: String?,
    @SerialName("can_set_moderator") @Serializable(with = StrictJsonBoolean::class) val canSetModerator: Boolean,
    @SerialName("can_remove") @Serializable(with = StrictJsonBoolean::class) val canRemove: Boolean,
    @SerialName("can_mute") @Serializable(with = StrictJsonBoolean::class) val canMute: Boolean, val mute: RestrictionDto?)

@Serializable internal class ServerPowersDto(
    @SerialName("can_kick") @Serializable(with = StrictJsonBoolean::class) val canKick: Boolean,
    @SerialName("can_ban") @Serializable(with = StrictJsonBoolean::class) val canBan: Boolean,
    @SerialName("can_mute") @Serializable(with = StrictJsonBoolean::class) val canMute: Boolean,
    @SerialName("can_require_username_change") @Serializable(with = StrictJsonBoolean::class) val canRequireName: Boolean,
    @SerialName("username_change_required") @Serializable(with = StrictJsonBoolean::class) val nameRequired: Boolean,
    val ban: RestrictionDto?, val mute: RestrictionDto?)

@Serializable internal class GuestPowersDto(
    @SerialName("can_end") @Serializable(with = StrictJsonBoolean::class) val canEnd: Boolean,
    @SerialName("can_block_connection") @Serializable(with = StrictJsonBoolean::class) val canBlock: Boolean)

@Serializable internal class ModerationDto(val room: RoomPowersDto? = null, val everywhere: ServerPowersDto? = null, val guest: GuestPowersDto? = null)

/**
 * What this account may do to the person. Anything missing, malformed or about another room offers nothing: the card itself
 * still shows.
 */
internal fun personModeration(raw: JsonElement?, roomId: Long?): PersonModeration? {
    if (raw == null || raw is JsonNull) return null
    val facts = try { apiJson.decodeFromJsonElement<ModerationDto>(raw) } catch (_: SerializationException) { return null }
        catch (_: IllegalArgumentException) { return null }
    return try { PersonModeration(
        facts.room?.also { require(it.id == roomId) }?.let { RoomPowers(it.id, it.name, it.memberRole, it.canSetModerator, it.canRemove, it.canMute, it.mute?.domain()) },
        facts.everywhere?.let { ServerPowers(it.canKick, it.canBan, it.canMute, it.canRequireName, it.nameRequired, it.ban?.domain(), it.mute?.domain()) },
        facts.guest?.let { GuestPowers(it.canEnd, it.canBlock) })
    } catch (_: IllegalArgumentException) { null }
}

private fun RestrictionDto.domain(): Restriction {
    require(id > 0)
    return Restriction(id, reason, expiresAt?.let { requireNotNull(serverInstant(it)) })
}

@Serializable internal class MuteRequest(@SerialName("user_id") val userId: Long, @SerialName("room_id") val roomId: Long?,
    @SerialName("expires_at") val expiresAt: String?, val reason: String, val announce: Boolean)
@Serializable internal class MuteReply(val mute: MutedDto)
@Serializable internal class MutedDto(val id: Long, @SerialName("room_id") val roomId: Long?)
@Serializable internal class UnmuteRequest(@SerialName("mute_id") val muteId: Long)
@Serializable internal class BanRequest(@SerialName("target_user_id") val userId: Long, @SerialName("expires_at") val expiresAt: String?,
    val reason: String, @SerialName("room_id") val roomId: Long?, val announce: Boolean)
@Serializable internal class TargetUserRequest(@SerialName("target_user_id") val userId: Long)
@Serializable internal class UserRequest(@SerialName("user_id") val userId: Long)
@Serializable internal class NewNameRequest(@SerialName("user_id") val userId: Long, val reason: String)
@Serializable internal class NewNameReply(val user: RenamedUser)
@Serializable internal class RenamedUser(val id: Long, val username: String)
@Serializable internal class GuestBlockRequest(@SerialName("user_id") val userId: Long, @SerialName("duration_seconds") val seconds: Long, val reason: String)
