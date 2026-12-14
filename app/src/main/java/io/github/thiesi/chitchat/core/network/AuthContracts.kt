package io.github.thiesi.chitchat.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.conversation.RoomMute
import io.github.thiesi.chitchat.core.direct.MessagePrivacy
import io.github.thiesi.chitchat.core.media.AttachmentPolicy

internal val apiJson = Json { ignoreUnknownKeys = true }

@Serializable
data class SessionUser(
    val id: Long,
    val username: String,
    val roles: List<String>,
    @SerialName("session_version") val sessionVersion: Int,
    val guest: Boolean,
)

@Serializable
data class SignInProvider(val id: String, val label: String)

@Serializable
data class Lockdown(val enabled: Boolean, val message: String? = null)

// Secret-bearing wire models deliberately do not generate data-class toString().
@Serializable
internal class SessionReply(
    @SerialName("csrf_token") val csrfToken: String,
    val user: SessionUser?,
    @SerialName("registration_enabled") val registrationEnabled: Boolean,
    @SerialName("sign_in_providers") val providers: List<SignInProvider>,
    val lockdown: Lockdown,
    @SerialName("ignored_user_ids") val ignoredUserIds: List<Long>? = null,
    @SerialName("muted_everywhere") val mutedEverywhere: RoomMute? = null,
    val preferences: DisplayPreferences? = null,
    val privacy: MessagePrivacy? = null,
    @SerialName("share_typing") @Serializable(with = StrictJsonBoolean::class) val shareTyping: Boolean? = null,
    @SerialName("attachments") @Serializable(with = AttachmentPolicySerializer::class)
    val attachmentPolicy: AttachmentPolicy = AttachmentPolicy.Unknown,
    @SerialName("web_push") @Serializable(with = io.github.thiesi.chitchat.core.push.WebPushDiscoverySerializer::class)
    val webPush: io.github.thiesi.chitchat.core.push.WebPushDiscovery = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown,
    /** Read leniently: a malformed `application` never fails the bootstrap; see [installationName]. */
    val application: kotlinx.serialization.json.JsonElement? = null,
    /** Read leniently (P-221, ChitChat v3.14.0); see [accessibilityFeedbackUrl]. */
    @SerialName("accessibility_feedback") val accessibilityFeedback: kotlinx.serialization.json.JsonElement? = null,
    /** Read leniently (policies.md): missing means unknown; see [io.github.thiesi.chitchat.core.policies.policyDiscovery]. */
    val policies: kotlinx.serialization.json.JsonElement? = null,
    /** Read leniently (session.md, ChitChat v3.17.0); see [installationAbout]. */
    @SerialName("sign_in_description") val about: kotlinx.serialization.json.JsonElement? = null,
    @SerialName("sign_in_description_lang") val aboutLanguage: kotlinx.serialization.json.JsonElement? = null,
) {
    /** The server-update facts of this body (server-update.md), attached by [SessionHttp.bootstrap]; never decoded. */
    @kotlinx.serialization.Transient
    var discovery: io.github.thiesi.chitchat.core.session.ServerDiscovery? = null
    /** `user.rules` (policies.md), attached from the raw body; never part of the user's identity. */
    @kotlinx.serialization.Transient
    var rules: io.github.thiesi.chitchat.core.policies.RulesStatus? = null
    /** `user.recovery_key` (password-recovery.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var recoveryKey: io.github.thiesi.chitchat.core.account.RecoveryKeyStatus = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Unknown
    /** `capabilities.signed_in_sessions` (signed-in-sessions.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var signInPlacesOffered: Boolean = false
    /** `capabilities.totp` (totp.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var authenticatorOffered: Boolean = false
    /** `user.username_change` (username-change.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var requiredUsername: io.github.thiesi.chitchat.core.account.RequiredUsername? = null
    /** `guest_access` and `user.guest_expires_at` (guest-access.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var guestVisitsOffered: Boolean = false
    @kotlinx.serialization.Transient
    var visitEnds: java.time.Instant? = null
    /** `capabilities.native_auth_handoff` and `pending_sign_up` (native-auth.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var browserSignInOffered: Boolean = false
    /** `capabilities.native_passkey_origins` (mfa.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var appPasskeysOffered: Boolean = false
    /** `uploads_allowed` (upload-trust.md, #496), attached from the raw body; see [io.github.thiesi.chitchat.core.session.uploadsAllowed]. */
    @kotlinx.serialization.Transient
    var uploadsAllowed: Boolean = false
    @kotlinx.serialization.Transient
    var pendingSignUp: SignInProvider? = null
}

