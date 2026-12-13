package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.network.apiJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.OffsetDateTime

/** What one `password.php` request came to. It is never resent; a session read settles a lost answer. */
sealed interface PasswordChange {
    /** The server signed every other place out and gave this phone a fresh sign-in, already adopted. */
    data object Changed : PasswordChange
    data object WrongCurrentPassword : PasswordChange
    /** `weak_password`: the server's password rules refused the new one. */
    data object WeakPassword : PasswordChange
    /** The answer was lost, and a session read then showed the old sign-in still valid: the change never happened. */
    data object NotChanged : PasswordChange
    /** The answer was lost and nothing could settle it yet. */
    data object Unknown : PasswordChange
    /** Refused or failed before anything could change. */
    class Failed(val failure: ApiFailure) : PasswordChange
}

/** A changed password, for the Rooms screen's one-time notice; [pushStopped] when it also ended this phone's notifications. */
data class PasswordChangedNotice(val pushStopped: Boolean, /** Two-step sign-in was turned off instead. */ val twoStepOff: Boolean = false,
    /** The account had no password before. */ val firstPassword: Boolean = false)

/** One server-registered sign-in (signed-in-sessions.md): not proof that a device is online. Labels are untrusted text. */
class SignInPlace(val id: String, val current: Boolean, val createdAt: OffsetDateTime, val lastActiveAt: OffsetDateTime,
    val clientHint: String, val deviceLabel: String?) {
    /** The name to show: the device's own label when it sent one, else the server's description. */
    val title: String get() = deviceLabel ?: clientHint
    override fun toString() = "SignInPlace(redacted)"
}

class SignInPlaces(val places: List<SignInPlace>, val maximum: Int) {
    val others: List<SignInPlace> get() = places.filterNot { it.current }
    override fun toString() = "SignInPlaces(${places.size})"
}

/** A service the account signs in with. [lastUsedAt] is null when it was only ever connected. */
data class ConnectedService(val provider: SignInProvider, val connectedAt: OffsetDateTime, val lastUsedAt: OffsetDateTime?)

/** The ways into one account (`account/identities/list.php`). */
data class SignInMethods(val connected: List<ConnectedService>, val hasPassword: Boolean) {
    /** Disconnecting [provider] would leave no way in; the server refuses it too. */
    fun isLast(provider: String): Boolean = !hasPassword && connected.singleOrNull()?.provider?.id == provider
}

internal fun signInMethods(body: String): SignInMethods {
    val root = try { apiJson.parseToJsonElement(body) as? JsonObject } catch (_: IllegalArgumentException) { null } ?: incompatible()
    val hasPassword = (root["has_password"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: incompatible()
    val rows = (root["identities"] as? JsonArray ?: incompatible()).map { row ->
        val fields = row as? JsonObject ?: incompatible()
        val id = fields.text("provider")?.takeIf { it.isNotBlank() && it.length <= 80 } ?: incompatible()
        fun time(key: String) = fields.text(key)?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: incompatible()
        ConnectedService(SignInProvider(id, placeLabel(fields.text("label"))?.take(80) ?: id), time("linked_at"),
            if (fields["last_used_at"].let { it == null || it is JsonNull }) null else time("last_used_at"))
    }
    if (rows.distinctBy { it.provider.id }.size != rows.size) incompatible()
    return SignInMethods(rows, hasPassword)
}

private val PLACE_ID = Regex("[A-Za-z0-9_-]{43}")
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun incompatible(): Nothing = throw ApiFailure(FailureKind.INCOMPATIBLE)

/** A label fit for one line: control, format and line characters dropped; blank is none. */
internal fun placeLabel(raw: String?): String? = raw?.filterNot {
    it.isISOControl() || Character.getType(it) in setOf(Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt())
}?.trim()?.take(120)?.takeIf { it.isNotEmpty() }

/** `account/sessions/list.php`, all or nothing: a list with a row missing would hide a sign-in from its owner. */
internal fun signInPlaces(body: String): SignInPlaces {
    val root = try { apiJson.parseToJsonElement(body) as? JsonObject } catch (_: IllegalArgumentException) { null } ?: incompatible()
    val rows = root["sessions"] as? JsonArray ?: incompatible()
    val maximum = (root["maximum_sessions"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 } ?: incompatible()
    val places = rows.map { element ->
        val row = element as? JsonObject ?: incompatible()
        fun time(key: String) = row.text(key)?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: incompatible()
        SignInPlace(row.text("id")?.takeIf(PLACE_ID::matches) ?: incompatible(),
            (row["current"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: incompatible(),
            time("created_at"), time("last_active_at"), placeLabel(row.text("client_hint")) ?: incompatible(),
            placeLabel(row.text("device_label")))
    }
    if (places.count { it.current } > 1 || places.distinctBy { it.id }.size != places.size) incompatible()
    return SignInPlaces(places, maximum)
}

/** `capabilities.signed_in_sessions`: only an actual `true` offers the list. */
internal fun signInPlacesOffered(body: String): Boolean = capability(body, "signed_in_sessions")

/** `capabilities.totp`: only an actual `true` offers setting up an authenticator app; one that's on always shows. */
internal fun authenticatorOffered(body: String): Boolean = capability(body, "totp")

/** `capabilities.native_passkey_origins`: the server takes passkeys from some Android app. Whether from this one, it says when asked. */
internal fun appPasskeysOffered(body: String): Boolean = capability(body, "native_passkey_origins")

private fun capability(body: String, name: String): Boolean = try {
    (((apiJson.parseToJsonElement(body) as? JsonObject)?.get("capabilities") as? JsonObject)?.get(name) as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull == true
} catch (_: IllegalArgumentException) { false }
