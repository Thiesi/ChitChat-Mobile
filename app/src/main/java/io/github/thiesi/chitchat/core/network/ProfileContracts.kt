package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable internal class ProfileFactsReply(val id: Long, val username: String,
    @SerialName("member_since") val memberSince: String, val badge: String?,
    @Serializable(with = StrictJsonBoolean::class) val guest: Boolean,
    @SerialName("has_avatar") @Serializable(with = StrictJsonBoolean::class) val hasAvatar: Boolean,
    @SerialName("avatar_version") val avatarVersion: Long?,
    @SerialName("can_remove_avatar") @Serializable(with = StrictJsonBoolean::class) val canRemoveAvatar: Boolean,
    // Reporting (P-165): presence-gated, read strictly by reportFacts; missing or malformed is unknown, never an error.
    @SerialName("can_report") val canReport: kotlinx.serialization.json.JsonElement? = null,
    @SerialName("reported_by_me") val reportedByMe: kotlinx.serialization.json.JsonElement? = null,
    // Moderating in place: null for nearly everyone. Read by personModeration; anything unusable offers nothing.
    val moderation: kotlinx.serialization.json.JsonElement? = null)

@Serializable internal class ProfileReply(val profile: ProfileFactsReply,
    @SerialName("avatars_available") @Serializable(with = StrictJsonBoolean::class) val avatarsAvailable: Boolean)

internal fun ProfileReply.snapshot(userId: Long, roomId: Long?): ProfileSnapshot {
    incompatibleUnless(profile.id > 0 && profile.id == userId && profile.username.isNotBlank() &&
        serverInstant(profile.memberSince) != null && profile.hasAvatar == (profile.avatarVersion != null) &&
        (!profile.canRemoveAvatar || profile.hasAvatar))
    // version0 is a legitimate server fallback. Availability and removal hints are independent facts.
    return ProfileSnapshot(BasicProfile(profile.id, profile.username, profile.memberSince, profile.badge,
        profile.guest, profile.hasAvatar, profile.avatarVersion, profile.canRemoveAvatar), roomId, avatarsAvailable,
        reportFacts(profile.canReport, profile.reportedByMe), personModeration(profile.moderation, roomId))
}

/** `account/avatar/upload.php`'s answer (account.md). */
@Serializable
internal class ProfilePictureReply(val avatar: SavedPictureDto)

@Serializable
internal class SavedPictureDto(@SerialName("has_avatar") @Serializable(with = StrictJsonBoolean::class) val hasAvatar: Boolean,
    @SerialName("avatar_version") val avatarVersion: Long?)

@Serializable internal class PictureRemovedReply(val status: String)
