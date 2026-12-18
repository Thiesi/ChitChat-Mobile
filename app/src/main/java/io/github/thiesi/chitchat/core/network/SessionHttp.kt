package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.policies.isRulesRefusal
import io.github.thiesi.chitchat.core.policies.isUsernameChangeRefusal
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.OriginCookieJar
import io.github.thiesi.chitchat.core.session.isUploadTrustRefusal
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.rooms.validateRoomCreation
import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.mutations.AuthorMessageActions
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.realtime.PresenceStatus
import io.github.thiesi.chitchat.core.realtime.PresenceUser
import io.github.thiesi.chitchat.core.typing.TypingTarget
import io.github.thiesi.chitchat.core.notifications.NotificationPage
import io.github.thiesi.chitchat.core.notifications.NotificationReadResult
import io.github.thiesi.chitchat.core.search.MessageSearchPage
import io.github.thiesi.chitchat.core.search.MessageSearchRequest
import io.github.thiesi.chitchat.core.search.MessageSearchScope
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.profile.validateProfileTarget
import io.github.thiesi.chitchat.core.mentions.ROOM_MENTION_LIMIT
import io.github.thiesi.chitchat.core.mentions.RoomMentionUser
import io.github.thiesi.chitchat.core.mentions.normalizedRoomMentionPrefix
import io.github.thiesi.chitchat.core.mutations.validateEditedBody
import io.github.thiesi.chitchat.core.media.AttachmentUpload
import io.github.thiesi.chitchat.core.media.RoomUploadReceipt
import io.github.thiesi.chitchat.core.media.DirectUploadReceipt
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import java.io.IOException
import java.io.InterruptedIOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** No redirects, automatic replay, logging or disk cache. The platform verifies TLS. */
/** The app's identity for the server's signed-in session list. Version and Android release only,
 * never a device model; header-unsafe characters are dropped.
 */
internal fun chitChatUserAgent(versionName: String? = io.github.thiesi.chitchat.BuildConfig.VERSION_NAME,
    androidRelease: String? = android.os.Build.VERSION.RELEASE): String {
    fun token(value: String?) = value?.filter { it in '!'..'~' && it != '(' && it != ')' }?.take(32)
        ?.takeIf { it.isNotEmpty() } ?: "unknown"
    return "ChitChat-Mobile/${token(versionName)} (Android ${token(androidRelease)})"
}

