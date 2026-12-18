package io.github.thiesi.chitchat.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The bodies of the lookups that carry a typed name (lookups.md, ChitChat v3.26.0). Numbers are JSON integers, an absent
// value is left out, and none has a generated string form: the name stays out of logs.

/** `direct-messages/users.php`. */
@Serializable internal class PeopleLookup(val search: String, val limit: Int)

/** `rooms/mentionable-users.php` and `admin/rooms/search-users.php`. */
@Serializable internal class RoomPeopleLookup(@SerialName("room_id") val roomId: Long, val search: String, val limit: Int)

/** `admin/users.php`; the cursor encodes the search it belongs to, so it travels in the body as well. */
@Serializable internal class DirectoryLookup(val limit: Int, val sort: String, val search: String? = null,
    val filter: String? = null, val cursor: String? = null)

/** `capabilities.lookups_by_post`: only an actual `true` offers the POST form; an older server answers it with 405. */
internal fun lookupsByPostOffered(body: String): Boolean = try {
    (((apiJson.parseToJsonElement(body) as? JsonObject)?.get("capabilities") as? JsonObject)?.get("lookups_by_post") as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull == true
} catch (_: IllegalArgumentException) { false }
