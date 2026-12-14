package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.network.apiJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The first ChitChat release with `uploads_allowed` and "Uploads need trust" (upload-trust.md, #496). */
private val UPLOAD_TRUST_SINCE = listOf(3L, 24L, 0L)

/**
 * `session.php`'s `uploads_allowed` (upload-trust.md, ChitChat #496): whether this account may upload attachments or a
 * profile picture. Upload controls show only when it is exactly `true`: `false`, `null`, a string or any other value is
 * not allowed. A missing key means not allowed only on a server that reports 3.24.0 or newer; an older server (or one
 * whose version can't be read) has no such setting, so its uploads stay as they were. Never persisted.
 */
internal fun uploadsAllowed(body: String, version: String?): Boolean {
    val root = try { apiJson.parseToJsonElement(body) as? JsonObject } catch (_: IllegalArgumentException) { null } ?: return false
    if (!root.containsKey("uploads_allowed")) return !uploadTrustServer(version)
    return (root["uploads_allowed"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
}

/** The server reports a version with the upload-trust setting (3.24.0 or newer). An unreadable version is older. */
internal fun uploadTrustServer(version: String?): Boolean {
    val parsed = parseServerVersion(version) ?: return false
    for (i in 0..2) if (parsed[i] != UPLOAD_TRUST_SINCE[i]) return parsed[i] > UPLOAD_TRUST_SINCE[i]
    return true
}