internal class SessionHttp(server: ServerAddress, base: OkHttpClient = OkHttpClient(),
    private val userAgent: String = chitChatUserAgent()) {
    private val origin = server.value.toHttpUrl()

    /**
     * Rules refusals (policies.md, O3b3): the scope a request started in, captured when it's sent, and the listener told
     * when a reply is exactly `403 rules_acceptance_required`. The owner decides whether that scope is still current, so a
     * late reply never flags a successor session. Never retried or replayed here.
     */
    @Volatile internal var requestScope: () -> Any? = { null }
    @Volatile internal var onRulesRefused: ((Any?) -> Unit)? = null
    /** The same for `403 username_change_required`. */
    @Volatile internal var onUsernameRefused: ((Any?) -> Unit)? = null
    /** The same for `403 upload_trust_required` (upload-trust.md, #496). */
    @Volatile internal var onUploadTrustRefused: ((Any?) -> Unit)? = null
    private fun tellRefusal(failure: ApiFailure, started: Any?) {
        if (failure.isRulesRefusal()) onRulesRefused?.invoke(started)
        if (failure.isUsernameChangeRefusal()) onUsernameRefused?.invoke(started)
        if (failure.isUploadTrustRefusal()) onUploadTrustRefused?.invoke(started)
    }
    private val jar = OriginCookieJar(origin)
    private val client = base.newBuilder()
        .dispatcher(Dispatcher()).connectionPool(sessionConnectionPool()).eventListener(StaleSocketEvents)
        .cookieJar(jar).cache(null)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val url = chain.request().url
            if (url.scheme != "https" || url.host != origin.host || url.port != origin.port ||
                !url.encodedPath.startsWith("/api/v1/")) throw ApiFailure(FailureKind.REDIRECT)
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }.addInterceptor(StaleGetRetry).addNetworkInterceptor { chain ->
            // Cookies are attached here already and saved after this returns.
            val request = chain.request()
            val cookie = request.header("Cookie")
            if (request.tag(ReplacesSession::class.java) == null) {
                val response = chain.proceed(request)
                if (jar.accepts(cookie)) response else response.newBuilder().removeHeader("Set-Cookie").build()
            } else {
                jar.replacing(cookie)
                var replaced = false
                try { chain.proceed(request).also { replaced = it.isSuccessful } } finally { if (!replaced) jar.kept() }
            }
        }.build()

    /** Marks a request whose answer gives the signed-in account a new session ([confirmBrowser]). */
    private object ReplacesSession

    /**
     * #434: transfers have their own dispatchers, so they never take the slots of the event stream and API calls, which
     * stay on [client]'s (OkHttp's 5 per host). Both derived clients share [client]'s jar, pool, interceptors, origin
     * policy and retirement; only the slot accounting differs. Picture loads (display downloads, preview revalidation)
     * run at most [IMAGE_CALLS] at once; uploads and streamed Save/Share/Open keep OkHttp's limits on their own
     * dispatcher, so they never wait behind pictures. A queued call's callTimeout only starts once it runs (OkHttp 5.4.0
     * `RealCall.AsyncCall.run` enters the timeout; `enqueue` doesn't), so a call waiting for a slot never times out.
     */
    private val images = client.newBuilder()
        .dispatcher(Dispatcher().apply { maxRequests = IMAGE_CALLS; maxRequestsPerHost = IMAGE_CALLS }).build()
    private val files = client.newBuilder().dispatcher(Dispatcher()).build()

    /** The dispatcher each kind of call runs on (#434). */
    internal enum class Lane { API, IMAGES, FILES }
    private fun dispatcher(lane: Lane) = when (lane) {
        Lane.API -> client.dispatcher
        Lane.IMAGES -> images.dispatcher
        Lane.FILES -> files.dispatcher
    }
    /** The calls running on [lane] now, for tests (#434). */
    internal fun runningCalls(lane: Lane): List<Call> = dispatcher(lane).runningCalls()
    /** The calls waiting on [lane] now, for tests. */
    internal fun queuedCalls(lane: Lane): List<Call> = dispatcher(lane).queuedCalls()

    fun restoreCookies(cookies: List<String>) = jar.restore(cookies)
    fun savedCookies() = jar.export()
    /** Set by [retireExcept]: no new request starts on this client (TL, #296). */
    @Volatile private var retiring = false

    /**
     * Retirement that spares only an in-flight account deletion (D1, TL C1 and #296): the jar is retired (that request's
     * cookies were attached when it was sent), every other queued and running call is cancelled at once (the event
     * stream, GETs, sends, uploads, downloads), and no new request starts. Only the executor shutdown and the pool
     * eviction wait for [close], which the deletion calls when it settles. The deletion runs on the API dispatcher; every
     * call on the transfer dispatchers is cancelled (#434).
     */
    fun retireExcept() {
        retiring = true
        jar.retire()
        Lane.entries.forEach { lane ->
            val dispatcher = dispatcher(lane)
            (dispatcher.queuedCalls() + dispatcher.runningCalls())
                .filter { lane != Lane.API || it.request().tag(ClosureCall::class.java) == null }.forEach(Call::cancel)
        }
    }

    /** Tags the one request [retireExcept] spares. */
    private object ClosureCall

    // Not `retiring`: sign-out sends its prepared logout and revoke after close (they carry their own cookies).
    fun close() {
        jar.retire()
        Lane.entries.map(::dispatcher).forEach { it.cancelAll(); it.executorService.shutdown() }
        client.connectionPool.evictAll()
    }

    /** `capabilities.lookups_by_post` (lookups.md, ChitChat v3.26.0) of this runtime's latest bootstrap; see [lookup]. */
    @Volatile private var lookupsByPost = false

    suspend fun bootstrap(): SessionReply {
        val raw = request("session.php")
        if (raw.status != 200) throw ApiFailure(FailureKind.INCOMPATIBLE)
        val reply = decode<SessionReply>(raw)
        reply.discovery = io.github.thiesi.chitchat.core.session.serverDiscovery(raw.body)
        reply.rules = io.github.thiesi.chitchat.core.policies.userRulesStatus(raw.body)
        reply.recoveryKey = io.github.thiesi.chitchat.core.account.userRecoveryKeyStatus(raw.body)
        reply.guestVisitsOffered = io.github.thiesi.chitchat.core.session.guestVisitsOffered(raw.body)
        reply.visitEnds = io.github.thiesi.chitchat.core.session.guestVisitEnd(raw.body)
        reply.signInPlacesOffered = io.github.thiesi.chitchat.core.account.signInPlacesOffered(raw.body)
        reply.requiredUsername = io.github.thiesi.chitchat.core.account.requiredUsername(raw.body)
        reply.authenticatorOffered = io.github.thiesi.chitchat.core.account.authenticatorOffered(raw.body)
        reply.browserSignInOffered = io.github.thiesi.chitchat.core.session.browserSignInOffered(raw.body)
        reply.appPasskeysOffered = io.github.thiesi.chitchat.core.account.appPasskeysOffered(raw.body)
        reply.pendingSignUp = io.github.thiesi.chitchat.core.session.pendingSignUp(raw.body)
        reply.uploadsAllowed = io.github.thiesi.chitchat.core.session.uploadsAllowed(raw.body, reply.discovery?.version)
        requireValidCsrf(reply.csrfToken)
        lookupsByPost = lookupsByPostOffered(raw.body)
        reply.user?.let(::requireValidUser)
        reply.ignoredUserIds?.let { incompatibleUnless(it.all { id -> id > 0 } && it.distinct().size == it.size) }
        reply.mutedEverywhere?.let { requireValidMute(it, null) }
        incompatibleUnless(reply.preferences?.hourCycle in setOf(null, "h12", "h23"))
        return reply
    }

    suspend fun password(username: String, password: String, csrf: String, restore: Boolean = false): AuthReply {
        val reply = auth(if (restore) "account/restore.php" else "login.php", apiJson.encodeToString(PasswordRequest(username, password)), csrf)
        if (restore && ((!reply.mfaRequired && !reply.restored) || (reply.mfaRequired &&
                (!reply.restorationPending || reply.restored)))) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return reply
    }

    /**
     * One `password.php` POST, never resent. The server ends every sign-in of the account, this one included, and answers
     * with a new one: its cookie, token and session version replace this client's.
     */
    suspend fun changePassword(current: String, next: String, csrf: String): AuthReply =
        auth("password.php", apiJson.encodeToString(PasswordChangeRequest(current, next)), csrf, allowPending = false)

    /** The account's registered sign-ins (signed-in-sessions.md). A GET. */
    suspend fun signInPlaces(): io.github.thiesi.chitchat.core.account.SignInPlaces =
        io.github.thiesi.chitchat.core.account.signInPlaces(request("account/sessions/list.php").require200().body)

    /** Signs one other place out. Repeating it is harmless on the server, but nothing here repeats it. */
    suspend fun revokePlace(id: String, csrf: String) {
        incompatibleUnless(decode<RevokedPlaceReply>(request("account/sessions/revoke.php",
            apiJson.encodeToString(RevokePlaceRequest(id)), csrf).require200()).revoked == true)
    }

    /** Signs every other place out; needs step-up. Returns how many. */
    suspend fun revokeOtherPlaces(csrf: String): Int {
        val count = decode<RevokedPlacesReply>(request("account/sessions/revoke-others.php", "{}", csrf).require200()).count
        incompatibleUnless(count >= 0)
        return count
    }

    // Two-step sign-in (mfa.md, totp.md): one GET, and one POST each, never retried here.
    suspend fun twoStepStatus(): io.github.thiesi.chitchat.core.account.TwoStepStatus =
        io.github.thiesi.chitchat.core.account.twoStepStatus(request("account/mfa/status.php").require200().body)

    suspend fun beginAuthenticator(csrf: String): io.github.thiesi.chitchat.core.account.AuthenticatorSetup =
        io.github.thiesi.chitchat.core.account.authenticatorSetup(request("account/mfa/totp/begin.php", "{}", csrf).require200().body)

    suspend fun confirmAuthenticator(id: String, code: String, csrf: String): io.github.thiesi.chitchat.core.account.RecoveryCodes =
        io.github.thiesi.chitchat.core.account.recoveryCodes(request("account/mfa/totp/confirm.php",
            apiJson.encodeToString(ConfirmAuthenticatorRequest(id, code)), csrf).require200().body)

    suspend fun cancelAuthenticator(id: String, csrf: String) {
        request("account/mfa/totp/cancel.php", apiJson.encodeToString(CancelAuthenticatorRequest(id)), csrf).require200()
    }

    suspend fun removeAuthenticator(csrf: String) { request("account/mfa/totp/remove.php", "{}", csrf).require200() }

    // A passkey takes two POSTs with the phone's own window in between (mfa.md); neither is ever resent.
    /** The server's one-use question for the phone. */
    suspend fun passkeyOptions(step: io.github.thiesi.chitchat.core.account.PasskeyStep, csrf: String): String =
        io.github.thiesi.chitchat.core.account.passkeyOptions(request(step.path, "{}", csrf).require200().body, step, origin.host)

    private fun passkeyAnswer(credential: String, label: String? = null): String {
        val answer = try { apiJson.parseToJsonElement(credential) as? JsonObject } catch (_: SerializationException) { null }
            ?: throw io.github.thiesi.chitchat.core.account.passkeyRefusal(io.github.thiesi.chitchat.core.account.PASSKEY_FAILED)
        return JsonObject(listOfNotNull(label?.let { "label" to JsonPrimitive(it) }, "credential" to answer).toMap()).toString()
    }

    /** The answer for the pending sign-in or restoration. */
    suspend fun passkeySignIn(credential: String, csrf: String): AuthReply =
        auth("mfa/login-finish.php", passkeyAnswer(credential), csrf, allowPending = false)

    /** The answer for the pending reset. */
    suspend fun resetMfaPasskey(credential: String, csrf: String): AuthReply =
        completedReset(request("password-reset/mfa-finish.php", passkeyAnswer(credential), csrf).require200())

    /** The answer that confirms it's the person; only an active step-up with method "passkey" counts. */
    suspend fun verifyPasskey(credential: String, csrf: String) {
        val reply = decode<TotpStepUpReply>(request("mfa/step-up-finish.php", passkeyAnswer(credential), csrf).require200())
        requireActiveStepUp(reply.security.status, "passkey")
    }

    /** Adds the phone's new passkey. The account's first recovery codes come only with this answer. */
    suspend fun addPasskey(label: String, credential: String, csrf: String): io.github.thiesi.chitchat.core.account.RecoveryCodes {
        val raw = request("account/mfa/register-finish.php", passkeyAnswer(credential, label), csrf)
        if (raw.status != 201) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return io.github.thiesi.chitchat.core.account.recoveryCodes(raw.body)
    }

    suspend fun renamePasskey(id: Long, label: String, csrf: String) {
        request("account/mfa/rename.php", apiJson.encodeToString(RenamePasskeyRequest(id, label)), csrf).require200()
    }

    suspend fun removePasskey(id: Long, csrf: String) {
        request("account/mfa/remove.php", apiJson.encodeToString(RemovePasskeyRequest(id)), csrf).require200()
    }

    suspend fun replaceRecoveryCodes(csrf: String): io.github.thiesi.chitchat.core.account.RecoveryCodes =
        io.github.thiesi.chitchat.core.account.recoveryCodes(request("account/mfa/recovery-regenerate.php", "{}", csrf).require200().body)
            .also { incompatibleUnless(it.values.isNotEmpty()) }

    /** Like [changePassword], the server ends every sign-in, this one included, and answers with a new one. */
    suspend fun turnOffTwoStep(csrf: String): AuthReply = auth("account/mfa/disable.php", "{}", csrf, allowPending = false)

    suspend fun registrationChallenge(): RegistrationChallenge? {
        val raw = request("registration-challenge.php")
        if (raw.status != 200) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return decode<RegistrationChallengeReply>(raw).challenge
    }

    /** `GET guest/challenge.php` (guest-access.md): like registration's, for one start. It changes nothing. */
    suspend fun guestChallenge(): RegistrationChallenge? =
        decode<RegistrationChallengeReply>(request("guest/challenge.php").require200()).challenge

    /** One `guest/start.php` POST, never resent. Only a 201 with a guest user is a visit. */
    suspend fun startVisit(nonce: String?, solution: String?, acceptedRulesVersion: Int?, csrf: String): AuthReply {
        val raw = request("guest/start.php", apiJson.encodeToString(GuestStartRequest(nonce, solution, acceptedRulesVersion)), csrf)
        val reply = decode<AuthReply>(raw)
        requireValidCsrf(reply.csrfToken)
        if (raw.status != 201 || reply.mfaRequired || reply.user?.guest != true) throw ApiFailure(FailureKind.INCOMPATIBLE)
        requireValidUser(reply.user)
        reply.rules = io.github.thiesi.chitchat.core.policies.userRulesStatus(raw.body)
        reply.visitEnds = io.github.thiesi.chitchat.core.session.guestVisitEnd(raw.body)
        return reply
    }

    /**
     * `POST account/close.php` (account.md "Account closure"): one CSRF POST, never resent. A 200 is a confirmed closure only
     * with `closure.state == "closure_pending"` and a readable `finalizes_at`; anything else may have committed and is
     * thrown as INCOMPATIBLE, which callers treat as Unknown. The server destroys the session on success.
     */
    suspend fun closeAccount(csrf: String): String {
        val request = buildRequest("account/close.php", "{}", csrf).newBuilder().tag(ClosureCall::class.java, ClosureCall).build()
        val raw = execute(client.newCall(request)).require200()
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return io.github.thiesi.chitchat.core.account.closureDeadline(raw.body) ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    /**
     * `GET password-reset/challenge.php` (password-recovery.md): the documented discovery of self-service reset (a 404
     * means an older server) and the single-use, session-bound challenge an attempt needs. [ResetChallenge.serverDate] is
     * the response's `Date` header, the server time just before the attempt (O4b: compared with `created_at` later).
     */
    suspend fun passwordResetChallenge(): ResetChallenge {
        val raw = request("password-reset/challenge.php").require200()
        val challenge = decode<RegistrationChallengeReply>(raw).challenge ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
        return ResetChallenge(challenge, raw.date)
    }

    /** One reset POST; never resent. 200 completes (signed in, a replacement key), 202 needs MFA. */
    suspend fun resetPassword(username: String, recoveryKey: String, newPassword: String, nonce: String, solution: String,
        csrf: String): ResetReply {
        val raw = request("password-reset.php", apiJson.encodeToString(PasswordResetRequest(username, recoveryKey, newPassword,
            nonce, solution)), csrf)
        return when (raw.status) {
            200 -> ResetReply.Complete(completedReset(raw))
            202 -> {
                val pending = decode<PendingResetReply>(raw)
                if (pending.status != "pending_mfa" || !pending.mfaRequired) throw ApiFailure(FailureKind.INCOMPATIBLE)
                requireValidCsrf(pending.csrfToken)
                ResetReply.PendingMfa(pending.csrfToken, pending.methods, pending.expiresAt)
            }
            else -> throw ApiFailure(FailureKind.INCOMPATIBLE)
        }
    }

    /** The pending reset's `mfa-recovery.php` (field `code`, unlike sign-in's `recovery_code`). Never resent. */
    suspend fun resetMfaRecovery(code: String, csrf: String): AuthReply =
        completedReset(request("password-reset/mfa-recovery.php", apiJson.encodeToString(ResetCodeRequest(code)), csrf).require200())

    /** #436: the pending reset's authenticator code (`mfa-totp.php`, field `code`). Never resent. */
    suspend fun resetMfaTotp(code: String, csrf: String): AuthReply =
        completedReset(request("password-reset/mfa-totp.php", apiJson.encodeToString(TotpRequest(code)), csrf).require200())

    /** `cancel.php`: only an acknowledged `cancelled` means nothing changed. Returns the new CSRF token. */
    suspend fun cancelReset(csrf: String): String {
        val reply = decode<ResetCancelReply>(request("password-reset/cancel.php", "{}", csrf).require200())
        if (reply.status != "cancelled") throw ApiFailure(FailureKind.INCOMPATIBLE)
        requireValidCsrf(reply.csrfToken)
        return reply.csrfToken
    }

    /** A completed reset: signed in like a sign-in, with the replacement key (if any) attached like registration's. */
    private suspend fun completedReset(raw: RawReply): AuthReply {
        val reply = decode<AuthReply>(raw)
        reply.rules = io.github.thiesi.chitchat.core.policies.userRulesStatus(raw.body)
        reply.recoveryKeyStatus = io.github.thiesi.chitchat.core.account.userRecoveryKeyStatus(raw.body)
        reply.registrationRecoveryKey = io.github.thiesi.chitchat.core.account.registrationRecoveryKey(raw.body)
        reply.requiredUsername = io.github.thiesi.chitchat.core.account.requiredUsername(raw.body)
        requireValidCsrf(reply.csrfToken)
        if (raw.status != 200 || reply.mfaRequired || reply.user == null || reply.user.guest) throw ApiFailure(FailureKind.INCOMPATIBLE)
        requireValidUser(reply.user)
        return reply
    }

    suspend fun register(username: String, password: String, birthDate: String?, nonce: String?, solution: String?, csrf: String,
        acceptedRulesVersion: Int? = null): AuthReply =
        auth("register.php", apiJson.encodeToString(RegistrationRequest(username, password, birthDate, "", nonce, solution, acceptedRulesVersion)),
            csrf, successStatus = 201, allowPending = false)

    // Signing in with another service (native-auth.md): one POST each, never resent.
    /** Prepares the page to open in the browser. Returns the transaction and the page's address as the server sent it. */
    suspend fun startBrowser(provider: String, purpose: BrowserPurpose, challenge: String, state: String, csrf: String): BrowserStartReply {
        val reply = decode<BrowserStartReply>(request("native-auth/start.php", apiJson.encodeToString(BrowserStartRequest(
            io.github.thiesi.chitchat.BuildConfig.APPLICATION_ID, purpose.wire, provider, "S256", challenge, state)), csrf).require200())
        incompatibleUnless(reply.transaction.matches(Regex("[A-Za-z0-9_-]{16,256}")))
        return reply
    }

    /** Trades the browser's one-use code for a sign-in. */
    suspend fun finishBrowser(transaction: String, code: String, verifier: String, state: String, purpose: BrowserPurpose, csrf: String): BrowserReply {
        val restore = purpose == BrowserPurpose.RESTORE
        val raw = request("native-auth/exchange.php", apiJson.encodeToString(BrowserExchangeRequest(transaction, code, verifier, state)), csrf)
        val head = decode<BrowserExchangeHead>(raw)
        requireValidCsrf(head.csrfToken)
        incompatibleUnless(head.purpose == purpose.wire)
        if (raw.status == 202 && head.outcome == "pending_sign_up" && !restore) return BrowserReply.New(
            io.github.thiesi.chitchat.core.session.pendingSignUp(raw.body) ?: throw ApiFailure(FailureKind.INCOMPATIBLE), head.csrfToken)
        incompatibleUnless(head.outcome == if (raw.status == 202) "pending_mfa" else "completed")
        val reply = signedIn(raw)
        incompatibleUnless(!restore || if (reply.mfaRequired) reply.restorationPending && !reply.restored else reply.restored)
        return BrowserReply.Signed(reply)
    }

    suspend fun cancelBrowser(transaction: String, csrf: String) {
        request("native-auth/cancel.php", apiJson.encodeToString(BrowserCancelRequest(transaction)), csrf).require200()
    }

    suspend fun registerWithProvider(username: String, birthDate: String?, nonce: String?, solution: String?, csrf: String,
        acceptedRulesVersion: Int?): AuthReply = auth("oidc/register.php", apiJson.encodeToString(ProviderRegistrationRequest(username, birthDate,
            "", nonce, solution, acceptedRulesVersion)), csrf, successStatus = 201, allowPending = false)

    suspend fun cancelSignUp(csrf: String) { request("oidc/cancel-sign-up.php", "{}", csrf).require200() }

    /**
     * Trades the code for a connected service or a confirmation. The account stays signed in under a new session ID and
     * token, so an answer to any request sent with the old one no longer changes the jar.
     */
    suspend fun confirmBrowser(transaction: String, code: String, verifier: String, state: String, purpose: BrowserPurpose, csrf: String): AuthReply {
        val raw = request("native-auth/exchange.php", apiJson.encodeToString(BrowserExchangeRequest(transaction, code, verifier, state)), csrf,
            replacesSession = true).require200()
        val head = decode<BrowserExchangeHead>(raw)
        incompatibleUnless(head.purpose == purpose.wire && head.outcome == "completed")
        return signedIn(raw)
    }

    /** `account/identities/list.php`: the services this account signs in with. A GET. */
    suspend fun signInMethods(): io.github.thiesi.chitchat.core.account.SignInMethods =
        io.github.thiesi.chitchat.core.account.signInMethods(request("account/identities/list.php").require200().body)

    /** Disconnects a service; the server refuses the last way to sign in. */
    suspend fun disconnect(provider: String, csrf: String) {
        request("account/identities/unlink.php", apiJson.encodeToString(DisconnectRequest(provider)), csrf).require200()
    }

    /**
     * One CSRF `policies/accept.php` POST (policies.md) for [version], the version shown. Returns the new account status.
     * Refusals stay typed (`409 rules_version_outdated` included) for the caller; never retried here.
     */
    suspend fun acceptRules(version: Int, csrf: String): io.github.thiesi.chitchat.core.policies.RulesStatus {
        require(version >= 1)
        val raw = request("policies/accept.php", """{"version":$version}""", csrf).require200()
        val root = try { apiJson.parseToJsonElement(raw.body) as? kotlinx.serialization.json.JsonObject } catch (_: SerializationException) { null }
        return io.github.thiesi.chitchat.core.policies.rulesStatus(root?.get("rules")) ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    /** One `account/username.php` POST (username-change.md); returns the name the account has now. Never retried here. */
    suspend fun chooseUsername(name: String, csrf: String): SessionUser =
        decode<UsernameReply>(request("account/username.php", apiJson.encodeToString(UsernameRequest(name)), csrf).require200())
            .user.also(::requireValidUser)

    suspend fun recovery(code: String, csrf: String): AuthReply =
        auth("mfa/login-recovery.php", apiJson.encodeToString(RecoveryRequest(code)), csrf, allowPending = false)

    /** #436: the pending sign-in's or restoration's authenticator code (`mfa/login-totp.php`). One POST, never resent. */
    suspend fun totp(code: String, csrf: String): AuthReply =
        auth("mfa/login-totp.php", apiJson.encodeToString(TotpRequest(code)), csrf, allowPending = false)

    suspend fun setTypingPreference(shared: Boolean, csrf: String): Boolean =
        decode<TypingPreferenceReply>(request("account/typing.php",
            apiJson.encodeToString(TypingPreferenceRequest(shared)), csrf).require200()).shared

    suspend fun setDisplayPreferences(value: io.github.thiesi.chitchat.core.conversation.DisplayPreferences, csrf: String): io.github.thiesi.chitchat.core.conversation.DisplayPreferences {
        val saved = decode<DisplayPreferencesReply>(request("account/display-preferences.php",
            apiJson.encodeToString(DisplayPreferencesRequest(value.dateLocale, value.hourCycle)), csrf).require200()).preferences
        incompatibleUnless(saved.hourCycle in setOf(null, "h12", "h23"))
        return saved
    }

    suspend fun setIgnored(userId: Long, ignored: Boolean, csrf: String): Set<Long> {
        incompatibleUnless(userId > 0)
        val ids = decode<IgnoreReply>(request("users/ignore.php",
            apiJson.encodeToString(IgnoreRequest(userId, ignored)), csrf).require200()).ignoredUserIds
        incompatibleUnless(ids.all { it > 0 } && ids.distinct().size == ids.size)
        return ids.toSet()
    }

    suspend fun typingSignal(target: TypingTarget, csrf: String): Boolean {
        val body = when (target) {
            is TypingTarget.Room -> apiJson.encodeToString(RoomTypingRequest(target.id))
            is TypingTarget.Direct -> apiJson.encodeToString(DirectTypingRequest(target.peer))
        }
        return decode<TypingSignalReply>(request("typing.php", body, csrf).require200()).signalled
    }

    suspend fun searchMessages(search: MessageSearchRequest, viewer: Long, csrf: String): MessageSearchPage {
        if (search.limit !in 1..50 || search.offset !in 0..5000 ||
            (search.roomId != null && (search.roomId <= 0 || search.scope == MessageSearchScope.DIRECT)))
            throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        // A room the caller can't search answers 404 room_not_found, kept as that ApiFailure (#283).
        val body = MessageSearchBody(search.query, search.scope.wireValue, search.limit, search.offset, search.roomId)
        return decode<MessageSearchReply>(request("search/messages.php", apiJson.encodeToString(body), csrf)
            .require200()).page(search, viewer)
    }

    /**
     * A lookup by a name someone typed (lookups.md). Where the server offers it, the name goes in a POST body: an
     * address ends up in a web server's access log. Otherwise it's the GET form every server has. Either way it is one
     * read, with the same answer and the same rate limit, and never sent again in the other form.
     */
    private suspend fun lookup(path: String, csrf: String, body: String, query: String): RawReply =
        (if (lookupsByPost) request(path, body, csrf) else request("$path?$query")).require200()

    suspend fun roomMentionUsers(roomId: Long, prefix: String, viewer: Long, csrf: String, limit: Int = ROOM_MENTION_LIMIT): List<RoomMentionUser> {
        val normalized = normalizedRoomMentionPrefix(roomId,prefix,limit)
        val query = origin.newBuilder().addQueryParameter("room_id","$roomId")
            .addQueryParameter("search",normalized).addQueryParameter("limit","$limit").build().encodedQuery!!
        return decode<RoomMentionReply>(lookup("rooms/mentionable-users.php", csrf,
            apiJson.encodeToString(RoomPeopleLookup(roomId, normalized, limit)), query)).validUsers(viewer,limit)
    }

    /**
     * One public `policies/show.php` read (policies.md). `404 policy_document_not_found` is NotPublished; every other
     * refusal stays typed. `html` is never decoded: hosted documents carry their Markdown, external ones their URL.
     */
    suspend fun policyDocument(name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName): io.github.thiesi.chitchat.core.policies.PolicyDocument {
        val raw = try { request("policies/show.php?document=${name.wire}").require200() }
        catch (failure: ApiFailure) {
            if (failure.status == 404 && failure.code == "policy_document_not_found")
                return io.github.thiesi.chitchat.core.policies.PolicyDocument.NotPublished
            throw failure
        }
        return withContext(Dispatchers.Default) { policyDocumentReply(raw.body) }
    }

    /**
     * One CSRF `reports/message.php` POST (moderation-reports.md). Success is exactly 201; every refusal stays typed for
     * reportResult. Never retried here. Returns the case ID when the body carries one.
     */
    suspend fun reportMessage(direct: Boolean, messageId: Long, category: String, details: String?, csrf: String): Long? {
        incompatibleUnless(messageId > 0)
        val body = apiJson.encodeToString(MessageReportRequest(if (direct) "direct" else "room", messageId, category, details))
        val raw = request("reports/message.php", body, csrf)
        incompatibleUnless(raw.status == 201)
        return reportCaseId(raw.body)
    }

    /** One CSRF `reports/user.php` POST: [roomId] is the profile request's own context, or null for a global report. */
    suspend fun reportUser(userId: Long, roomId: Long?, category: String, details: String?, csrf: String): Long? {
        incompatibleUnless(userId > 0 && (roomId == null || roomId > 0))
        val body = apiJson.encodeToString(UserReportRequest(userId, category, details, roomId?.let(::UserReportContext)))
        val raw = request("reports/user.php", body, csrf)
        incompatibleUnless(raw.status == 201)
        return reportCaseId(raw.body)
    }

    /**
     * One account's picture (`avatars/show.php`, account.md): a small WebP of the server's own making, with no length or hash
     * to check it against, so it's bounded and the decoder judges it. Runs with the other pictures ([images]).
     */
    internal suspend fun profilePicture(userId: Long, ifNoneMatch: String?): io.github.thiesi.chitchat.core.media.PictureReply {
        validateProfileTarget(userId, null)
        return picture("avatars/show.php?user_id=$userId", ifNoneMatch)
    }

    private suspend fun picture(path: String, ifNoneMatch: String?): io.github.thiesi.chitchat.core.media.PictureReply {
        if (retiring) throw kotlinx.coroutines.CancellationException("Session retired")
        val call = images.newCall(Request.Builder().url(origin.resolve("api/v1/$path")!!)
            .header("Accept", "image/webp").apply { ifNoneMatch?.let { header("If-None-Match", it) } }.build())
        val reply = suspendCancellableCoroutine<io.github.thiesi.chitchat.core.media.PictureReply> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(if (e is ApiFailure) e else ApiFailure(transportKind(e)))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use(::readPicture) }
                    if (continuation.isActive) result.fold({ continuation.resume(it) }, {
                        continuation.resumeWithException(it as? ApiFailure ?: ApiFailure((it as? IOException)?.let(::transportKind) ?: FailureKind.INCOMPATIBLE))
                    })
                }
            })
        }
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return reply
    }

    private fun readPicture(response: Response): io.github.thiesi.chitchat.core.media.PictureReply {
        if (response.code == 304) return io.github.thiesi.chitchat.core.media.PictureReply.NotModified
        if (response.code == 404) return io.github.thiesi.chitchat.core.media.PictureReply.None
        if (response.code in 300..399) throw ApiFailure(FailureKind.REDIRECT, response.code)
        val source = response.body.source()
        val limit = io.github.thiesi.chitchat.core.media.ProfilePictures.MAX_BYTES
        source.request(limit + 1)
        if (source.buffer.size > limit) throw ApiFailure(FailureKind.INCOMPATIBLE, response.code)
        if (!response.isSuccessful) {
            val error = try { apiJson.decodeFromString<ErrorEnvelope>(source.buffer.readUtf8()).error } catch (_: SerializationException) { null }
            throw httpFailure(response.code, error, response.header("Retry-After"))
        }
        if (response.code != 200 || response.body.contentType()?.type != "image") throw ApiFailure(FailureKind.INCOMPATIBLE, response.code)
        return io.github.thiesi.chitchat.core.media.PictureReply.Found(source.buffer.readByteArray(), response.header("ETag"))
    }

    /** One `account/avatar/upload.php` POST of an already cropped and re-encoded [jpeg]; the picture's new version. Never resent. */
    internal suspend fun uploadProfilePicture(jpeg: ByteArray, csrf: String): Long {
        requireValidCsrf(csrf)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("avatar", "picture.jpg", jpeg.toRequestBody("image/jpeg".toMediaType())).build()
        val raw = execute(uploadTransport().newCall(Request.Builder().url(origin.resolve("api/v1/account/avatar/upload.php")!!)
            .header("Accept", "application/json").header("X-CSRF-Token", csrf).post(body).build()))
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        val saved = decode<ProfilePictureReply>(raw.require200()).avatar
        incompatibleUnless(saved.hasAvatar && saved.avatarVersion != null)
        return saved.avatarVersion!!
    }

    /** One `account/avatar/remove.php` POST for your own picture. Never resent. */
    internal suspend fun removeProfilePicture(csrf: String, userId: Long? = null) {
        val body = if (userId == null) "{}" else apiJson.encodeToString(UserRequest(userId))
        incompatibleUnless(decode<PictureRemovedReply>(request("account/avatar/remove.php", body, csrf).require200()).status == "removed")
    }

    // Moderating in place (admin.md, guest-access.md, username-change.md): each is one CSRF POST, never resent, and every
    // refusal stays typed. The server takes the moment something ends, so it's counted from its own clock: a phone whose
    // clock is wrong must not mute someone for a year.
    @Volatile private var serverAhead = 0L
    private fun ends(span: io.github.thiesi.chitchat.core.moderation.ModerationSpan): String? = span.seconds?.let {
        java.time.Instant.ofEpochMilli(System.currentTimeMillis() + serverAhead).plusSeconds(it).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString() }

    suspend fun mute(userId: Long, roomId: Long?, span: io.github.thiesi.chitchat.core.moderation.ModerationSpan, reason: String, announce: Boolean, csrf: String) {
        val reply = decode<MuteReply>(request("moderation/mute.php",
            apiJson.encodeToString(MuteRequest(userId, roomId, ends(span), reason, announce)), csrf).require200())
        incompatibleUnless(reply.mute.id > 0 && reply.mute.roomId == roomId)
    }
    suspend fun unmute(muteId: Long, csrf: String) = confirmed("moderation/unmute.php", apiJson.encodeToString(UnmuteRequest(muteId)), csrf, "unmuted")
    suspend fun ban(userId: Long, roomId: Long?, span: io.github.thiesi.chitchat.core.moderation.ModerationSpan, reason: String, announce: Boolean, csrf: String) =
        confirmed("admin/ban.php", apiJson.encodeToString(BanRequest(userId, ends(span), reason, roomId, announce && roomId != null)), csrf, "banned")
    suspend fun unban(userId: Long, csrf: String) = confirmed("admin/unban.php", apiJson.encodeToString(TargetUserRequest(userId)), csrf, "unbanned")
    suspend fun signOutPerson(userId: Long, csrf: String) = confirmed("admin/kick.php", apiJson.encodeToString(TargetUserRequest(userId)), csrf, "kicked")
    suspend fun requireNewUsername(userId: Long, reason: String, csrf: String) {
        incompatibleUnless(decode<NewNameReply>(request("moderation/require-username-change.php",
            apiJson.encodeToString(NewNameRequest(userId, reason)), csrf).require200()).user.id == userId)
    }
    suspend fun endGuestVisit(userId: Long, csrf: String) = confirmed("moderation/guest-end.php", apiJson.encodeToString(UserRequest(userId)), csrf, "ended")
    suspend fun blockGuestConnection(userId: Long, seconds: Long, reason: String, csrf: String) =
        confirmed("moderation/guest-block.php", apiJson.encodeToString(GuestBlockRequest(userId, seconds, reason)), csrf, "blocked")
    private suspend fun confirmed(path: String, body: String, csrf: String, expected: String) {
        if (decode<RoomStatusReply>(request(path, body, csrf).require200()).status != expected) throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    // Reports (moderation-reports.md). One report can hold as many copies of a message as there were reporters.
    suspend fun reportCases(filter: io.github.thiesi.chitchat.core.moderation.CaseFilter, before: Long?, limit: Int): io.github.thiesi.chitchat.core.moderation.CasePage {
        val path = "moderation/cases.php?status=${filter.status?.wire ?: "all"}&limit=$limit" + (before?.let { "&before_id=$it" } ?: "") +
            (filter.people?.let { "&subject_kind=" + if (it) "user" else "message" } ?: "") + (filter.personId?.let { "&subject_user_id=$it" } ?: "")
        val page = decode<CasesReply>(request(path).require200()).domain(before)
        // An older server ignores the person and answers with everyone's reports, which must never pass as theirs.
        incompatibleUnless(filter.personId == null || page.counts != null && page.cases.all { it.person.id == filter.personId })
        return page
    }
    suspend fun reportCase(id: Long): io.github.thiesi.chitchat.core.moderation.ReportCaseDetail =
        caseReply(id, request("moderation/case.php?case_id=$id", maxBytes = BULK_MESSAGE_MAX_BYTES))
    suspend fun reportedPicture(id: Long): ByteArray? = when (val reply = picture("moderation/case-avatar.php?case_id=$id", null)) {
        is io.github.thiesi.chitchat.core.media.PictureReply.Found -> reply.bytes
        else -> null
    }
    suspend fun claimReport(id: Long, claim: Boolean, csrf: String): io.github.thiesi.chitchat.core.moderation.ReportCaseDetail =
        caseReply(id, request("moderation/claim.php", apiJson.encodeToString(ClaimRequest(id, claim)), csrf, maxBytes = BULK_MESSAGE_MAX_BYTES))
    suspend fun closeReport(id: Long, outcome: io.github.thiesi.chitchat.core.moderation.CaseOutcome, note: String?, csrf: String): io.github.thiesi.chitchat.core.moderation.ReportCaseDetail =
        caseReply(id, request("moderation/resolve.php", apiJson.encodeToString(CloseCaseRequest(id, outcome.status.wire, outcome.wire, note)), csrf,
            maxBytes = BULK_MESSAGE_MAX_BYTES))
    private suspend fun caseReply(id: Long, raw: RawReply): io.github.thiesi.chitchat.core.moderation.ReportCaseDetail {
        raw.require200()
        return caseDetail(decode<CaseSummaryReply>(raw).case, decode<CaseExtrasReply>(raw).case, id)
    }

    // Administration (admin.md). The search word goes only into this one request, never anywhere else.
    suspend fun directory(query: io.github.thiesi.chitchat.core.admin.PeopleQuery, after: String?, csrf: String): io.github.thiesi.chitchat.core.admin.PeoplePage {
        require(io.github.thiesi.chitchat.core.admin.isUsernamePart(query.search) && (after == null || CURSOR.matches(after)))
        val address = "limit=50&sort=${query.sort.wire}" + (if (query.search.isEmpty()) "" else "&search=${query.search}") +
            (query.filter.wire?.let { "&filter=$it" } ?: "") + (after?.let { "&cursor=$it" } ?: "")
        return decode<DirectoryReply>(lookup("admin/users.php", csrf, apiJson.encodeToString(DirectoryLookup(50, query.sort.wire,
            query.search.ifEmpty { null }, query.filter.wire, after)), address)).domain()
    }
    suspend fun serverStatus(): io.github.thiesi.chitchat.core.admin.ServerStatus = decode<StatusReply>(request("admin/system-status.php").require200()).status.domain()
    suspend fun lockdown(): io.github.thiesi.chitchat.core.admin.Lockdown =
        decode<LockdownReply>(request("admin/settings/lockdown/get.php").require200()).lockdown.domain()
    suspend fun setLockdown(on: Boolean, message: String?, signOutOthers: Boolean, csrf: String): io.github.thiesi.chitchat.core.admin.Lockdown {
        val now = decode<LockdownReply>(request("admin/settings/lockdown/update.php",
            apiJson.encodeToString(LockdownRequest(on, message, signOutOthers)), csrf).require200()).lockdown.domain()
        incompatibleUnless(now.on == on)
        return now
    }

    suspend fun profile(userId: Long, roomId: Long?): ProfileSnapshot {
        validateProfileTarget(userId, roomId)
        val path = "users/profile.php?user_id=$userId" + (roomId?.let { "&room_id=$it" } ?: "")
        return decode<ProfileReply>(request(path).require200()).snapshot(userId, roomId)
    }

    suspend fun pushSettings(): io.github.thiesi.chitchat.core.push.PushSettings =
        decode<io.github.thiesi.chitchat.core.push.PushSettingsReply>(request("push/preferences.php").require200()).domain()
    /** [body] is the complete choice set from pushPreferencesBody, including the quiet-hours triplet. */
    suspend fun updatePushPreferences(body: String, csrf: String): io.github.thiesi.chitchat.core.push.PushPreferences =
        decode<io.github.thiesi.chitchat.core.push.PushPreferencesReply>(request("push/update-preferences.php", body, csrf)
            .require200()).preferences.domain()
    /** One subscribe POST, never replayed: an unknown outcome is reconciled by the device list (GET). */
    suspend fun subscribePush(body: String, csrf: String): io.github.thiesi.chitchat.core.push.PushRegistration =
        decode<io.github.thiesi.chitchat.core.push.PushSubscribeReply>(request("push/subscribe.php", body, csrf).require200()).domain()
    suspend fun revokePushDevice(id: Long, csrf: String): List<io.github.thiesi.chitchat.core.push.PushDevice> =
        decode<io.github.thiesi.chitchat.core.push.PushDevicesReply>(request("push/revoke-device.php",
            "{\"id\":$id}", csrf).require200()).domain()

    suspend fun notifications(beforeId: Long?, limit: Int): NotificationPage {
        if (beforeId != null && beforeId <= 0 || limit !in 1..100)
            throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val path = "account/notifications/list.php?limit=$limit" + (beforeId?.let { "&before_id=$it" } ?: "")
        return decode<NotificationListReply>(request(path).require200()).page(beforeId, limit)
    }
    suspend fun readNotifications(ids: List<Long>, csrf: String): NotificationReadResult {
        if (ids.size > 100 || ids.any { it <= 0 }) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        return decode<NotificationReadReply>(request("account/notifications/read.php",
            apiJson.encodeToString(NotificationReadIds(ids)), csrf).require200()).result(ids.distinct().size)
    }
    suspend fun readAllNotifications(csrf: String): NotificationReadResult =
        decode<NotificationReadReply>(request("account/notifications/read.php",
            apiJson.encodeToString(NotificationReadAll(true)), csrf).require200()).result()

    suspend fun verificationMethods(): VerificationMethods {
        val mfa = decode<MfaStatusReply>(request("account/mfa/status.php").require200()).mfa
        if (mfa.remaining !in 0..100) throw ApiFailure(FailureKind.INCOMPATIBLE)
        // Do not guess that an external-identity account has a usable password.
        val raw = request("account/identities/list.php").require200()
        val identities = decode<IdentityMethodsReply>(raw)
        // A list this app can't read takes the browser away, never the password.
        val connected = try { io.github.thiesi.chitchat.core.account.signInMethods(raw.body).connected } catch (_: ApiFailure) { emptyList() }
        return VerificationMethods(mfa.enabled, identities.hasPassword, mfa.remaining, totpUsable = mfa.enabled && mfa.totpUsable,
            providers = if (mfa.enabled) emptyList() else connected.map { it.provider }, passkeyUsable = mfa.enabled && mfa.passkeyUsable)
    }

    suspend fun verifyPassword(password: String, csrf: String) {
        val reply = decode<PasswordStepUpReply>(request("step-up.php",
            apiJson.encodeToString(StepUpPasswordRequest(password)), csrf).require200())
        requireActiveStepUp(reply.status, "password")
    }

    suspend fun verifyRecovery(code: String, csrf: String): Int {
        val reply = decode<RecoveryStepUpReply>(request("mfa/step-up-recovery.php",
            apiJson.encodeToString(RecoveryRequest(code)), csrf).require200())
        requireActiveStepUp(reply.security.status, "recovery_code")
        if (reply.remaining !in 0..100) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return reply.remaining
    }

    /** #436: one `mfa/step-up-totp.php` POST, never resent; only an active step-up with method "totp" counts. */
    suspend fun verifyTotp(code: String, csrf: String) {
        val reply = decode<TotpStepUpReply>(request("mfa/step-up-totp.php",
            apiJson.encodeToString(TotpRequest(code)), csrf).require200())
        requireActiveStepUp(reply.security.status, "totp")
    }

    /**
     * One CSRF `account/recovery-key.php` POST (password-recovery.md): it generates the first key or replaces the
     * current one, and the previous key stops working immediately. Refusals stay typed for `withStepUp`; never retried.
     */
    suspend fun createRecoveryKey(csrf: String): io.github.thiesi.chitchat.core.account.CreatedRecoveryKey {
        val raw = request("account/recovery-key.php", "{}", csrf).require200()
        val root = try { apiJson.parseToJsonElement(raw.body) as? JsonObject } catch (_: SerializationException) { null }
        return io.github.thiesi.chitchat.core.account.createdRecoveryKey(root)
    }

    suspend fun personalExport(csrf: String, userId: Long): PersonalExport {
        val raw = request("account/export.php", "{}", csrf, export = true).require200()
        return withContext(Dispatchers.Default) {
            val reply = decode<ExportReply>(raw)
            val format = reply.export["format"] as? JsonObject
            val version = format?.get("version") as? JsonPrimitive
            val account = reply.export["account"] as? JsonObject
            val id = account?.get("id") as? JsonPrimitive
            if (!reply.filename.matches(Regex("[A-Za-z0-9._-]{1,200}\\.json")) ||
                (format?.get("name") as? JsonPrimitive)?.content != "chitchat-personal-data-export" ||
                version == null || version.isString || version.intOrNull != 1 ||
                id == null || id.isString || id.longOrNull != userId) throw ApiFailure(FailureKind.INCOMPATIBLE)
            // Export only the documented object, not the transport envelope. No disk cache.
            PersonalExport(reply.export.toString().encodeToByteArray())
        }
    }

    suspend fun rooms(): List<RoomInfo> {
        val rooms = decode<RoomsReply>(request("rooms/list.php").require200()).rooms
        rooms.forEach { requireValidRoom(it) }
        if (rooms.map { it.id }.toSet().size != rooms.size) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return rooms
    }

    suspend fun room(roomId: Long): RoomInfo {
        require(roomId > 0)
        return decode<RoomReply>(request("rooms/detail.php?room_id=$roomId").require200()).room
            .also { requireValidRoom(it, roomId) }
    }

    suspend fun joinRoom(roomId: Long, csrf: String): RoomInfo {
        require(roomId > 0)
        return decode<RoomReply>(request("rooms/join.php", apiJson.encodeToString(RoomIdRequest(roomId)), csrf).require200()).room
            .also { requireValidRoom(it, roomId); if (!it.isMember) throw ApiFailure(FailureKind.INCOMPATIBLE) }
    }

    /** Room ownership transfer facts (#302): one GET, subset decoded, never cached. */
    suspend fun roomTransferSnapshot(roomId: Long): io.github.thiesi.chitchat.core.rooms.RoomTransferSnapshot {
        require(roomId > 0)
        return decode<TransferSnapshotReply>(request("admin/rooms/snapshot.php?room_id=$roomId").require200()).transferSnapshot(roomId)
    }

    /** One CSRF POST (#273), never replayed. `403 step_up_required` and every refusal stay typed ApiFailures. */
    suspend fun transferRoomOwnership(roomId: Long, targetUserId: Long, csrf: String): RoomInfo {
        require(roomId > 0 && targetUserId > 0)
        return decode<RoomReply>(request("rooms/transfer-ownership.php",
            apiJson.encodeToString(TransferOwnershipRequest(roomId, targetUserId)), csrf).require200()).room
            .also { requireValidRoom(it, roomId) }
    }

    /** What the people who look after a room see: one GET. It can name every member, so it may be large. */
    suspend fun roomSnapshot(roomId: Long): io.github.thiesi.chitchat.core.rooms.RoomSnapshot {
        require(roomId > 0)
        return decode<SnapshotReply>(request("admin/rooms/snapshot.php?room_id=$roomId", maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).snapshot(roomId)
    }

    /** The whole editable state in one CSRF POST, never replayed. */
    suspend fun updateRoom(roomId: Long, settings: io.github.thiesi.chitchat.core.rooms.RoomSettings, csrf: String): RoomInfo {
        require(roomId > 0)
        settings.problem()?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        val value = settings.normalized()
        return decode<RoomReply>(request("rooms/update.php", apiJson.encodeToString(UpdateRoomRequest(roomId, value.name, value.infoLine,
            value.visibility, value.minimumAge, value.inactivityTimeoutSeconds, value.guestAccess)), csrf).require200()).room
            .also { requireValidRoom(it, roomId) }
    }

    suspend fun setRoomRole(roomId: Long, userId: Long, role: String, csrf: String) =
        roomChange("rooms/role.php", apiJson.encodeToString(RoomRoleRequest(roomId, userId, role)), csrf, "role_updated", roomId, userId)

    suspend fun removeRoomMember(roomId: Long, userId: Long, announce: Boolean, csrf: String) =
        roomChange("admin/rooms/remove-member.php", apiJson.encodeToString(RemoveMemberRequest(roomId, userId, announce)), csrf, "member_removed", roomId, userId)

    suspend fun inviteToRoom(roomId: Long, userId: Long, csrf: String) =
        roomChange("rooms/invite.php", apiJson.encodeToString(RoomPersonRequest(roomId, userId)), csrf, "invited", roomId, userId)

    suspend fun withdrawRoomInvitation(roomId: Long, userId: Long, csrf: String) =
        roomChange("admin/rooms/revoke-invitation.php", apiJson.encodeToString(RoomPersonRequest(roomId, userId)), csrf, "invitation_revoked", roomId, userId)

    private suspend fun roomChange(path: String, body: String, csrf: String, expected: String, roomId: Long, userId: Long) {
        require(roomId > 0 && userId > 0)
        if (decode<RoomStatusReply>(request(path, body, csrf).require200()).status != expected) throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    suspend fun roomCandidates(roomId: Long, name: String, csrf: String): List<io.github.thiesi.chitchat.core.rooms.RoomCandidate> {
        require(roomId > 0 && io.github.thiesi.chitchat.core.rooms.validRoomPersonSearch(name)) // Only characters that need no escaping.
        return decode<CandidatesReply>(lookup("admin/rooms/search-users.php", csrf,
            apiJson.encodeToString(RoomPeopleLookup(roomId, name, ROOM_CANDIDATES)), "room_id=$roomId&search=$name&limit=$ROOM_CANDIDATES")).candidates()
    }

    suspend fun leaveRoom(roomId: Long, csrf: String) {
        require(roomId > 0)
        val reply = decode<RoomLeftReply>(request("rooms/leave.php", apiJson.encodeToString(RoomIdRequest(roomId)), csrf).require200())
        if (reply.status != "left") throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    suspend fun createRoom(input: CreateRoom, csrf: String, userId: Long): RoomInfo {
        validateRoomCreation(input)?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        val raw = request("rooms/create.php", apiJson.encodeToString(input.normalized()), csrf)
        if (raw.status != 201) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return decode<RoomReply>(raw).room.also {
            requireValidRoom(it)
            if (it.memberRole != "owner" || it.createdBy != userId) throw ApiFailure(FailureKind.INCOMPATIBLE)
        }
    }

    suspend fun roomHistory(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
        require(roomId > 0 && (beforeId == null || beforeId > 0) && limit in 1..100)
        val path = "rooms/messages.php?room_id=$roomId&limit=$limit" + (beforeId?.let { "&before_id=$it" } ?: "")
        val messages = decode<MessagesReply>(request(path, maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).messages
        incompatibleUnless(messages.size <= limit && messages.zipWithNext().all { (a, b) -> a.id < b.id })
        messages.forEach { requireValidMessage(it, roomId); incompatibleUnless(beforeId == null || it.id < beforeId) }
        if (messages.isEmpty()) return MessagePage(emptyList(), null, false)
        // Current bodies/edit/deletion metadata, including retention races, not a cached text match.
        val ids = messages.map { it.id }.toSet()
        val metadata = decode<MutationsReply>(request("rooms/message-mutations.php?room_id=$roomId&message_ids=${ids.joinToString(",")}", maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).messages
        incompatibleUnless(metadata.map { it.id }.distinct().size == metadata.size && metadata.all { it.id in ids })
        val byId = metadata.associateBy { it.id }
        return MessagePage(messages.mapNotNull { message -> byId[message.id]?.let { applyMutation(message, it) } },
            messages.first().id, messages.size == limit)
    }

    suspend fun roomPings(roomId: Long, viewerId: Long): List<RoomPing> {
        require(roomId > 0)
        val pings = decode<PingsReply>(request("rooms/pings.php?room_id=$roomId").require200()).pings
        incompatibleUnless(pings.size <= 100 && pings.zipWithNext().all { (a, b) -> a.id < b.id })
        pings.forEach { requireValidPing(it, roomId, viewerId) }
        return pings
    }

    suspend fun sendRoomMessage(roomId: Long, body: String, csrf: String, viewerId: Long, replyId: Long? = null): SendResult {
        require(roomId > 0)
        require(replyId == null || replyId > 0)
        validateMessageBody(body)?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        val raw = request("rooms/send.php", apiJson.encodeToString(SendRequest(roomId, body, replyId)), csrf)
        incompatibleUnless(raw.status == 201)
        val reply = decode<SendReply>(raw)
        incompatibleUnless((reply.message == null) != (reply.ping == null))
        val isPing = isPrivatePingCommand(body)
        return if (reply.message != null) {
            requireValidMessage(reply.message, roomId)
            incompatibleUnless(!isPing && reply.message.senderId == viewerId && !reply.message.deleted)
            incompatibleUnless(reply.message.replyTo?.messageId == replyId)
            SendResult.Message(reply.message)
        } else {
            val ping = checkNotNull(reply.ping)
            requireValidPing(ping, roomId, viewerId)
            incompatibleUnless(isPing && ping.sender.id == viewerId)
            SendResult.Ping(ping)
        }
    }

    suspend fun editRoomMessage(original: RoomMessage, body: String, csrf: String, viewer: Long): RoomMessage {
        requireOwnRoomMessage(original, viewer)
        validateEditedBody(body)?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        val mutation = decode<RoomMutationReply>(request("rooms/edit-message.php",
            apiJson.encodeToString(EditMessageRequest(original.id, body)), csrf).require200()).message
        return ownRoomMutation(original, mutation, deleting = false)
    }

    suspend fun deleteOwnRoomMessage(original: RoomMessage, csrf: String, viewer: Long): RoomMessage {
        requireOwnRoomMessage(original, viewer)
        val mutation = decode<RoomMutationReply>(request("rooms/delete-own-message.php",
            apiJson.encodeToString(DeleteMessageRequest(original.id)), csrf).require200()).message
        return ownRoomMutation(original, mutation, deleting = true)
    }

    /** Someone else's message, as a moderator (`rooms/delete-message.php`). What's left of it here is what the server keeps showing. */
    suspend fun removeRoomMessage(original: RoomMessage, reason: String, csrf: String, viewer: Long): RoomMessage {
        require(original.id > 0 && original.roomId > 0 && !original.deleted && original.senderId != viewer && original.type != "system")
        removeRoomMessage(original.id, reason, csrf)
        return RoomMessage(original.id, original.roomId, original.senderId, original.username, original.type, null, true, original.createdAt,
            reactions = original.reactions, editedAt = original.editedAt, deletionKind = "moderator", authorActions = AuthorMessageActions(false, false))
    }
    suspend fun removeRoomMessage(messageId: Long, reason: String, csrf: String) {
        require(messageId > 0)
        if (io.github.thiesi.chitchat.core.moderation.moderationReasonTooLong(reason)) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val reply = decode<RemoveMessageReply>(request("rooms/delete-message.php", apiJson.encodeToString(RemoveMessageRequest(messageId, reason.phpTrim())), csrf).require200())
        incompatibleUnless(reply.status == "deleted")
    }
    /** What this account may still do to one reported message. A message the server no longer lists is gone. */
    suspend fun reportedMessage(roomId: Long, messageId: Long): io.github.thiesi.chitchat.core.moderation.ReportedMessageState {
        require(roomId > 0 && messageId > 0)
        val found = decode<MutationsReply>(request("rooms/message-mutations.php?room_id=$roomId&message_ids=$messageId", maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).messages
        incompatibleUnless(found.size <= 1 && found.all { it.id == messageId })
        val message = found.singleOrNull()
        return when {
            message == null || message.deleted -> io.github.thiesi.chitchat.core.moderation.ReportedMessageState.GONE
            message.canModerate == true -> io.github.thiesi.chitchat.core.moderation.ReportedMessageState.REMOVABLE
            else -> io.github.thiesi.chitchat.core.moderation.ReportedMessageState.THERE
        }
    }

    private fun ownRoomMutation(original: RoomMessage, mutation: MessageMutation, deleting: Boolean): RoomMessage {
        incompatibleUnless(mutation.id == original.id && mutation.type == original.type &&
            mutation.canEdit != null && mutation.canDelete != null && (!deleting || mutation.deleted) &&
            (if (mutation.deleted) mutation.deletionKind in setOf("author", "moderator") else mutation.deletionKind == null))
        return applyMutation(original, mutation)
    }

    suspend fun editDirectMessage(original: DirectMessage, body: String, csrf: String, viewer: Long): DirectMessage {
        requireOwnDirectMessage(original, viewer)
        validateEditedBody(body)?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        val mutation = decode<DirectMutationReply>(request("direct-messages/edit.php",
            apiJson.encodeToString(EditMessageRequest(original.id, body)), csrf).require200()).message
        return applyDirectMutation(original, mutation)
    }

    suspend fun deleteOwnDirectMessage(original: DirectMessage, csrf: String, viewer: Long): DirectMessage {
        requireOwnDirectMessage(original, viewer)
        val mutation = decode<DirectMutationReply>(request("direct-messages/delete.php",
            apiJson.encodeToString(DeleteMessageRequest(original.id)), csrf).require200()).message
        incompatibleUnless(mutation.deleted)
        return applyDirectMutation(original, mutation)
    }

    suspend fun setRoomReaction(original: RoomMessage, emoji: ReactionEmoji, selected: Boolean,
        csrf: String, viewerId: Long): List<MessageReaction> {
        require(viewerId > 0 && original.id > 0 && original.roomId > 0 && (!selected || !original.deleted))
        return setMessageReaction("rooms", original.id, emoji, selected, csrf, viewerId)
    }

    suspend fun setDirectReaction(original: DirectMessage, emoji: ReactionEmoji, selected: Boolean,
        csrf: String, viewerId: Long): List<MessageReaction> {
        require(viewerId > 0 && original.id > 0 && original.sender.id > 0 && original.recipient.id > 0 &&
            original.sender.id != original.recipient.id && viewerId in setOf(original.sender.id, original.recipient.id) &&
            original.outgoing == (original.sender.id == viewerId) && (!selected || !original.deleted))
        return setMessageReaction("direct-messages", original.id, emoji, selected, csrf, viewerId)
    }

    private suspend fun setMessageReaction(namespace: String, messageId: Long, emoji: ReactionEmoji,
        selected: Boolean, csrf: String, viewerId: Long): List<MessageReaction> {
        val endpoint = if (selected) "react.php" else "unreact.php"
        val reply = decode<MessageReactionReply>(request("$namespace/$endpoint",
            apiJson.encodeToString(MessageReactionRequest(messageId, emoji.value)), csrf).require200())
        return validatedReactionSummary(reply.reactions, viewerId)
    }

    suspend fun readRoom(roomId: Long, messageId: Long, csrf: String): Long {
        require(roomId > 0 && messageId > 0)
        return decode<ReadReply>(request("rooms/read.php", apiJson.encodeToString(ReadRequest(roomId, messageId)), csrf).require200())
            .messageId.also { incompatibleUnless(it >= 0) }
    }

    suspend fun presenceHeartbeat(connectionId: String, roomId: Long?, interacted: Boolean, csrf: String): PresenceStatus {
        val input = presenceHeartbeatRequest(connectionId, roomId, interacted)
        return decode<PresenceReply>(request("presence/heartbeat.php", apiJson.encodeToString(input), csrf).require200())
            .presence.also { requireValidPresenceStatus(it, roomId) }
    }

    suspend fun roomPresence(roomId: Long): List<PresenceUser> {
        require(roomId > 0)
        return decode<PresenceUsersReply>(request("rooms/presence.php?room_id=$roomId").require200())
            .users.also(::requireValidPresenceUsers)
    }

    fun events(afterId: Long): kotlinx.coroutines.flow.Flow<io.github.thiesi.chitchat.core.realtime.RealtimeSignal> {
        require(afterId >= 0)
        // Settled resume (v3.10.0 minimum, no fallback): afterId is the last frame position, unchanged on a
        // fresh runtime (0, as before).
        if (retiring) throw kotlinx.coroutines.CancellationException("Session retired")
        val request = buildRequest("events/stream.php?resume=settled").newBuilder()
            .header("Accept", "text/event-stream").header("Last-Event-ID", afterId.toString()).build()
        return sessionEventStream(client, request, { jar.invalid }) { cause, response ->
            if (response != null && !response.isSuccessful) {
                if (response.code in 300..399) ApiFailure(FailureKind.REDIRECT, response.code)
                else {
                    val source = response.body.source()
                    source.request(1_048_577)
                    if (source.buffer.size > 1_048_576) ApiFailure(FailureKind.INCOMPATIBLE)
                    else {
                        val error = try { apiJson.decodeFromString<ErrorEnvelope>(source.readUtf8()).error }
                            catch (_: SerializationException) { null }
                        httpFailure(response.code, error, response.header("Retry-After"))
                    }
                }
            } else when (cause) {
                is ApiFailure -> cause
                is IOException -> ApiFailure(transportKind(cause))
                // The pinned standard reader reports an unterminated data line at EOF as an
                // IllegalArgumentException. Treat incomplete transport as reconnectable, never
                // as a delivered/acknowledged event. No exception text/body is retained.
                is IllegalArgumentException -> ApiFailure(FailureKind.NETWORK)
                else -> ApiFailure(FailureKind.INCOMPATIBLE)
            }
        }
    }

    suspend fun directUsers(prefix: String, limit: Int, viewer: Long, csrf: String): List<MessagePerson> {
        if (!validateDirectSearch(prefix) || limit !in 1..50) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val query = origin.newBuilder().addQueryParameter("search", prefix.phpTrim()).addQueryParameter("limit", "$limit").build().encodedQuery!!
        return decode<DirectUsersReply>(lookup("direct-messages/users.php", csrf,
            apiJson.encodeToString(PeopleLookup(prefix.phpTrim(), limit)), query)).users.also { users ->
            incompatibleUnless(users.size <= limit && users.map { it.id }.distinct().size == users.size)
            users.forEach { requireDirectPerson(it); incompatibleUnless(it.id != viewer) }
        }
    }

    suspend fun directStatus(peer: Long, viewer: Long): Pair<MessagePerson, DirectRelationship> {
        requireDirectPeer(peer, viewer)
        val reply = decode<DirectStatusReply>(request("direct-messages/block-status.php?user_id=$peer").require200())
        requireDirectPerson(reply.user); incompatibleUnless(reply.user.id == peer); requireDirectRelationship(reply.relationship)
        return reply.user to reply.relationship
    }

    suspend fun directConversations(viewer: Long): List<DirectConversation> {
        val values = decode<DirectConversationsReply>(request("direct-messages/conversations.php?limit=100", maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).conversations
        incompatibleUnless(values.size <= 100 && values.map { it.user.id }.distinct().size == values.size &&
            values.zipWithNext().all { (a, b) -> a.last.id > b.last.id })
        values.forEach { value ->
            requireDirectPerson(value.user); requireDirectPeer(value.user.id, viewer)
            incompatibleUnless(value.last.id > 0 && value.unreadCount >= 0 && serverInstant(value.last.createdAt) != null &&
                value.last.senderId == (if (value.last.outgoing) viewer else value.user.id))
        }
        val (mutations, files) = directMetadata(values.map { it.last.id })
        return values.mapNotNull { value ->
            val raw = value.last
            val metadata = mutations[raw.id] ?: return@mapNotNull null // Retention race: never show an unenriched stale body.
            requireDirectMutation(metadata, raw.outgoing, if (raw.outgoing) value.user.id else viewer)
            DirectConversation(value.user, DirectPreview(raw.id, if (metadata.deleted) null else metadata.body,
                raw.createdAt, raw.outgoing, metadata.deleted, metadata.editedAt,
                if (metadata.deleted) null else files[raw.id]?.model()), value.unreadCount,
                value.peer.available, value.relationship)
        }
    }

    suspend fun directHistory(peer: Long, before: Long?, limit: Int, viewer: Long): DirectPage {
        requireDirectPeer(peer, viewer)
        require((before == null || before > 0) && limit in 1..100)
        val path = "direct-messages/history.php?user_id=$peer&limit=$limit" + (before?.let { "&before_id=$it" } ?: "")
        val raw = decode<DirectHistoryReply>(request(path, maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).messages
        incompatibleUnless(raw.size <= limit && raw.zipWithNext().all { (a, b) -> a.id < b.id })
        raw.forEach { requireDirectWire(it, viewer, peer); incompatibleUnless(before == null || it.id < before) }
        val (mutations, files) = directMetadata(raw.map { it.id })
        val messages = raw.mapNotNull { value ->
            val metadata = mutations[value.id] ?: return@mapNotNull null
            requireDirectMutation(metadata, value.outgoing, value.recipient.id)
            DirectMessage(value.id, value.sender, value.recipient, if (metadata.deleted) null else metadata.body,
                value.readAt, value.createdAt, value.outgoing, metadata.deleted, metadata.editedAt, metadata.canEdit,
                metadata.canDelete, if (metadata.deleted) null else value.replyTo,
                if (metadata.deleted) emptyList() else metadata.mentions, metadata.reactions,
                if (metadata.deleted) null else files[value.id]?.model())
        }
        return DirectPage(messages, raw.firstOrNull()?.id, raw.size == limit)
    }

    private suspend fun directMetadata(ids: List<Long>): Pair<Map<Long, DirectMutation>, Map<Long, DirectAttachment>> {
        if (ids.isEmpty()) return emptyMap<Long, DirectMutation>() to emptyMap()
        incompatibleUnless(ids.size <= 100 && ids.distinct().size == ids.size && ids.all { it > 0 })
        val query = ids.joinToString(",")
        val mutations = decode<DirectMutationsReply>(request("direct-messages/message-mutations.php?message_ids=$query", maxBytes = BULK_MESSAGE_MAX_BYTES).require200()).messages
        incompatibleUnless(mutations.size <= ids.size && mutations.map { it.id }.distinct().size == mutations.size && mutations.all { it.id in ids })
        val files = decode<DirectAttachmentsReply>(request("direct-messages/attachments/metadata.php?message_ids=$query").require200()).attachments
        incompatibleUnless(files.size <= ids.size && files.map { it.id }.distinct().size == files.size &&
            files.map { it.messageId }.distinct().size == files.size)
        files.forEach {
            incompatibleUnless(it.id > 0 && it.messageId in ids && it.sizeBytes >= 0 &&
                it.name.isNotBlank() && it.mimeType.isNotBlank() && it.sha256.matches(Regex("[a-fA-F0-9]{64}")))
            requireValidAttachmentMetadata(it.model(), direct = true)
        }
        return mutations.associateBy { it.id } to files.associateBy { it.messageId }
    }

    suspend fun directSend(peer: Long, body: String, replyId: Long?, csrf: String, viewer: Long): Long {
        requireDirectPeer(peer, viewer)
        validateDirectBody(body)?.let { throw ApiFailure(FailureKind.HTTP, 400, it) }
        require(replyId == null || replyId > 0)
        val raw = request("direct-messages/send.php", apiJson.encodeToString(DirectSendRequest(peer, body, replyId)), csrf)
        incompatibleUnless(raw.status == 201)
        val message = decode<DirectSendReply>(raw).message
        requireDirectWire(message, viewer, peer)
        incompatibleUnless(message.outgoing && message.replyTo?.messageId == replyId)
        return message.id // Do not hide a known POST acknowledgment behind a fallible enrichment GET.
    }

    suspend fun uploadRoomAttachment(room: Long, upload: AttachmentUpload, csrf: String, viewer: Long): RoomUploadReceipt {
        require(room > 0 && viewer > 0)
        val raw = multipartUpload("attachments/upload.php", "room_id", room, upload, csrf)
        incompatibleUnless(raw.status == 201)
        val message = decode<RoomUploadReply>(raw).message
        incompatibleUnless(message.id > 0 && message.roomId == room && message.senderId == viewer &&
            message.type == "attachment" && !message.deleted &&
            message.replyTo?.messageId == upload.replyId &&
            (message.replyTo == null || message.replyTo.kind == "room"))
        return RoomUploadReceipt(room, message.id)
    }

    suspend fun uploadDirectAttachment(peer: Long, upload: AttachmentUpload, csrf: String, viewer: Long): DirectUploadReceipt {
        requireDirectPeer(peer, viewer)
        val raw = multipartUpload("direct-messages/attachments/upload.php", "recipient_user_id", peer, upload, csrf)
        incompatibleUnless(raw.status == 201)
        val message = decode<DirectUploadReply>(raw).message
        incompatibleUnless(message.id > 0 && message.sender.id == viewer && message.recipient.id == peer &&
            message.outgoing && message.replyTo?.messageId == upload.replyId &&
            (message.replyTo == null || message.replyTo.kind == "direct"))
        return DirectUploadReceipt(peer, message.id)
    }

    private suspend fun multipartUpload(path: String, targetField: String, target: Long, upload: AttachmentUpload, csrf: String): RawReply {
        requireValidCsrf(csrf)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart(targetField, target.toString())
            .addFormDataPart("caption", upload.caption)
            .apply { upload.replyId?.let { addFormDataPart("reply_to_message_id", it.toString()) } }
            .addFormDataPart("file", upload.filename, upload.claimBody()).build()
        val request = Request.Builder().url(origin.resolve("api/v1/$path")!!)
            .header("Accept", "application/json").header("X-CSRF-Token", csrf).post(upload.wrapMultipart(body)).build()
        // Same runtime/jar/pool and retirement, on the files dispatcher (#434). No follow-up GET or replay.
        val call = uploadTransport().newCall(request)
        upload.bindCall(call)
        val raw = try { execute(call, upload = upload) }
        catch (failure: Throwable) {
            // #466: a failure before the call was enqueued (a runtime retired after authorization, a scope hook) gets no
            // OkHttp callback, so the exchange is finished here or the wait below would never end. Once enqueued, OkHttp
            // always calls back exactly once, even when its executor rejects the call.
            if (!call.isExecuted()) upload.transportNeverEnqueued()
            throw failure
        }
        finally {
            // Cancel requests socket shutdown; it does not synchronously stop the writer or
            // response callback. The future private byte owner must retain its charge until here.
            withContext(NonCancellable) { upload.awaitTransportStopped() }
        }
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return raw
    }

    suspend fun directRead(peer: Long, csrf: String, viewer: Long): Int {
        requireDirectPeer(peer, viewer)
        return decode<DirectReadReply>(request("direct-messages/read.php", apiJson.encodeToString(DirectPeerRequest(peer)), csrf)
            .require200()).updated.also { incompatibleUnless(it >= 0) }
    }

    suspend fun directBlock(peer: Long, blocked: Boolean, csrf: String, viewer: Long): DirectRelationship {
        requireDirectPeer(peer, viewer)
        return decode<DirectRelationshipReply>(request("direct-messages/${if (blocked) "block" else "unblock"}.php",
            apiJson.encodeToString(DirectPeerRequest(peer)), csrf).require200()).relationship.also {
            requireDirectRelationship(it); incompatibleUnless(it.blockedByMe == blocked)
        }
    }

    private suspend fun auth(path: String, body: String, csrf: String, successStatus: Int = 200, allowPending: Boolean = true): AuthReply =
        signedIn(request(path, body, csrf), successStatus, allowPending)

    private suspend fun signedIn(raw: RawReply, successStatus: Int = 200, allowPending: Boolean = true): AuthReply {
        val reply = decode<AuthReply>(raw)
        reply.rules = io.github.thiesi.chitchat.core.policies.userRulesStatus(raw.body)
        reply.recoveryKeyStatus = io.github.thiesi.chitchat.core.account.userRecoveryKeyStatus(raw.body)
        reply.registrationRecoveryKey = io.github.thiesi.chitchat.core.account.registrationRecoveryKey(raw.body)
        reply.requiredUsername = io.github.thiesi.chitchat.core.account.requiredUsername(raw.body)
        requireValidCsrf(reply.csrfToken)
        if (raw.status == 202) {
            // #436: at least one method this app can complete; b2791a0 always lists recovery_code (MfaService.php:72).
            if (!allowPending || !reply.mfaRequired || reply.user != null || reply.methods.none { it in SUPPORTED_MFA_METHODS }) {
                throw ApiFailure(FailureKind.INCOMPATIBLE)
            }
        } else {
            if (raw.status != successStatus || reply.mfaRequired || reply.user == null || reply.user.guest) {
                throw ApiFailure(FailureKind.INCOMPATIBLE)
            }
            requireValidUser(reply.user)
        }
        return reply
    }

    /** Build before retiring the jar. Only this bounded, in-memory attempt retains old credentials. */
    fun logoutRequest(csrf: String): Request = retiredRequest("logout.php", "{}", csrf)

    /** Sign-out's explicit removal of this phone's push registration, prepared like [logoutRequest]. */
    fun revokePushRequest(id: Long, csrf: String): Request {
        require(id > 0)
        return retiredRequest("push/revoke-device.php", "{\"id\":$id}", csrf)
    }

    private fun retiredRequest(path: String, body: String, csrf: String): Request = buildRequest(path, body, csrf).newBuilder()
        .header("Cookie", jar.loadForRequest(origin.resolve("api/v1/$path")!!).joinToString("; ") { "${it.name}=${it.value}" })
        .build()

    suspend fun sendLogout(request: Request) = sendRetired(request) { reply ->
        if (reply.status != 200 || decode<LogoutReply>(reply).status != "logged_out") throw ApiFailure(FailureKind.INCOMPATIBLE)
    }

    /** Best effort; any reply other than 200 is a failure the caller may ignore. Never retried. */
    suspend fun sendRevokePush(request: Request) = sendRetired(request) { reply ->
        if (reply.status != 200) throw ApiFailure(FailureKind.HTTP, reply.status)
    }

    private suspend fun sendRetired(request: Request, check: suspend (RawReply) -> Unit) {
        val oneShot = client.newBuilder().dispatcher(Dispatcher()).cookieJar(CookieJar.NO_COOKIES)
            .callTimeout(RETIRED_CALL_SECONDS, TimeUnit.SECONDS).build()
        try { check(execute(oneShot.newCall(request))) } finally {
            oneShot.dispatcher.executorService.shutdown()
            oneShot.connectionPool.evictAll()
        }
    }

    /**
     * Uploads are bounded by progress, as downloads are (#434): each write must move within 30 seconds, and the whole
     * call may take an hour (the person can cancel). The 10-second connect and 20-second read (the reply after the body)
     * are unchanged.
     */
    internal fun uploadTransport(): OkHttpClient = files.newBuilder()
        .writeTimeout(UPLOAD_WRITE_IDLE_SECONDS, TimeUnit.SECONDS).callTimeout(60, TimeUnit.MINUTES).build()

    /** Display loads on the images dispatcher (ten minutes), Save/Share/Open on the files dispatcher (an hour) (#434). */
    internal fun downloadTransport(streamed: Boolean): OkHttpClient = (if (streamed) files else images).newBuilder()
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(if (streamed) 60L else 10L, TimeUnit.MINUTES).build()

    /** A received file's reply (F1): 304 for a still-valid preview, or every byte streamed to the sink and hashed. */
    internal class DownloadReply(val notModified: Boolean, val etag: String?, val sha256: String?)

    /**
     * One authenticated GET of a received file (received files F1; attachments.md, image-previews.md). [path] is the
     * same-origin `/api/v1/` path and query the caller derived from the attachment's identity, never a server-supplied
     * absolute URL. The body is streamed to [sink] in chunks as it arrives: exactly [expectedBytes], with a matching
     * `Content-Length` (anything else is `INCOMPATIBLE`, code [LENGTH_MISMATCH]) and its SHA-256 computed on the way. A
     * failing sink is `STORAGE`. Errors keep the ordinary typed failures (410, 403/404 with their codes, a positive 429
     * wait). Never retried or replayed; cancellation cancels the call, and the sink then holds a partial file. A
     * [streamed] download (Save, Share, Open; F5) may run up to an hour overall, since large files are legitimate and the
     * person can cancel; display loads keep ten minutes. Both keep the 30-second idle read limit (TL, 2026-11-20).
     */
    internal suspend fun download(path: String, expectedBytes: Long, ifNoneMatch: String? = null,
        expectedType: String? = null, streamed: Boolean = false, sink: (ByteArray, Int) -> Unit): DownloadReply {
        require(expectedBytes > 0 && path.startsWith("/api/v1/")) { "Invalid download" }
        if (retiring) throw kotlinx.coroutines.CancellationException("Session retired")
        // Identity encoding: the length and SHA-256 checks apply to the stored bytes, so OkHttp must neither ask for
        // gzip nor decompress a reply (review, #306). A server that compresses anyway fails the checks: never shown as good.
        val request = Request.Builder().url(origin.resolve(path)!!).header("Accept", "*/*").header("Accept-Encoding", "identity")
            .apply { ifNoneMatch?.let { header("If-None-Match", it) } }.build()
        // Shares this runtime's jar and pool, and retirement cancels it; idle-bounded rather than 25 s overall.
        val call = downloadTransport(streamed).newCall(request)
        val started = requestScope()
        // OkHttp calls exactly one callback per enqueued call, including after cancel. A cancelled download returns only
        // once that callback (the producer writing into the caller's sink) has ended, so the caller never frees memory or
        // a destination while bytes may still be written into it (memory-budget contract, M5g3h; review, #306).
        val producerEnded = kotlinx.coroutines.CompletableDeferred<Unit>()
        val reply = try {
            suspendCancellableCoroutine<DownloadReply> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        try {
                            if (continuation.isActive) continuation.resumeWithException(if (e is ApiFailure) e else ApiFailure(transportKind(e)))
                        } finally { producerEnded.complete(Unit) }
                    }
                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val result = response.use { streamDownload(it, expectedBytes, expectedType, sink) }
                            if (continuation.isActive) continuation.resume(result)
                        } catch (failure: ApiFailure) {
                            if (continuation.isActive) continuation.resumeWithException(failure)
                        } catch (failure: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(ApiFailure(transportKind(failure)))
                        } catch (failure: RuntimeException) {
                            // Never leave the caller hanging on an unexpected failure (review, #306); no message is kept.
                            if (continuation.isActive) continuation.resumeWithException(ApiFailure(FailureKind.INCOMPATIBLE))
                        } finally { producerEnded.complete(Unit) }
                    }
                })
            }
        } catch (failure: ApiFailure) {
            tellRefusal(failure, started)
            throw failure
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { producerEnded.await() }
        }
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return reply
    }

    private fun streamDownload(response: Response, expectedBytes: Long, expectedType: String?, sink: (ByteArray, Int) -> Unit): DownloadReply {
        if (response.code in 300..399 && response.code != 304) throw ApiFailure(FailureKind.REDIRECT, response.code)
        if (response.code == 304) return DownloadReply(notModified = true, etag = response.header("ETag"), sha256 = null)
        if (!response.isSuccessful) {
            val source = response.body.source()
            source.request(1_048_577)
            if (source.buffer.size > 1_048_576) throw ApiFailure(FailureKind.INCOMPATIBLE)
            val error = try { apiJson.decodeFromString<ErrorEnvelope>(source.buffer.readUtf8()).error } catch (_: SerializationException) { null }
            throw httpFailure(response.code, error, response.header("Retry-After"))
        }
        if (response.code != 200 || response.header("Content-Length")?.toLongOrNull() != expectedBytes)
            throw ApiFailure(FailureKind.INCOMPATIBLE, response.code, LENGTH_MISMATCH)
        if (expectedType != null && response.body.contentType()?.let { "${it.type}/${it.subtype}" } != expectedType)
            throw ApiFailure(FailureKind.INCOMPATIBLE, response.code)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(64 * 1024)
        val input = response.body.byteStream()
        var total = 0L
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            total += read
            if (total > expectedBytes) throw ApiFailure(FailureKind.INCOMPATIBLE, response.code, LENGTH_MISMATCH)
            digest.update(chunk, 0, read)
            // Any failure of the caller's destination (an IOException, or an unchecked one from a closed stream or a
            // provider) is STORAGE, never a hang (review, #306).
            try { sink(chunk, read) } catch (failure: ApiFailure) { throw failure } catch (_: Exception) { throw ApiFailure(FailureKind.STORAGE) }
        }
        if (total != expectedBytes) throw ApiFailure(FailureKind.INCOMPATIBLE, response.code, LENGTH_MISMATCH)
        return DownloadReply(notModified = false, etag = response.header("ETag"),
            sha256 = digest.digest().joinToString("") { "%02x".format(it) })
    }

    private fun buildRequest(path: String, body: String? = null, csrf: String? = null): Request =
        Request.Builder().url(origin.resolve("api/v1/$path")!!).header("Accept", "application/json")
            .apply {
                if (body != null) {
                    requireValidCsrf(csrf.orEmpty())
                    header("X-CSRF-Token", csrf!!)
                    post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                }
            }.build()

    private suspend fun request(path: String, body: String? = null, csrf: String? = null, export: Boolean = false,
        maxBytes: Long = 1_048_576, replacesSession: Boolean = false): RawReply {
        // Shares this runtime's jar, dispatcher and pool, including cancellation on retirement.
        val transport = if (export) client.newBuilder().readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS).build() else client
        val request = buildRequest(path, body, csrf).let {
            if (replacesSession) it.newBuilder().tag(ReplacesSession::class.java, ReplacesSession).build() else it
        }
        val raw = execute(transport.newCall(request), if (export) EXPORT_MAX_BYTES else maxBytes)
        if (jar.invalid) throw ApiFailure(FailureKind.INCOMPATIBLE)
        return raw
    }

    private suspend fun execute(call: Call, maxBytes: Long = 1_048_576, upload: AttachmentUpload? = null): RawReply {
        // A retired client starts nothing new (the in-flight deletion is the only call it still carries).
        if (retiring) throw kotlinx.coroutines.CancellationException("Session retired")
        val started = requestScope()
        return try { transmit(call, maxBytes, upload) } catch (failure: ApiFailure) {
            tellRefusal(failure, started)
            throw failure
        }
    }

    private suspend fun transmit(call: Call, maxBytes: Long, upload: AttachmentUpload?): RawReply = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                try {
                    if (continuation.isActive) continuation.resumeWithException(if (e is ApiFailure) e else ApiFailure(transportKind(e)))
                } finally { upload?.transportCallbackFinished() }
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val reply = response.use {
                        if (it.code in 300..399) throw ApiFailure(FailureKind.REDIRECT, it.code)
                        val source = it.body.source()
                        val limit = if (it.isSuccessful) maxBytes else 1_048_576
                        source.request(limit + 1)
                        if (source.buffer.size > limit) throw ApiFailure(
                            if (maxBytes > 1_048_576 && it.isSuccessful) FailureKind.TOO_LARGE else FailureKind.INCOMPATIBLE)
                        val body = source.buffer.readUtf8()
                        if (!it.isSuccessful) {
                            val error = try { apiJson.decodeFromString<ErrorEnvelope>(body).error } catch (_: SerializationException) { null }
                            throw httpFailure(it.code, error, it.header("Retry-After"))
                        }
                        if (it.body.contentType()?.subtype != "json") throw ApiFailure(FailureKind.INCOMPATIBLE)
                        it.headers.getInstant("Date")?.let { at -> serverAhead = at.toEpochMilli() - System.currentTimeMillis() }
                        RawReply(it.code, body, it.header("Date"))
                    }
                    if (continuation.isActive) continuation.resume(reply)
                } catch (failure: ApiFailure) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                } catch (failure: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(ApiFailure(transportKind(failure)))
                } finally { upload?.transportCallbackFinished() }
            }
        })
    }

    private suspend inline fun <reified T> decode(raw: RawReply): T = withContext(Dispatchers.Default) {
        try { apiJson.decodeFromString<T>(raw.body) }
        catch (_: SerializationException) { throw ApiFailure(FailureKind.INCOMPATIBLE) }
    }

    /** [date] is the response's HTTP `Date` header (server time), used only where a caller needs the server's clock. */
    /** A reset challenge and the server's `Date` when it was issued; no generated string form. */
    internal class ResetChallenge(val challenge: RegistrationChallenge, val serverDate: String?)

    internal sealed interface ResetReply {
        class Complete(val auth: AuthReply) : ResetReply
        class PendingMfa(val csrf: String, val methods: List<String>, val expiresAt: String?) : ResetReply
    }

    private class RawReply(val status: Int, val body: String, val date: String? = null) {
        fun require200(): RawReply {
            if (status != 200) throw ApiFailure(FailureKind.INCOMPATIBLE)
            return this
        }
    }

    companion object {
        internal const val EXPORT_MAX_BYTES = 16L * 1024 * 1024
        /** Picture loads at once per runtime (#434). */
        internal const val IMAGE_CALLS = 3
        /** An upload's write must move within this (#434). */
        internal const val UPLOAD_WRITE_IDLE_SECONDS = 30L
        /**
         * Sign-out's logout and push removal. 5 seconds was too short for a slow mobile connection (a TLS handshake alone
         * can take that long), which left the session signed in on the server (#438). Not the ordinary 25: Back to sign-in
         * waits for the answer.
         */
        internal const val RETIRED_CALL_SECONDS = 15L
        /** A download whose length isn't the file the metadata describes (F1): never shown, saved or shared. */
        internal const val LENGTH_MISMATCH = "length_mismatch"
        // PHP escapes Unicode: 100 x 4000 supplementary characters plus full quoted bodies
        // can exceed 9 MiB. Only bounded history/preview/mutation batches use this allowance;
        // auth, other small JSON and every error response retain the 1 MiB limit.
        internal const val BULK_MESSAGE_MAX_BYTES = 16L * 1024 * 1024
    }

    @kotlinx.serialization.Serializable
    private class LogoutReply(val status: String)

    private fun httpFailure(status: Int, error: ServerError?, retryHeader: String?): ApiFailure {
        val wait = retryAfter(retryHeader) ?: error?.retryAfterSeconds
            ?.takeIf { status == 429 && it > 0 }?.coerceAtMost(86_400)
        return ApiFailure(FailureKind.HTTP, status, error?.code?.take(100),
            retryAfterSeconds = wait, maxBytes = error?.maxBytes?.takeIf { status == 413 })
    }

    private fun retryAfter(value: String?): Long? {
        if (value == null) return null
        val seconds = value.toLongOrNull() ?: try {
            (ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - System.currentTimeMillis()) / 1000
        } catch (_: Exception) { return null }
        return seconds.coerceIn(0, 86_400)
    }
}

