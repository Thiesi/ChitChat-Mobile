package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.network.apiJson
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Guest visits (docs/design/guests.md, ChitChat guest-access.md). A guest is signed in under a temporary name for one
 * visit. It's its own phase, [SessionPhase.GUEST], and every feature stays closed to it until that feature opts in, as on
 * the server. Nothing about a visit is stored on the phone.
 */

/** How the last "Start visit" went. Memory only; the next attempt replaces it. */
enum class GuestStart {
    IDLE,
    /** The check and the one start request are running. */
    STARTING,
    /** The server doesn't offer visits anymore. */
    NOT_OFFERED,
    /** The server is in maintenance. */
    PAUSED,
    /** A moderator blocked visits from this connection for a while. */
    BLOCKED,
    /** Three visits from this connection are already running. */
    FULL,
    /** The server's rules changed since they were shown; nothing started. */
    RULES_CHANGED,
    /** The answer was lost. Only a session read settles it, never a second start. */
    UNKNOWN,
    /** A session read after [UNKNOWN] found no visit. */
    NOT_STARTED,
}

/** A visit that ended by itself, named for the notice only. The app can't know why (P-197). */
class EndedVisit(val name: String)

/** `guest_access`: only an actual `true` offers a visit. */
internal fun guestVisitsOffered(body: String): Boolean = try {
    ((apiJson.parseToJsonElement(body) as? JsonObject)?.get("guest_access") as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull == true
} catch (_: IllegalArgumentException) { false }

/** `user.guest_expires_at`, the latest end of a visit; null when it's missing or unreadable, so no time is shown. */
internal fun guestVisitEnd(body: String): Instant? = try {
    (((apiJson.parseToJsonElement(body) as? JsonObject)?.get("user") as? JsonObject)?.get("guest_expires_at") as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.let(::serverInstant)
} catch (_: IllegalArgumentException) { null }
