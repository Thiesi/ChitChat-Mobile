package io.github.thiesi.chitchat.core.moderation

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant

/*
 * Moderating in place (docs/design/moderation.md; ChitChat v3.10.0 docs/api/admin.md "Moderating in place"). What may be
 * done to a person comes only from their profile (`profile.moderation`, `can_remove_avatar`), and the server decides again
 * on every request. Each action is one CSRF POST, never resent.
 */

/** A mute or a ban that applies now. [until] is null when it lasts until someone lifts it. */
class Restriction(val id: Long, val reason: String, val until: Instant?)

/** What this account may do to the person in one room. [role] is theirs there, null when they aren't a member. */
class RoomPowers(val roomId: Long, val roomName: String, val role: String?, val canSetModerator: Boolean, val canRemove: Boolean,
    val canMute: Boolean, val mute: Restriction?)

/** What this account may do to the person on the whole server. */
class ServerPowers(val canSignOut: Boolean, val canBan: Boolean, val canMute: Boolean, val canRequireName: Boolean,
    val nameRequired: Boolean, val ban: Restriction?, val mute: Restriction?)

class GuestPowers(val canEnd: Boolean, val canBlock: Boolean)

/** The profile's `moderation`, or null when there's nothing this account may do. Names and reasons never reach a log. */
class PersonModeration(val room: RoomPowers?, val everywhere: ServerPowers?, val guest: GuestPowers?)

enum class ModerationKind(
    /** Asks for a reason, for a length of time, and whether to say so in the room. */
    val reason: Boolean = false, val spans: List<ModerationSpan> = emptyList(), val announces: Boolean = false,
    /** Happens right away: it only takes back something, and can be done again. */
    val direct: Boolean = false,
    /** The server doesn't take it without a reason. */
    val reasonRequired: Boolean = false) {
    MAKE_MODERATOR(direct = true), REMOVE_MODERATOR(direct = true),
    REMOVE_FROM_ROOM(announces = true),
    MUTE_IN_ROOM(reason = true, spans = MUTES, announces = true), UNMUTE_IN_ROOM(direct = true),
    MUTE_EVERYWHERE(reason = true, spans = MUTES), UNMUTE_EVERYWHERE(direct = true),
    SIGN_OUT, BAN(reason = true, spans = BANS, announces = true), UNBAN(direct = true),
    REQUIRE_NAME(reason = true, reasonRequired = true), REMOVE_PICTURE,
    END_VISIT, BLOCK_CONNECTION(reason = true, spans = BLOCKS),
}

/** How long it lasts. Null seconds: until someone lifts it. */
enum class ModerationSpan(val seconds: Long?) { HOUR(3_600), DAY(86_400), WEEK(604_800), MONTH(2_592_000), OPEN(null) }
private val MUTES = listOf(ModerationSpan.HOUR, ModerationSpan.DAY, ModerationSpan.WEEK, ModerationSpan.OPEN)
private val BANS = listOf(ModerationSpan.DAY, ModerationSpan.WEEK, ModerationSpan.MONTH, ModerationSpan.OPEN)
/** The server takes exactly these. */
private val BLOCKS = listOf(ModerationSpan.HOUR, ModerationSpan.DAY, ModerationSpan.WEEK)

/**
 * One thing to do to one person, as it was decided on screen. [roomId] is the room the card was opened from, [restriction]
 * the mute that's being lifted. The reason stays in memory and goes as typed; the server trims it.
 */
class ModerationAction(val kind: ModerationKind, val userId: Long, val roomId: Long? = null, val restriction: Long? = null,
    val span: ModerationSpan? = null, val reason: String = "", val announce: Boolean = false) {
    override fun toString() = "ModerationAction($kind)"
}

/** The server counts a reason like a report's details, up to this many characters. */
const val MODERATION_REASON_MAX = 500
fun moderationReasonTooLong(text: String) = ReportDetails.length(text) > MODERATION_REASON_MAX

