package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.network.apiJson
import io.github.thiesi.chitchat.core.server.ServerAddress
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/*
 * Signing in with another service, such as Google (ChitChat native-auth.md, docs/milestones/browser-sign-in.md). The
 * person signs in to it in their own browser, never in the app; the browser hands back a one-use code that is worth
 * nothing without the secrets kept here in memory.
 */

/** The server's page to open in the browser. Its address carries a one-use entry, so it's never printed. */
class BrowserPage(val url: String) {
    private val opened = AtomicBoolean()
    /** True once: a rotated or reopened screen doesn't send the person to the browser again. */
    fun openOnce(): Boolean = opened.compareAndSet(false, true)
    override fun toString() = "BrowserPage"
}

/** What the person goes to their browser for; [wire] is the server's name for it. */
enum class BrowserPurpose(internal val wire: String) {
    SIGN_IN("login"), RESTORE("restore"),
    /** Connecting a service to the account that's signed in. */
    CONNECT("link"),
    /** Proving it's still them, for an account that has no password to ask for. */
    CONFIRM("step_up");

    /** For the account that's signed in, which stays signed in. */
    val signedIn: Boolean get() = this == CONNECT || this == CONFIRM
}

/** One attempt, as screens see it. [page] is there once the server has prepared it. */
data class BrowserSignIn(val provider: SignInProvider, val purpose: BrowserPurpose, val page: BrowserPage? = null, val finishing: Boolean = false) {
    val restore: Boolean get() = purpose == BrowserPurpose.RESTORE
}

/** What the browser handed back to the app. Anyone can send one, so it only counts for the attempt it matches. */
class BrowserReturn private constructor(internal val code: String, internal val transaction: String, internal val state: String) {
    override fun toString() = "BrowserReturn"

    companion object {
        private const val PATH = "/native-auth/callback"
        private val TOKEN = Regex("[A-Za-z0-9_-]{16,256}")

        /** `<application id>:/native-auth/callback` with exactly one of each field, or null. */
        fun from(uri: String?, scheme: String): BrowserReturn? {
            if (uri == null || uri.length > 2_048) return null
            val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
            if (!parsed.scheme.equals(scheme, ignoreCase = true) || parsed.rawAuthority != null || parsed.rawPath != PATH ||
                parsed.rawFragment != null) return null
            val fields = parsed.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.groupBy({ it.substringBefore('=') }) {
                runCatching { URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8.name()) }.getOrDefault("")
            }
            fun field(name: String) = fields[name]?.singleOrNull()?.takeIf(TOKEN::matches)
            return BrowserReturn(field("code") ?: return null, field("transaction_id") ?: return null, field("state") ?: return null)
        }
    }
}

/** At most one return waiting for the app, in memory for this process. A newer one replaces it; it's taken once. */
class PendingBrowserReturn {
    private val pending = MutableStateFlow<BrowserReturn?>(null)
    val state: StateFlow<BrowserReturn?> = pending.asStateFlow()
    fun offer(back: BrowserReturn?) { if (back != null) pending.value = back }
    fun take(back: BrowserReturn): Boolean = pending.compareAndSet(back, null)
}

/** The secrets of one attempt (RFC 7636): the runtime's memory only, used once, never logged or stored. */
internal class BrowserAttempt(val provider: SignInProvider, val purpose: BrowserPurpose, val returnsTo: AuthFlow) {
    /** Settled when the server has accepted or refused it, for a screen that waits. */
    val done = CompletableDeferred<Unit>()
    val state: String = secret()
    val verifier: String = secret()
    var transaction: String? = null
    val challenge: String get() = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun matches(back: BrowserReturn): Boolean = transaction.let { it != null && same(it, back.transaction) } && same(state, back.state)

    private companion object {
        val random = SecureRandom()
        val encoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
        fun secret() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
        fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}

/**
 * The page the server wants opened: only its own sign-in page, on the server the person chose. A server that names
 * another address for it can't be followed, since nothing would say who runs that address. The browser gets the address
 * as it was read here, so the two can't understand it differently.
 */
internal fun browserPage(server: ServerAddress, url: String): BrowserPage? {
    if (url.length > 2_048 || url.any { it.isWhitespace() || it.isISOControl() }) return null
    val page = url.toHttpUrlOrNull() ?: return null
    val home = server.value.toHttpUrlOrNull() ?: return null
    return BrowserPage(page.toString()).takeIf { page.isHttps && page.username.isEmpty() && page.password.isEmpty() &&
        page.fragment == null && page.host == home.host && page.port == home.port && page.encodedPath == "/native-auth.php" }
}

/** `pending_sign_up`: the service confirmed someone new, who still needs a username. */
internal fun pendingSignUp(body: String): SignInProvider? = try {
    ((apiJson.parseToJsonElement(body) as? JsonObject)?.get("pending_sign_up") as? JsonObject)?.let { field ->
        fun text(name: String) = (field[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() && it.length <= 80 }
        SignInProvider(text("id") ?: return null, text("label") ?: return null)
    }
} catch (_: IllegalArgumentException) { null }

/** `capabilities.native_auth_handoff`: only an actual `true` offers it. The server still decides about this app. */
internal fun browserSignInOffered(body: String): Boolean = try {
    (((apiJson.parseToJsonElement(body) as? JsonObject)?.get("capabilities") as? JsonObject)?.get("native_auth_handoff") as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull == true
} catch (_: IllegalArgumentException) { false }

/** The app's own code for an attempt whose answer was lost and which left nobody signed in. */
internal const val BROWSER_UNFINISHED = "browser_unfinished"
private val TOO_LATE = setOf("expired", "code_expired", "oidc_sign_up_expired")
private val START_AGAIN = setOf(BROWSER_UNFINISHED, "superseded", "cancelled", "already_used", "state_mismatch", "verifier_mismatch",
    "code_mismatch", "provider_reauthentication_required", "native_session_changed", "native_config_changed", "account_changed", "result_not_ready", "consent_required")
private val NOT_HERE = setOf("native_client_unavailable", "native_auth_unavailable", "redirect_mismatch")
private val SOMEONE_ELSES = setOf("identity_changed", "identity_taken")

enum class BrowserProblem { TOO_LATE, START_AGAIN, NOT_HERE, SOMEONE_ELSES }

internal fun ApiFailure.browserProblem(): BrowserProblem? = when (code) {
    in TOO_LATE -> BrowserProblem.TOO_LATE
    in START_AGAIN -> BrowserProblem.START_AGAIN
    in NOT_HERE -> BrowserProblem.NOT_HERE
    in SOMEONE_ELSES -> BrowserProblem.SOMEONE_ELSES
    else -> null
}