/** Decodes a `policies/show.php` body; anything outside the documented shape is INCOMPATIBLE, never a guessed document. */
internal fun policyDocumentReply(body: String): io.github.thiesi.chitchat.core.policies.PolicyDocument {
    val document = try { apiJson.parseToJsonElement(body) } catch (_: SerializationException) { null }
        .let { (it as? kotlinx.serialization.json.JsonObject)?.get("document") as? kotlinx.serialization.json.JsonObject }
        ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
    fun text(key: String) = (document[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    return when (text("source")) {
        "hosted" -> {
            val markdown = text("markdown") ?: throw ApiFailure(FailureKind.INCOMPATIBLE)
            val lang = documentLanguage(document["lang"])
            io.github.thiesi.chitchat.core.policies.PolicyDocument.Hosted(
                markdown = markdown,
                version = (document["version"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }
                    ?.content?.toIntOrNull()?.takeIf { it >= 1 },
                updatedAt = text("updated_at")?.takeIf { it.length in 1..64 },
                changeSummary = text("change_summary"),
                lang = lang,
                translation = policyTranslation(document["translation"], lang, markdown))
        }
        "external" -> io.github.thiesi.chitchat.core.policies.PolicyDocument.External(
            io.github.thiesi.chitchat.core.policies.policyUrl(document["url"]) ?: throw ApiFailure(FailureKind.INCOMPATIBLE))
        else -> throw ApiFailure(FailureKind.INCOMPATIBLE)
    }
}

/** #435: "de" or "en"; anything else (missing on a pre-3.17 server, malformed) is unknown, never a guess. */
private fun documentLanguage(element: kotlinx.serialization.json.JsonElement?) =
    (element as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        ?.let { tag -> io.github.thiesi.chitchat.core.policies.DocumentLanguage.entries.firstOrNull { it.tag == tag } }

/**
 * #435: the optional translation, kept only as the documented shape: an object with a known `lang` other than the main
 * text's and non-blank Markdown that differs from the main text. Anything else drops only the translation. Its `html`
 * is never read.
 */
private fun policyTranslation(element: kotlinx.serialization.json.JsonElement?,
    main: io.github.thiesi.chitchat.core.policies.DocumentLanguage?, mainMarkdown: String,
): io.github.thiesi.chitchat.core.policies.PolicyTranslation? {
    val translation = element as? kotlinx.serialization.json.JsonObject ?: return null
    val lang = documentLanguage(translation["lang"])?.takeIf { it != main } ?: return null
    val markdown = (translation["markdown"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        ?.takeIf { it.isNotBlank() && it != mainMarkdown } ?: return null
    return io.github.thiesi.chitchat.core.policies.PolicyTranslation(lang, markdown)
}

/**
 * #432: TLS only with certificate evidence somewhere in the chain (causes and suppressed): OkHttp's hostname mismatch
 * (SSLPeerUnverifiedException) or the trust manager's CertificateException / CertPathValidatorException (unknown CA,
 * expired, not yet valid, path). Conscrypt keeps that exception as the cause of its SSLHandshakeException, on both its
 * engine and file-descriptor sockets. Every other SSLException, a bare SSLHandshakeException included, is a dropped
 * connection: Conscrypt reports resets on a TLS socket (a Wi-Fi to mobile handover, a tunnel) as SSLException, even
 * during the handshake. Known trade-off: a real protocol or cipher mismatch reads as unreachable, not as a certificate.
 * Route exhaustion can wrap the failure; never expose raw exception messages.
 */
internal fun transportKind(failure: IOException): FailureKind {
    val pending = java.util.ArrayDeque<Throwable>().apply { add(failure) }
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    var timeout = false
    while (pending.isNotEmpty() && seen.size < 32) {
        val current = pending.removeFirst()
        if (!seen.add(current)) continue
        if (current is javax.net.ssl.SSLPeerUnverifiedException || current is java.security.cert.CertificateException ||
            current is java.security.cert.CertPathValidatorException) return FailureKind.TLS
        if (current is InterruptedIOException) timeout = true
        current.cause?.let(pending::add)
        current.suppressed.take(32).forEach(pending::add)
    }
    return if (timeout) FailureKind.TIMEOUT else FailureKind.NETWORK
}
