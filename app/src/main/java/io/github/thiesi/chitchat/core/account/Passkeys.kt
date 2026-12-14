package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.apiJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The phone's passkeys (docs/milestones/passkeys.md). The server's options go to the phone, and the phone's reply goes back
 * to the server; both are opaque here, stay in memory and are never logged.
 */
interface Passkeys {
    /** This phone can use and save passkeys. */
    val supported: Boolean
    /** The phone asks the person for a passkey. Cancelling the caller closes the phone's window. */
    suspend fun use(options: String): String
    /** The phone offers to save a new one. */
    suspend fun create(options: String): String

    companion object {
        val NONE = object : Passkeys {
            override val supported = false
            override suspend fun use(options: String): String = throw passkeyRefusal(PASSKEY_FAILED)
            override suspend fun create(options: String): String = throw passkeyRefusal(PASSKEY_FAILED)
        }
    }
}

/** One question for the phone's own window. It outlives a rotation; the window asks again then. */
class PasskeyRequest internal constructor(internal val options: String, internal val creating: Boolean) {
    internal val answer = CompletableDeferred<String>()
    override fun toString() = "PasskeyRequest(creating=$creating)"
}

/** Hands a question to the one window that can ask it (`PasskeyWindow`, at the app's root) and waits for the answer. */
class PasskeyPrompts(override val supported: Boolean) : Passkeys {
    private val mutable = MutableStateFlow<PasskeyRequest?>(null)
    internal val request = mutable.asStateFlow()

    override suspend fun use(options: String) = ask(PasskeyRequest(options, creating = false))
    override suspend fun create(options: String) = ask(PasskeyRequest(options, creating = true))

    private suspend fun ask(request: PasskeyRequest): String {
        if (!supported) throw passkeyRefusal(PASSKEY_FAILED)
        if (!mutable.compareAndSet(null, request)) throw passkeyRefusal(PASSKEY_CANCELLED)
        try { return request.answer.await() } finally { mutable.compareAndSet(request, null) }
    }
}

/** What a passkey is asked for, with the server's path for its options. */
internal enum class PasskeyStep(val path: String) {
    SIGN_IN("mfa/login-options.php"), CONFIRM("mfa/step-up-options.php"),
    RESET("password-reset/mfa-options.php"), ADD("account/mfa/register-options.php")
}

/**
 * The `public_key` of an options reply, unchanged, for the phone.
 *
 * Every server sees the same app, and the phone checks only whether the app may use a passkey's site, not which server is
 * asking. So the app does what a browser does: the options must be for the connected server's own host, or for a parent
 * domain of it that somebody can own. Otherwise a dishonest server could have someone's passkey for another server used.
 */
internal fun passkeyOptions(body: String, step: PasskeyStep, host: String, ownable: (String) -> Boolean = ::ownableDomain): String {
    val options = try { (apiJson.parseToJsonElement(body) as? JsonObject)?.get("public_key") as? JsonObject }
        catch (_: IllegalArgumentException) { null } ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
    fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
    val site = if (step == PasskeyStep.ADD) (options["rp"] as? JsonObject)?.text("id") else options.text("rpId")
    if (options.text("challenge") == null || site == null) throw ApiFailure(FailureKind.INCOMPATIBLE)
    if (!passkeySiteMatches(site, host, ownable)) throw passkeyRefusal(PASSKEY_OTHER_SERVER)
    return options.toString()
}

internal fun passkeySiteMatches(site: String, host: String, ownable: (String) -> Boolean): Boolean =
    site.equals(host, ignoreCase = true) || host.endsWith(".$site", ignoreCase = true) && ownable(site)

/** Not a public suffix such as "com" or "co.uk". Anything that can't be told counts as one. */
private fun ownableDomain(site: String): Boolean =
    try { "https://$site/".toHttpUrlOrNull()?.topPrivateDomain() != null } catch (_: RuntimeException) { false }

// The app's own codes for what the phone answered; they never come from a server.
internal const val PASSKEY_CANCELLED = "passkey_cancelled"
internal const val PASSKEY_NONE_HERE = "passkey_none_here"
internal const val PASSKEY_EXISTS_HERE = "passkey_exists_here"
internal const val PASSKEY_OTHER_SERVER = "passkey_other_server"
internal const val PASSKEY_FAILED = "passkey_failed"

internal fun passkeyRefusal(code: String) = ApiFailure(FailureKind.HTTP, code = code)

enum class PasskeyProblem {
    /** The person closed the phone's window, or let it time out. */
    CANCELLED,
    NONE_HERE,
    /** The account has none at all. */
    NOT_SET_UP,
    /** The server can't take passkeys, or not from this app. */
    UNAVAILABLE,
    OTHER_ACCOUNT, EXISTS, FAILED;

    /** Asking again can't help, so it isn't offered again. */
    val lasting: Boolean get() = this == NOT_SET_UP || this == UNAVAILABLE
}

private val NOT_FROM_HERE = setOf("webauthn_not_configured", "webauthn_unavailable", "webauthn_origin_mismatch",
    "webauthn_rp_mismatch", "webauthn_cross_origin_forbidden", PASSKEY_OTHER_SERVER)
private val DIDNT_WORK = setOf(PASSKEY_FAILED, "invalid_passkey_assertion", "passkey_counter_reuse", "invalid_webauthn_payload",
    "invalid_webauthn_key", "unsupported_attestation", "unsupported_passkey_algorithm", "webauthn_challenge_expired",
    "webauthn_challenge_missing", "webauthn_challenge_mismatch", "webauthn_type_mismatch", "webauthn_user_presence_required",
    "webauthn_user_verification_required")

/** What a passkey step came to, if [this] is about one. Each is definite: nothing was proven and nothing changed. */
internal fun ApiFailure.passkeyProblem(): PasskeyProblem? = when (code) {
    PASSKEY_CANCELLED -> PasskeyProblem.CANCELLED
    PASSKEY_NONE_HERE -> PasskeyProblem.NONE_HERE
    "passkey_not_configured" -> PasskeyProblem.NOT_SET_UP
    in NOT_FROM_HERE -> PasskeyProblem.UNAVAILABLE
    "unknown_passkey", "webauthn_user_mismatch" -> PasskeyProblem.OTHER_ACCOUNT
    PASSKEY_EXISTS_HERE, "passkey_already_registered" -> PasskeyProblem.EXISTS
    in DIDNT_WORK -> PasskeyProblem.FAILED
    else -> null
}