/** What can be offered right now, in the order it's shown. */
fun PersonModeration.roomKinds(): List<ModerationKind> = room?.let { room -> listOfNotNull(
    (if (room.role == "moderator") ModerationKind.REMOVE_MODERATOR else ModerationKind.MAKE_MODERATOR).takeIf { room.canSetModerator },
    (if (room.mute != null) ModerationKind.UNMUTE_IN_ROOM else ModerationKind.MUTE_IN_ROOM).takeIf { room.canMute },
    ModerationKind.REMOVE_FROM_ROOM.takeIf { room.canRemove }) }.orEmpty()

fun PersonModeration.serverKinds(): List<ModerationKind> = everywhere?.let { all -> listOfNotNull(
    (if (all.mute != null) ModerationKind.UNMUTE_EVERYWHERE else ModerationKind.MUTE_EVERYWHERE).takeIf { all.canMute },
    ModerationKind.REQUIRE_NAME.takeIf { all.canRequireName && !all.nameRequired },
    ModerationKind.SIGN_OUT.takeIf { all.canSignOut },
    (if (all.ban != null) ModerationKind.UNBAN else ModerationKind.BAN).takeIf { all.canBan }) }.orEmpty()

fun PersonModeration.guestKinds(): List<ModerationKind> = guest?.let { guest -> listOfNotNull(
    ModerationKind.END_VISIT.takeIf { guest.canEnd }, ModerationKind.BLOCK_CONNECTION.takeIf { guest.canBlock }) }.orEmpty()

interface ModerationOperations {
    /** One POST for the rendered [expected] session. Returns only when the server confirmed it. */
    suspend fun act(expected: SessionState, action: ModerationAction)
}

internal class SessionModerationRepository(private val sessions: SessionRepository) : ModerationOperations {
    override suspend fun act(expected: SessionState, action: ModerationAction) {
        if (action.userId <= 0 || moderationReasonTooLong(action.reason)) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val access = sessions.openAccess(expected)
        val person = action.userId
        fun room() = requireNotNull(action.roomId)
        when (action.kind) {
            ModerationKind.MAKE_MODERATOR -> sessions.authorized(access) { setRoomRole(room(), person, "moderator", access.csrf) }
            ModerationKind.REMOVE_MODERATOR -> sessions.authorized(access) { setRoomRole(room(), person, "member", access.csrf) }
            ModerationKind.REMOVE_FROM_ROOM -> sessions.authorized(access) { removeRoomMember(room(), person, action.announce, access.csrf) }
            ModerationKind.MUTE_IN_ROOM -> sessions.authorized(access) { mute(person, room(), requireNotNull(action.span), action.reason, action.announce, access.csrf) }
            ModerationKind.MUTE_EVERYWHERE -> sessions.authorized(access) { mute(person, null, requireNotNull(action.span), action.reason, false, access.csrf) }
            ModerationKind.UNMUTE_IN_ROOM, ModerationKind.UNMUTE_EVERYWHERE -> sessions.authorized(access) { unmute(requireNotNull(action.restriction), access.csrf) }
            ModerationKind.SIGN_OUT -> sessions.authorized(access) { signOutPerson(person, access.csrf) }
            ModerationKind.BAN -> sessions.authorized(access) { ban(person, action.roomId, requireNotNull(action.span), action.reason, action.announce, access.csrf) }
            ModerationKind.UNBAN -> sessions.authorized(access) { unban(person, access.csrf) }
            ModerationKind.REMOVE_PICTURE -> sessions.authorized(access) { removeProfilePicture(access.csrf, person) }
            ModerationKind.REQUIRE_NAME -> sessions.authorized(access, RateBudget.MODERATION_ACTION) { requireNewUsername(person, action.reason, access.csrf) }
            ModerationKind.END_VISIT -> sessions.authorized(access, RateBudget.MODERATION_ACTION) { endGuestVisit(person, access.csrf) }
            ModerationKind.BLOCK_CONNECTION -> sessions.authorized(access, RateBudget.MODERATION_ACTION) {
                blockGuestConnection(person, requireNotNull(action.span?.seconds), action.reason, access.csrf) }
        }
    }
}