/** `POST password.php` (authentication.md). */
@Serializable
internal class PasswordChangeRequest(
    @SerialName("current_password") val currentPassword: String,
    @SerialName("new_password") val newPassword: String,
) {
    override fun toString() = "PasswordChangeRequest(redacted)"
}

@Serializable
internal class RevokePlaceRequest(val id: String)

@Serializable
internal class RevokedPlaceReply(@Serializable(with = StrictJsonBoolean::class) val revoked: Boolean?)

@Serializable
internal class RevokedPlacesReply(@SerialName("revoked_count") val count: Int)

/** What an installation says about itself to people who aren't signed in: plain text in paragraphs, and its language. */
data class InstallationAbout(val paragraphs: List<String>, val language: String?)

/**
 * `sign_in_description` (session.md): the administrator's plain text, at most 1,000 characters. Paragraphs end at blank
 * lines and a single line break stays one, as on the website; never Markdown, HTML or links. Anything else is no text.
 */
internal fun installationAbout(text: kotlinx.serialization.json.JsonElement?, language: kotlinx.serialization.json.JsonElement?): InstallationAbout? {
    fun string(value: kotlinx.serialization.json.JsonElement?) = (value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    // A browser form sends its line breaks as CRLF.
    val raw = string(text)?.takeIf { it.codePointCount(0, it.length) <= 1000 }?.replace("\r\n", "\n")?.replace('\r', '\n') ?: return null
    val paragraphs = raw.split(Regex("\\n[ \\t]*\\n\\s*")).map { part ->
        part.split('\n').map { it.trim(' ', '\t') }.filter(String::isNotEmpty).joinToString("\n")
    }.filter(String::isNotBlank)
    return if (paragraphs.isEmpty()) null else InstallationAbout(paragraphs, string(language)?.takeIf { it == "de" || it == "en" })
}

/**
 * The server's accessibility feedback address (`accessibility_feedback.url`, P-221), presence-gated: an `https` URL
 * with a host and no credentials, or a `mailto` address (scheme compared case-insensitively), at most 2,048 characters with no whitespace or control
 * characters. A missing or null field, or anything else, is null: no row, no button, no fallback address.
 */
internal fun accessibilityFeedbackUrl(field: kotlinx.serialization.json.JsonElement?): String? {
    val url = ((field as? kotlinx.serialization.json.JsonObject)?.get("url") as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }?.content ?: return null
    if (url.isEmpty() || url.length > 2048 || url.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = try { java.net.URI(url) } catch (_: java.net.URISyntaxException) { return null }
    // Schemes are case-insensitive (RFC 3986); only the scheme's case is normalized, so intents resolve. Everything after
    // it, a mailto's subject or body included, passes through exactly as the server sent it.
    val scheme = uri.scheme?.lowercase() ?: return null
    val normalized = scheme + url.substring(scheme.length)
    return when (scheme) {
        "https" -> normalized.takeIf { !uri.host.isNullOrEmpty() && uri.rawUserInfo == null }
        "mailto" -> normalized.takeIf { !uri.rawSchemeSpecificPart.isNullOrEmpty() }
        else -> null
    }
}

/**
 * The installation's display name (`application.name`, ChitChat#149), for copy only: trimmed, 1–80
 * characters and free of control characters, else null so the UI uses the host.
 */
internal fun installationName(application: kotlinx.serialization.json.JsonElement?): String? {
    val name = ((application as? kotlinx.serialization.json.JsonObject)?.get("name") as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }?.content?.trim() ?: return null
    return name.takeIf { it.length in 1..80 && it.none { c -> c.isISOControl() } }
}

@Serializable
internal class AuthReply(
    @SerialName("csrf_token") val csrfToken: String,
    val user: SessionUser? = null,
    @SerialName("mfa_required") val mfaRequired: Boolean = false,
    val methods: List<String> = emptyList(),
    @SerialName("recovery_codes_remaining") val recoveryCodesRemaining: Int? = null,
    val restored: Boolean = false,
    @SerialName("restoration_pending") val restorationPending: Boolean = false,
) {
    /** `user.rules` on a login or registration user (policies.md), attached from the raw body. */
    @kotlinx.serialization.Transient
    var rules: io.github.thiesi.chitchat.core.policies.RulesStatus? = null
    /** `user.recovery_key` on a login or registration user (password-recovery.md). */
    @kotlinx.serialization.Transient
    var recoveryKeyStatus: io.github.thiesi.chitchat.core.account.RecoveryKeyStatus = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Unknown
    /** The top-level key `register.php` returns once, for a password account. Never printed. */
    @kotlinx.serialization.Transient
    var registrationRecoveryKey: io.github.thiesi.chitchat.core.account.RecoveryKey? = null
    /** `user.username_change`, as on [SessionReply]. */
    @kotlinx.serialization.Transient
    var requiredUsername: io.github.thiesi.chitchat.core.account.RequiredUsername? = null
    /** `user.guest_expires_at` on a started visit. */
    @kotlinx.serialization.Transient
    var visitEnds: java.time.Instant? = null
}

/** `POST guest/start.php` (guest-access.md). */
@Serializable
internal class GuestStartRequest(
    @SerialName("challenge_nonce") val challengeNonce: String?,
    @SerialName("challenge_solution") val challengeSolution: String?,
    @SerialName("accepted_rules_version") val acceptedRulesVersion: Int? = null,
) {
    override fun toString() = "GuestStartRequest(redacted)"
}

@Serializable
internal class UsernameRequest(val username: String)

@Serializable
internal class UsernameReply(val user: SessionUser)

@Serializable
internal class RegistrationChallengeReply(val challenge: RegistrationChallenge?)

/** `POST password-reset.php` (password-recovery.md). The key is sent as typed after trimming; the server normalizes. */
@Serializable
internal class PasswordResetRequest(
    val username: String,
    @SerialName("recovery_key") val recoveryKey: String,
    @SerialName("new_password") val newPassword: String,
    @SerialName("challenge_nonce") val challengeNonce: String,
    @SerialName("challenge_solution") val challengeSolution: String,
) {
    override fun toString() = "PasswordResetRequest(redacted)"
}

/** The 202 `pending_mfa` reply of a reset: not signed in, only MFA or cancel can follow. */
@Serializable
internal class PendingResetReply(
    val status: String,
    @SerialName("mfa_required") val mfaRequired: Boolean = false,
    @SerialName("csrf_token") val csrfToken: String,
    val methods: List<String> = emptyList(),
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
internal class ResetCodeRequest(val code: String) {
    override fun toString() = "ResetCodeRequest(redacted)"
}

@Serializable
internal class ResetCancelReply(val status: String, @SerialName("csrf_token") val csrfToken: String)

@Serializable
internal class RegistrationChallenge(val nonce: String, val bits: Int)

@Serializable
internal class RegistrationRequest(
    val username: String,
    val password: String,
    @SerialName("birth_date") val birthDate: String?,
    val website: String,
    @SerialName("challenge_nonce") val nonce: String?,
    @SerialName("challenge_solution") val solution: String?,
    /** Sent only when the rendered session publishes rules (policies.md); omitted otherwise (a null default isn't encoded). */
    @SerialName("accepted_rules_version") val acceptedRulesVersion: Int? = null,
)

@Serializable
internal class PasswordRequest(val username: String, val password: String)

/** `POST native-auth/start.php` (native-auth.md). */
@Serializable
internal class BrowserStartRequest(
    @SerialName("client_id") val clientId: String,
    val purpose: String,
    val provider: String,
    @SerialName("code_challenge_method") val method: String,
    @SerialName("code_challenge") val challenge: String,
    val state: String,
) {
    override fun toString() = "BrowserStartRequest(redacted)"
}

@Serializable
internal class BrowserStartReply(@SerialName("transaction_id") val transaction: String, @SerialName("browser_url") val url: String)

/** `POST native-auth/exchange.php`. */
@Serializable
internal class BrowserExchangeRequest(
    @SerialName("transaction_id") val transaction: String,
    val code: String,
    @SerialName("code_verifier") val verifier: String,
    val state: String,
) {
    override fun toString() = "BrowserExchangeRequest(redacted)"
}

@Serializable
internal class BrowserCancelRequest(@SerialName("transaction_id") val transaction: String)

/** `POST account/identities/unlink.php`. */
@Serializable
internal class DisconnectRequest(val provider: String)

@Serializable
internal class BrowserExchangeHead(val outcome: String, val purpose: String, @SerialName("csrf_token") val csrfToken: String)

/** A browser sign-in's answer: signed in or waiting for the second step, or someone new who still needs a username. */
internal sealed interface BrowserReply {
    class Signed(val reply: AuthReply) : BrowserReply
    class New(val provider: SignInProvider, val csrfToken: String) : BrowserReply
}

/** `POST oidc/register.php`: an account without a password. */
@Serializable
internal class ProviderRegistrationRequest(
    val username: String,
    @SerialName("birth_date") val birthDate: String?,
    val website: String,
    @SerialName("challenge_nonce") val nonce: String?,
    @SerialName("challenge_solution") val solution: String?,
    @SerialName("accepted_rules_version") val acceptedRulesVersion: Int? = null,
) {
    override fun toString() = "ProviderRegistrationRequest(redacted)"
}

@Serializable
internal class RecoveryRequest(@SerialName("recovery_code") val code: String)

/** #436: the authenticator code for login-totp, step-up-totp and the reset's mfa-totp (totp.md). Never printed. */
@Serializable
internal class TotpRequest(val code: String) {
    override fun toString() = "TotpRequest(redacted)"
}

/**
 * The MFA methods this app can always complete (#436): a pending 202 must list at least one. "passkey" isn't here, because
 * the server lists it for every account, has it or not, and not every phone can use one (see PendingMfa.passkeyOffered).
 */
internal val SUPPORTED_MFA_METHODS = setOf("recovery_code", "totp")

@Serializable
internal class ErrorEnvelope(val error: ServerError)

@Serializable
internal class ServerError(
    val code: String,
    val message: String,
    @SerialName("max_bytes") @Serializable(with = AdvisoryErrorInteger::class) val maxBytes: Long? = null,
    @SerialName("retry_after_seconds") @Serializable(with = AdvisoryErrorInteger::class) val retryAfterSeconds: Long? = null,
)

enum class FailureKind { NETWORK, TLS, TIMEOUT, REDIRECT, INCOMPATIBLE, HTTP, STORAGE, EXPIRED, TOO_LARGE }

/** This phone was signed out from another device: a 401's code, and the live stream's reason. */
internal const val SESSION_REVOKED = "session_revoked"

/** Safe metadata only; never retain a response body or low-level exception containing secrets. */
class ApiFailure(
    val kind: FailureKind,
    val status: Int? = null,
    val code: String? = null,
    val retryAfterSeconds: Long? = null,
    val maxBytes: Long? = null,
    /**
     * #323: a local refusal by a [io.github.thiesi.chitchat.core.session.RateBudget] gate during a known server wait.
     * No request was made. It reads like the server's `429 rate_limited` (with the remaining wait) but stays
     * distinguishable in code and tests.
     */
    val localGate: Boolean = false,
    /** #323b3: with [localGate], the budget whose known wait refused (a send can be gated by more than one). */
    val gatedBudget: io.github.thiesi.chitchat.core.session.RateBudget? = null,
    /**
     * #449: the app's own refusal while the session is busy (a bootstrap or a policy write is running); no request was
     * made. #442: it's the `session_not_ready` local refusal (kind HTTP, no status), so screens say "still connecting";
     * background syncs and the reloads after a confirmed write read this flag, to wait for the update instead of failing.
     */
    val sessionBusy: Boolean = false,
) : java.io.IOException(kind.name)

/**
 * #436 (TL condition 1): exactly `503 totp_unavailable` (TotpCipher.php:62, thrown inside the rolled-back verification),
 * a definite refusal of the authenticator only. No wait, no refresh flag and never an uncertain write; any other 503
 * keeps its existing handling.
 */
fun ApiFailure.isTotpUnavailable(): Boolean = status == 503 && code == "totp_unavailable"

internal fun requireValidCsrf(value: String) {
    if (!value.matches(Regex("[0-9a-fA-F]{64}"))) throw ApiFailure(FailureKind.INCOMPATIBLE)
}

internal fun requireValidUser(user: SessionUser) {
    if (user.id <= 0 || user.username.isBlank() || user.username.length > 80 ||
        user.sessionVersion < 0 || user.roles.size > 50
    ) throw ApiFailure(FailureKind.INCOMPATIBLE)
}
