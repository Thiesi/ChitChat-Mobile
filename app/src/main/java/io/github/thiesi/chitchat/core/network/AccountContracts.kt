package io.github.thiesi.chitchat.core.network

import java.time.OffsetDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
internal class MfaStatusReply(val mfa: MfaStatus)

@Serializable
internal class MfaStatus(
    val enabled: Boolean,
    @SerialName("recovery_codes_remaining") val remaining: Int,
    /** #436: `totp {enabled, available, …}` (totp.md); read through [totpUsable], presence-gated. */
    val totp: kotlinx.serialization.json.JsonElement? = null,
    /** The ways the server would accept now; read through [passkeyUsable]. */
    @SerialName("usable_methods") val usable: kotlinx.serialization.json.JsonElement? = null,
) {
    /** Listed by the server, so the account has one and the server can check it. Missing or malformed is not usable. */
    val passkeyUsable: Boolean get() = (usable as? kotlinx.serialization.json.JsonArray).orEmpty().any {
        (it as? kotlinx.serialization.json.JsonPrimitive)?.let { method -> method.isString && method.content == "passkey" } == true }

    /** Usable for step-up only when both are the JSON literal true; missing or malformed is not usable, never an error. */
    val totpUsable: Boolean get() {
        val fields = totp as? JsonObject ?: return false
        fun strictTrue(name: String) = (fields[name] as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { !it.isString }?.content == "true"
        return strictTrue("enabled") && strictTrue("available")
    }
}

@Serializable
internal class ConfirmAuthenticatorRequest(@SerialName("enrollment_id") val id: String, val code: String)

@Serializable
internal class CancelAuthenticatorRequest(@SerialName("enrollment_id") val id: String)

@Serializable
internal class RenamePasskeyRequest(@SerialName("credential_id") val id: Long, val label: String)

@Serializable
internal class RemovePasskeyRequest(@SerialName("credential_id") val id: Long)

@Serializable
internal class IdentityMethodsReply(@SerialName("has_password") val hasPassword: Boolean)

@Serializable
internal class StepUpPasswordRequest(val password: String)

@Serializable
internal class StepUpStatus(
    val active: Boolean,
    val method: String?,
    @SerialName("verified_at") val verifiedAt: String?,
    @SerialName("expires_at") val expiresAt: String?,
    @SerialName("max_age_seconds") val maxAgeSeconds: Int,
)

internal fun requireActiveStepUp(status: StepUpStatus, method: String) {
    // PHP DATE_ATOM emits +00:00. Older Android Instant parsers accept only Z.
    val verified = try { OffsetDateTime.parse(status.verifiedAt).toInstant() } catch (_: Exception) { null }
    val expires = try { OffsetDateTime.parse(status.expiresAt).toInstant() } catch (_: Exception) { null }
    if (!status.active || status.method != method || status.maxAgeSeconds !in 60..3600 ||
        verified == null || expires == null || expires.epochSecond - verified.epochSecond != status.maxAgeSeconds.toLong()) {
        throw ApiFailure(FailureKind.INCOMPATIBLE)
    }
}

@Serializable
internal class PasswordStepUpReply(@SerialName("privileged_step_up") val status: StepUpStatus)

@Serializable
internal class StepUpSecurity(@SerialName("privileged_step_up") val status: StepUpStatus)

/** #436: `mfa/step-up-totp.php` answers `{security: {privileged_step_up}}` with no count. */
@Serializable
internal class TotpStepUpReply(val security: StepUpSecurity)

@Serializable
internal class RecoveryStepUpReply(val security: StepUpSecurity, @SerialName("recovery_codes_remaining") val remaining: Int)

@Serializable
internal class ExportReply(val filename: String, val export: JsonObject)
