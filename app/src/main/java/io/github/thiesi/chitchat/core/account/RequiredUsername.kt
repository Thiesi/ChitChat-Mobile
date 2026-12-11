package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.apiJson
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * `user.username_change` (username-change.md): a moderator replaced the username and the person must choose a new one
 * before writing again. [reason] is the moderator's own text, shown as plain text and never logged. [requiredAt] only
 * tells one requirement from the next.
 */
class RequiredUsername(val requiredAt: String, val reason: String?, val previousSignsIn: Boolean) {
    override fun equals(other: Any?) = other is RequiredUsername && other.requiredAt == requiredAt && other.reason == reason &&
        other.previousSignsIn == previousSignsIn
    override fun hashCode() = requiredAt.hashCode()
    override fun toString() = "RequiredUsername(redacted)"
}

/** From any body with the session user. Only an actual `required: true` requires; anything else is null. */
internal fun requiredUsername(body: String): RequiredUsername? {
    val change = try {
        ((apiJson.parseToJsonElement(body) as? JsonObject)?.get("user") as? JsonObject)?.get("username_change") as? JsonObject
    } catch (_: IllegalArgumentException) { null } ?: return null
    fun flag(key: String) = (change[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
    fun text(key: String) = (change[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!flag("required")) return null
    return RequiredUsername(text("required_at").orEmpty().take(64), text("reason")?.trim()?.take(1_000)?.takeIf { it.isNotEmpty() },
        flag("sign_in_with_previous_username"))
}

private val USERNAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{2,31}")

/** The documented username rules, so a typo costs no request. The server decides everything else. */
fun isValidUsername(name: String): Boolean = USERNAME.matches(name)

/** What one `account/username.php` POST came to. Never resent: a session read settles [Unknown]. */
sealed interface UsernameChoice {
    /** The session already carries [name]. */
    data class Saved(val name: String) : UsernameChoice
    data object Invalid : UsernameChoice
    /** Taken, reserved or a placeholder; the server deliberately doesn't say which. */
    data object Taken : UsernameChoice
    /** Already chosen, for example on another device. */
    data object NotRequired : UsernameChoice
    data object Unknown : UsernameChoice
    class Failed(val failure: ApiFailure) : UsernameChoice
}

interface UsernameOperations {
    val state: StateFlow<SessionState>
    suspend fun chooseUsername(name: String, expected: SessionState): UsernameChoice
    /** The ordinary session refresh, a GET. */
    suspend fun refresh()
}
