package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.apiJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** The account's authenticator app (totp.md). [working] false: the server can't use its key right now; nothing is removed. */
class Authenticator(val working: Boolean, val createdAt: String?, val lastUsedAt: String?)

/** One passkey, display-safe. [label] is the person's own text, shown plain on one line; empty when nothing of it can be shown. */
class Passkey(val id: Long, val label: String, val synced: Boolean, val createdAt: String, val lastUsedAt: String?) {
    override fun toString() = "Passkey($id)"
}

/** `account/mfa/status.php` (mfa.md, totp.md). */
class TwoStepStatus(val enabled: Boolean, val required: Boolean, val passkeysOffered: Boolean, val codesLeft: Int,
    val authenticator: Authenticator?, val passkeys: List<Passkey>) {
    /** Another way in stays if this passkey goes: one more passkey, or an authenticator the server can use. */
    val canRemovePasskey get() = passkeys.size > 1 || authenticator?.working == true
    /** The server removes an authenticator only while a usable passkey remains. */
    val canRemoveAuthenticator get() = passkeysOffered && passkeys.isNotEmpty()
    override fun toString() = "TwoStepStatus(enabled=$enabled)"
}

/** A pending authenticator setup. [secret] and [uri] stay in memory only: never saved, logged or sent anywhere. */
class AuthenticatorSetup(val id: String, val secret: String, val uri: String) {
    override fun toString() = "AuthenticatorSetup(redacted)"
}

/** The once-only recovery codes. Memory only until the person says they're saved. */
class RecoveryCodes(val values: List<String>) {
    override fun toString() = "RecoveryCodes(redacted)"
}

/** What a request that replaces this phone's sign-in came to; it's never resent. */
sealed interface SignInRenewal {
    /** Every other place was signed out, and the new sign-in is adopted. */
    data object Renewed : SignInRenewal
    class Refused(val failure: ApiFailure) : SignInRenewal
    /** The answer was lost, and the old sign-in still works: it never happened. */
    data object NotChanged : SignInRenewal
    data object Unknown : SignInRenewal
}

private fun bad(): Nothing = throw ApiFailure(FailureKind.INCOMPATIBLE)
private fun root(body: String): JsonObject = try { apiJson.parseToJsonElement(body) as? JsonObject } catch (_: IllegalArgumentException) { null } ?: bad()
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: bad()
private fun JsonObject.string(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad()
private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** All or nothing: a method missing from the list would hide a way into the account from its owner. */
internal fun twoStepStatus(body: String): TwoStepStatus {
    val mfa = root(body)["mfa"] as? JsonObject ?: bad()
    val codes = (mfa["recovery_codes_remaining"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0..100 } ?: bad()
    val passkeys = (mfa["credentials"] as? JsonArray ?: bad()).map { element ->
        val row = element as? JsonObject ?: bad()
        Passkey((row["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: bad(),
            placeLabel(row.stringOrNull("label")).orEmpty(), row.flag("backup_state"), row.string("created_at"), row.stringOrNull("last_used_at"))
    }
    if (passkeys.distinctBy { it.id }.size != passkeys.size) bad()
    val totp = mfa["totp"] as? JsonObject
    return TwoStepStatus(mfa.flag("enabled"), mfa.flag("required_by_admin_policy"), mfa.flag("available"), codes,
        totp?.takeIf { it.flag("enabled") }?.let { Authenticator(it.flag("available"), it.stringOrNull("created_at"), it.stringOrNull("last_used_at")) },
        passkeys)
}

private val SETUP_ID = Regex("[A-Za-z0-9_-]{16,128}")
private val SETUP_KEY = Regex("[A-Z2-7]{16,128}")
/**
 * The server sends six groups of four uppercase hex digits (`MfaService.php:643` at v3.10.0). Any short printable text is
 * shown all the same: by now the server counts these codes as handed over, so refusing one would lose it for good.
 */
private val RECOVERY_CODE = Regex("[ -~]{4,64}")

/** `totp/begin.php`: only the documented shape (six digits every 30 seconds, SHA-1), which every authenticator app knows. */
internal fun authenticatorSetup(body: String): AuthenticatorSetup {
    val reply = root(body)
    fun number(key: String) = (reply[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    if (reply.string("algorithm") != "SHA1" || number("digits") != 6 || number("period_seconds") != 30) bad()
    return AuthenticatorSetup(reply.string("enrollment_id").takeIf(SETUP_ID::matches) ?: bad(),
        reply.string("secret").takeIf(SETUP_KEY::matches) ?: bad(),
        reply.string("otpauth_uri").takeIf { it.startsWith("otpauth://totp/") && it.length <= 2_000 && it.all { c -> c in '!'..'~' } } ?: bad())
}

/** The `recovery_codes` of a confirm or a regenerate; empty when the account keeps the ones it has. */
internal fun recoveryCodes(body: String): RecoveryCodes {
    val values = (root(body)["recovery_codes"] as? JsonArray ?: bad()).map {
        (it as? JsonPrimitive)?.takeIf { code -> code.isString }?.content?.takeIf(RECOVERY_CODE::matches) ?: bad()
    }
    if (values.size > 100) bad()
    return RecoveryCodes(values)
}

/** The six digits of an authenticator code as people type it (spaces, hyphens and dots allowed), or null. */
fun authenticatorCode(typed: String): String? = typed.filterNot { it in " -." }.takeIf { it.length == 6 && it.all { c -> c in '0'..'9' } }
