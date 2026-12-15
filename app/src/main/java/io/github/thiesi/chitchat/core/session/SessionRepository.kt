package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PasswordChangedNotice
import io.github.thiesi.chitchat.core.account.SignInRenewal
import io.github.thiesi.chitchat.core.account.UsernameChoice
import io.github.thiesi.chitchat.core.account.passkeyProblem
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.AuthReply
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.network.SessionReply
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.network.SESSION_REVOKED
import io.github.thiesi.chitchat.core.network.isTotpUnavailable
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.conversation.ChatPolicy
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.direct.MessagePrivacy
import io.github.thiesi.chitchat.core.media.AttachmentPolicy
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SessionPhase { NO_SERVER, CONNECTING, ANONYMOUS, PENDING_MFA, AUTHENTICATED, GUEST, INVALIDATED, SIGNED_OUT }
enum class AuthFlow { SIGN_IN, REGISTER, RESTORE, RESET }
enum class RegistrationPreparation { IDLE, PREPARING, READY, FAILED }

/** Self-service reset support, from the documented discovery (one challenge GET per step-4a visit, O4b). */
enum class ResetSupport {
    UNKNOWN, CHECKING, SUPPORTED,
    /** The server answered 404: it has no self-service reset. */
    UNSUPPORTED,
    /** The check itself failed (#438), which says nothing about the server: Forgot password? stays and asks again. */
    UNAVAILABLE,
}

/** How a reset attempt ended without signing in; refusals with a code stay in `SessionState.error` (O4b). */
enum class ResetOutcome {
    /** The POST may have committed (connection lost after sending): the password may have changed. Never resent. */
    UNCERTAIN,
    /** `cancel.php` acknowledged: nothing changed. */
    CANCELLED,
    /** Cancel failed, was lost or found no pending reset: whether the password changed is unknown. */
    CANCEL_UNCERTAIN,
    /** The pending reset expired or became invalid: start again with the recovery key. */
    EXPIRED,
}

/** A reset challenge or proof is used within four minutes; the server expires it after five (password-recovery.md). */
private const val RESET_CHALLENGE_REUSE_MS = 4 * 60 * 1000L

/** How stale the stored "last used" time may get before an unchanged sign-in is saved again (#438). */
private const val LAST_USE_SAVE_MS = 60 * 60 * 1000L

/** How long a return from the browser waits for the app to have read its session. The code itself lasts 90 seconds. */
private const val BROWSER_SETTLE_MS = 45_000L

/**
 * A pending reset waiting for MFA: not signed in (password-recovery.md). [methods] as the server listed them.
 * [totpUnavailable] (#436): this pending reset's authenticator answered `503 totp_unavailable`, so it isn't offered again.
 */
data class PendingReset(val methods: List<String>, val expiresAt: String?, val totpUnavailable: Boolean = false,
    /** As in [PendingMfa]. */
    val passkeyOffered: Boolean = false)

/**
 * #436: a pending sign-in's or restoration's MFA methods that this app can complete (method names only, from the 202's
 * `methods`, which b2791a0 builds with the same `pendingMethods()` as the bootstrap's `mfa_pending`). Memory only, in this
 * generation's state: cleared when signed in, and gone with the state on sign-out, invalidation or a runtime change.
 * [totpUnavailable]: the authenticator answered `503 totp_unavailable` in this pending sign-in.
 * [passkeyOffered]: the server takes passkeys from the app and this phone can use them. The server names "passkey" for every
 * account, so it ends once the server says that this one has none.
 */
data class PendingMfa(val methods: Set<String>, val totpUnavailable: Boolean = false, val passkeyOffered: Boolean = false) {
    val totpOffered get() = "totp" in methods && !totpUnavailable
}

/** The reset flow's state inside the ANONYMOUS phase (TL: no new phase; a pending reset is not signed in). */
data class ResetState(
    val support: ResetSupport = ResetSupport.UNKNOWN,
    val preparation: RegistrationPreparation = RegistrationPreparation.IDLE,
    val pending: PendingReset? = null,
    val outcome: ResetOutcome? = null,
)

data class PublicSession(
    val registrationEnabled: Boolean,
    val providers: List<SignInProvider>,
    val lockdown: Lockdown,
    /** P-221: a validated https or mailto address, or null when the server has none (presence gating). */
    val accessibilityFeedback: String? = null,
    /** Installation policies (policies.md, P-176): null when the server sent none (unknown); entries null when None. */
    val policies: io.github.thiesi.chitchat.core.policies.PolicyDiscovery? = null,
    /** `guest_access`: the server offers visits without an account right now. */
    val guestVisits: Boolean = false,
    /** The server can finish a sign-in with one of its [providers] in the browser for an app (native-auth.md). */
    val browserSignIn: Boolean = false,
    /** The server takes passkeys from apps (mfa.md), and this phone can use them. */
    val passkeys: Boolean = false,
    /** The installation's own words about itself (session.md), or null for none. */
    val about: io.github.thiesi.chitchat.core.network.InstallationAbout? = null,
)

data class SessionState(
    val server: ServerAddress? = null,
    val generation: Long = 0,
    val phase: SessionPhase = SessionPhase.NO_SERVER,
    val user: SessionUser? = null,
    val public: PublicSession? = null,
    val busy: Boolean = false,
    val error: ApiFailure? = null,
    val refreshRequired: Boolean = false,
    val retryAtMillis: Long = 0,
    val storageWarning: Boolean = false,
    val logoutUnconfirmed: Boolean = false,
    val recoveryCodesRemaining: Int? = null,
    /** #436: set only in PENDING_MFA (see [PendingMfa]). */
    val pendingMfa: PendingMfa? = null,
    val authFlow: AuthFlow = AuthFlow.SIGN_IN,
    val registration: RegistrationPreparation = RegistrationPreparation.IDLE,
    val accountRestored: Boolean = false,
    val registrationMayHaveSucceeded: Boolean = false,
    /**
     * #426 B: one per Create tap that reached [SessionRepository.register] (a POST, or the local expiry with nothing sent).
     * Memory only; a new session starts at 0. The form keys a refusal's line on it: its live carrier flips one trailing
     * space per attempt, and an edit clears that attempt's line, so recomposition and rotation never count a tap twice.
     */
    val registrationAttempt: Long = 0,
    /**
     * #426 B (TL, PL): the failure [SessionRepository.register] itself published (a refused submit, or the expired local
     * proof). The form places a refusal on a field or above Create only while [error] is this same object; any failure
     * from preparing a check (form open, the fresh check after a refusal, Refresh anti-bot check) replaces [error] with
     * a new object and stays on the top line. Memory only.
     */
    val registrationRefusal: ApiFailure? = null,
    val chatPolicy: ChatPolicy? = null,
    val privacy: MessagePrivacy? = null,
    val shareTyping: Boolean? = null,
    val attachmentPolicy: AttachmentPolicy = AttachmentPolicy.Unknown,
    /**
     * `uploads_allowed` (upload-trust.md, #496): whether this member may upload attachments and a profile picture.
     * Upload controls show only while it's true. False is the server's no (a guest always): an upload is then refused
     * before any request. Null is not read yet (signed out, or a sign-in whose session hasn't loaded); nothing is
     * refused locally then, and the server's 403 stays the backstop. A `403 upload_trust_required` sets false at once
     * (fenced, like the rules refusal); the `uploads_allowed_changed` event re-reads the session. Memory only. Every
     * bootstrap sets it ([uploadsAllowed]'s rule); the default only stands for a state none has filled in yet.
     */
    val uploadsAllowed: Boolean? = true,
    /** Bootstrap Web Push discovery; like the attachment policy, never persisted and cleared on revalidation. */
    val webPush: io.github.thiesi.chitchat.core.push.WebPushDiscovery = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown,
    /** `application.name` from the last bootstrap, for copy only; null means use the host. */
    val installationName: String? = null,
    /** The last bootstrap's server is definitely older than the minimum (server-update.md); nothing new starts. */
    val updateRequired: Boolean = false,
    /** `user.rules` (policies.md, P-171): null when unknown (no user, an older server or a malformed status). */
    val rules: io.github.thiesi.chitchat.core.policies.RulesStatus? = null,
    /**
     * A write of this session was refused with `403 rules_acceptance_required` (O3b3). A definite refusal: nothing was
     * committed and nothing resends. Cleared by the next bootstrap (the server's status wins) or a confirmed accept.
     */
    val rulesRefused: Boolean = false,
    /** Counts this session's rules refusals (never reset by a bootstrap), so a new refusal reopens a dismissed dialog. */
    val rulesRefusal: Long = 0,
    /** `user.recovery_key` (password-recovery.md): Unknown when the field is missing, so every recovery-key surface hides. */
    val recoveryKey: io.github.thiesi.chitchat.core.account.RecoveryKeyStatus = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Unknown,
    /**
     * The key `register.php` returned, held in memory only until the key display confirms it (P-184). A new session
     * state (sign-out, another account) drops it. Its `toString` is redacted.
     */
    val registrationRecoveryKey: io.github.thiesi.chitchat.core.account.RecoveryKey? = null,
    /** Where [registrationRecoveryKey] came from: registration or a completed password reset (O4b). */
    val recoveryKeyOrigin: io.github.thiesi.chitchat.core.account.KeyOrigin = io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION,
    /** The password-reset flow while signed out (O4b). */
    val reset: ResetState = ResetState(),
    /**
     * An in-app account deletion's outcome (D1, TL C1/C4), fenced to its origin and account. Memory only; it survives the
     * session's end that a deletion causes, and Done clears it.
     */
    val closure: io.github.thiesi.chitchat.core.account.ClosureState? = null,
    /**
     * A key never reached the phone, and where it came from (TL, O4a and O4b). REGISTRATION: the registration reply carried
     * none, or registration was ambiguous and the person then signed in. RESET: a completed reset carried none, or a reset
     * was Unknown and the next sign-in to that username found the key created at or after that attempt's server time.
     * With `recoveryKey` exists = true, the app shows "didn't reach this phone".
     */
    val recoveryKeyUndelivered: io.github.thiesi.chitchat.core.account.KeyOrigin? = null,
    /** `application.version` as reported, for the update state's details line and note; null is unknown. */
    val reportedVersion: String? = null,
    /**
     * Counts successful bootstraps (fresh session and policy) in this generation; a new generation starts at 0.
     * Read only by Send when back online, which needs a revalidation strictly newer than its reconnect.
     */
    val bootstrapSequence: Long = 0,
    /**
     * #323b: each [RateBudget]'s known server wait, for display only (the gate itself reads the runtime's own map under
     * the lock). Memory only, written under the same lock, and gone with the state on any runtime replacement. Read it
     * through [rateWaitMillis], which also fences it to this generation and account.
     */
    val rateWaits: Map<RateBudget, RateWait> = emptyMap(),
    /** `user.username_change`: a moderator requires a new username before the next write; null when nothing's required. */
    val requiredUsername: io.github.thiesi.chitchat.core.account.RequiredUsername? = null,
    /** Counts `403 username_change_required` refusals in this sign-in, so each refused write opens the chooser once. */
    val usernameRefusal: Long = 0,
    /** `capabilities.signed_in_sessions`: the server can list where the account is signed in. */
    val signInPlacesOffered: Boolean = false,
    /** `capabilities.totp`: the server can set up an authenticator app for this account. */
    val authenticatorOffered: Boolean = false,
    /**
     * A password change whose answer was lost: the new password may already be the right one. Memory only. It outlives the
     * ended session, so the sign-in form can say so, and ends with the next sign-in or a session read that still finds
     * the old sign-in.
     */
    val passwordUnconfirmed: Boolean = false,
    /** The password was just changed; this is the fresh sign-in it gave. Memory only, until dismissed. */
    val passwordChanged: io.github.thiesi.chitchat.core.account.PasswordChangedNotice? = null,
    /** How the last "Start visit" went while signed out (guests.md). */
    val guestStart: GuestStart = GuestStart.IDLE,
    /** The latest end of this visit; set only in GUEST, and null when the server's time can't be read. */
    val visitEnds: java.time.Instant? = null,
    /** A visit that ended by itself, until the next connection. Never why: the app can't know. */
    val endedVisit: EndedVisit? = null,
    /** A sign-in with another service, waiting for the person's browser. */
    val browser: BrowserSignIn? = null,
    /** That service confirmed someone new: an account is made once they have chosen a username. */
    val pendingSignUp: SignInProvider? = null,
    /** The browser came back for an attempt this app no longer knows, because Android had closed the app meanwhile. */
    val browserInterrupted: Boolean = false,
) {
    /** A member or a guest. Anything a guest may not do checks `user.guest` or AUTHENTICATED itself. */
    val signedIn get() = phase == SessionPhase.AUTHENTICATED || phase == SessionPhase.GUEST
    val canChangeServer get() = phase !in setOf(SessionPhase.AUTHENTICATED, SessionPhase.PENDING_MFA, SessionPhase.GUEST) && !storageWarning && !busy
}

interface SessionController {
    val state: StateFlow<SessionState>
    suspend fun connect(server: ServerAddress?)
    suspend fun signIn(username: String, password: String, restore: Boolean = false)
    suspend fun completeRecovery(code: String)
    /** #436: the pending sign-in's or restoration's authenticator code; one POST, never resent. */
    suspend fun completeTotp(code: String) {}
    /** The pending sign-in or restoration, with a passkey in the phone's own window. */
    suspend fun completePasskey() {}
    suspend fun refresh()
    suspend fun signOut()
    suspend fun selectAuthFlow(flow: AuthFlow)
    suspend fun prepareRegistration()
    suspend fun register(username: String, password: String, birthDate: String?)
    /** Starts a guest visit: a fresh check, then one POST with the rules version that was agreed to. Never resent. */
    suspend fun startVisit(acceptedRulesVersion: Int?) {}
    /** Prepares a sign-in (or a restoration) with another service and returns the page to open in the browser. */
    suspend fun startBrowser(provider: String, restore: Boolean): BrowserPage? = null
    /** The browser came back: one exchange of its one-use code, never repeated. */
    suspend fun finishBrowser(back: BrowserReturn) {}
    /** Stops waiting for the browser. */
    suspend fun cancelBrowser() {}
    /** Drops a sign-up that still needs its username; no account was made. */
    suspend fun cancelSignUp() {}
    /** The key display confirmed "I've saved it": the registration key leaves memory (recovery-key.md, P-184). */
    suspend fun dropRegistrationRecoveryKey(expected: SessionState) {}
    /** Step 4a opened: one challenge GET, the documented discovery of self-service reset (O4b). Never on recomposition. */
    suspend fun discoverPasswordReset() {}
    /** A fresh challenge and proof for the next reset attempt; every attempt needs its own (O4b). */
    suspend fun prepareReset() {}
    /** One reset POST with the prepared proof; never resent (O4b). */
    suspend fun resetPassword(username: String, recoveryKey: String, newPassword: String) {}
    /** The pending reset's sign-in recovery code (O4b). */
    suspend fun completeResetRecovery(code: String) {}
    /** #436: the pending reset's authenticator code; one POST, never resent. */
    suspend fun completeResetTotp(code: String) {}
    /** The pending reset, with a passkey. */
    suspend fun completeResetPasskey() {}
    /** Cancel reset: `cancel.php`; only an acknowledged cancel means nothing changed (O4b). */
    suspend fun cancelReset() {}
    /** Check after an Unknown deletion: one session read, never a resend (D1, TL C2). */
    suspend fun checkClosure() {}
    /** Done on a deletion outcome: it leaves memory (D1, TL C4). */
    suspend fun dismissClosure() {}
}

/** Local transitions and vault writes are serialized; network calls never hold the lock. */
/**
 * Local push teardown, run inside the session lock. [retire] runs when an account's session ends:
 * cancel its notifications, wipe the push record and keys, and ask the distributor to unregister
 * without waiting. It returns the server registration to revoke when that belongs to
 * [origin]/[userId]. [sessionChanged] runs whenever a session is published or saved; a record
 * created under any other login session (identified by its sign-in time) is retired. [expired] is [retire] for a session
 * that ended by itself: the keys go just the same, but the same account's next sign-in may set notifications up again (#437).
 */
interface PushTeardown {
    fun retire(origin: String?, userId: Long?): Long?
    fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?)
    /** A guest visit: no account session, so no push, but the visit's own share copies stay while it lasts. */
    fun guestSession(origin: String, userId: Long) = sessionChanged(origin, null, null)
    fun expired(origin: String, userId: Long?) { retire(origin, userId) }
    /** Whether a new sign-in would end this phone's notifications without setting them up again, for saying so. */
    fun stopsForGood(): Boolean = false
    companion object {
        val NONE = object : PushTeardown {
            override fun retire(origin: String?, userId: Long?): Long? = null
            override fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?) {}
        }
    }
}

class SessionRepository internal constructor(
    private val vault: SessionVault,
    private val clock: Clock = Clock.systemUTC(),
    private val push: PushTeardown = PushTeardown.NONE,
    /**
     * Monotonic milliseconds for [RateBudget] gates (#323), never wall time. Production passes
     * `SystemClock::elapsedRealtime`, which keeps counting in deep sleep, so a local gate never outlasts the server's
     * window. The default serves JVM tests. (Before [http], so the trailing-lambda constructions keep binding to it.)
     */
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
    /** The phone's passkeys. */
    internal val passkeys: io.github.thiesi.chitchat.core.account.Passkeys = io.github.thiesi.chitchat.core.account.Passkeys.NONE,
    private val http: (ServerAddress) -> SessionHttp = { SessionHttp(it) },
) : SessionController, io.github.thiesi.chitchat.core.policies.PolicyReads, io.github.thiesi.chitchat.core.policies.RulesOperations, io.github.thiesi.chitchat.core.account.UsernameOperations {
    private val lock = Mutex()
    private var closureMarker: ClosureMarker? = null
    private var closureClientToClose: SessionHttp? = null
    private var closureAttempts = 0L
    /** A password change in flight. Sign-out and another connect clear it, so its late answer is never adopted. */
    private var passwordMarker: Any? = null
    /** Whether this process ever started a browser sign-in. A return it can't explain is from before Android closed the app. */
    private var browserStarted = false
    private val mutable = MutableStateFlow(SessionState())
    override val state = mutable.asStateFlow()

    /**
     * One public `policies/show.php` read for the rendered session's server and generation; never across a change. A
     * missing server or a change during the read is a typed EXPIRED failure (the screen offers Try again), never a bare
     * cancellation that would leave it loading (review, PR #267).
     */
    override suspend fun policyDocument(name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName,
        expected: SessionState): io.github.thiesi.chitchat.core.policies.PolicyDocument {
        val api = lock.withLock {
            val current = mutable.value
            val active = runtime ?: throw ApiFailure(FailureKind.EXPIRED)
            if (active.server != expected.server || current.generation != expected.generation) throw ApiFailure(FailureKind.EXPIRED)
            if (current.updateRequired) throw ApiFailure(FailureKind.INCOMPATIBLE) // Nothing new starts (server-update.md).
            active.api
        }
        val document = api.policyDocument(name)
        if (mutable.value.generation != expected.generation || runtime?.api !== api) throw ApiFailure(FailureKind.EXPIRED)
        return document
    }
    /** Replacing or clearing it retires the old runtime's scope, and with it that runtime's shared bootstrap (#426). */
    private var runtime: Runtime? = null
        set(value) { if (field !== value) field?.scope?.cancel(); field = value }
    private var initialized = false
    private var selected: ServerAddress? = null
    private var generation = 0L

    override suspend fun connect(server: ServerAddress?) {
        val active = lock.withLock {
            val changing = initialized && server != selected
            val retryAt = if (changing) 0 else mutable.value.retryAtMillis
            val passwordUnconfirmed = !changing && mutable.value.passwordUnconfirmed
            passwordMarker = null
            initialized = true
            selected = server
            runtime?.api?.close()
            runtime = null
            generation++
            val priorPhase = mutable.value.phase
            val priorFailure = mutable.value.error
            val priorStorageWarning = mutable.value.storageWarning
            mutable.value = SessionState(server, generation,
                if (server == null) SessionPhase.NO_SERVER else SessionPhase.CONNECTING, retryAtMillis = retryAt,
                passwordUnconfirmed = passwordUnconfirmed)
            try {
                // #430: after INVALIDATED only a storage failure is discarded here: an unreadable store (its copy says
                // Reconnect discards it) or an ended session whose own clear failed. A session the server ended (401, a
                // 200 with another or no user) was already cleared by invalidate(); a 5xx, 429, TLS or transport failure
                // at start says nothing about the session, so it's kept.
                if (changing || server == null || priorPhase == SessionPhase.SIGNED_OUT ||
                    (priorPhase == SessionPhase.INVALIDATED && (priorFailure?.kind == FailureKind.STORAGE || priorStorageWarning))) vault.clear()
                if (server == null) return@withLock null
                val next = Runtime(server, http(server))
                runtime = next
                watchRulesRefusals(next)
                val saved = vault.read()
                if (saved != null) {
                    if (!saved.usableFor(server, clock.millis()) || !next.api.restoreCookies(saved.cookies)) {
                        vault.clear()
                    } else {
                        next.signedInAt = saved.signedInAt
                        next.lastValidatedAt = saved.lastValidatedAt
                        next.expectedUserId = saved.userId
                        next.stored = saved
                    }
                }
                launchBootstrap(next)
            } catch (_: IOException) {
                runtime?.api?.close()
                runtime = null
                mutable.value = mutable.value.copy(phase = SessionPhase.INVALIDATED, error = ApiFailure(FailureKind.STORAGE),
                    rateWaits = emptyMap())
                null
            }
        }
        join(active)
    }

    override suspend fun refresh() { refreshFor(null) }

    /** True when a bootstrap ran (started or joined) and was awaited; false when none could start. */
    private suspend fun refreshFor(expected: SessionAccess?): Boolean {
        val active = lock.withLock {
            // Check inside the runtime-selection lock, not before waiting for it. #428: a changed identity cancels; a flag on
            // the same session is the typed refusal, so the recovery key's created_at check after an Unknown Replace
            // settles (UNRESOLVED) instead of escaping as a cancellation and leaving its spinner up.
            expected?.let { ensureSameSession(it); mutable.value.let { now ->
                if (now.refreshRequired || now.storageWarning) throw now.flagRefusal() } }
            val active = runtime ?: return@withLock null
            // #426: a bootstrap already running is joined, never started twice (the same session.php GET in one second).
            active.bootstrapJob?.takeIf { it.isActive }?.let { return@withLock it }
            if (mutable.value.busy || active.bootstrapActive || active.policyChanging || mutable.value.phase == SessionPhase.CONNECTING ||
                mutable.value.phase == SessionPhase.PENDING_MFA) return@withLock null
            if (active.expectedUserId != null && !active.withinLifetime(clock.millis())) {
                invalidate(active, ApiFailure(FailureKind.EXPIRED))
                return@withLock null
            }
            mutable.value = mutable.value.copy(busy = true, error = null, attachmentPolicy = AttachmentPolicy.Unknown, webPush = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown)
            launchBootstrap(active)
        } ?: return false
        join(active)
        return true
    }

    /**
     * Starts [active]'s one shared bootstrap, or returns the one already running (#426). Under [lock]. It runs on the
     * runtime's own scope: a caller's cancellation (a sync stopped for a send, leaving a room, a tab switch, a screen's
     * ON_STOP) only ends that caller's wait in [join], and the bootstrap still finishes and sets every state itself. Only
     * the runtime's retirement (sign-out, a session change, another server) cancels it, which keeps the old cleanup.
     */
    private fun launchBootstrap(active: Runtime): Deferred<Unit>? {
        if (runtime !== active) return null
        active.bootstrapJob?.takeIf { it.isActive }?.let { return it }
        active.bootstrapActive = true
        return active.scope.async { bootstrap(active) }.also { active.bootstrapJob = it }
    }

    /**
     * Waits for a shared bootstrap. The caller's own cancellation is rethrown; a bootstrap retired with its runtime
     * returns normally, as an invalidated bootstrap always did (the state already says why).
     */
    private suspend fun join(bootstrap: Deferred<Unit>?) {
        if (bootstrap == null) return
        try { bootstrap.await() } catch (cancelled: CancellationException) { currentCoroutineContext().ensureActive() }
    }

    override suspend fun signIn(username: String, password: String, restore: Boolean) {
        val active = begin(SessionPhase.ANONYMOUS) ?: return
        try {
            lock.withLock {
                if (runtime === active) {
                    active.preparation++
                    active.proof = null
                    // A sign-in attempt ends any cancel outcome shown on step 4a (PL, O4b2).
                    mutable.value = mutable.value.copy(authFlow = if (restore) AuthFlow.RESTORE else AuthFlow.SIGN_IN,
                        registration = RegistrationPreparation.IDLE, reset = mutable.value.reset.copy(outcome = null))
                    active.signInMayFollowUncertainRegistration =
                        active.uncertainRegistration?.equals(username.trim(), ignoreCase = true) == true
                    active.signInMayFollowUncertainReset =
                        active.uncertainReset?.takeIf { it.username.equals(username.trim(), ignoreCase = true) }
                }
            }
            val result = active.api.password(username.trim(), password, active.csrf!!, restore)
            authenticated(active, result)
        } catch (failure: ApiFailure) { failed(active, failure) }
    }

    override suspend fun completeRecovery(code: String) {
        val active = begin(SessionPhase.PENDING_MFA) ?: return
        try {
            val reply = active.api.recovery(code.trim(), active.csrf!!)
            if (mutable.value.authFlow == AuthFlow.RESTORE && !reply.restored) throw ApiFailure(FailureKind.INCOMPATIBLE)
            authenticated(active, reply)
        }
        catch (failure: ApiFailure) { failed(active, failure) }
    }

    /**
     * #436 (TL): `mfa/login-totp.php` for the pending sign-in or restoration, only while its methods list totp and the
     * authenticator hasn't answered unavailable. The code is sent as given (the field allows digits only). Restoration
     * requires `restored`, as the recovery code does. `503 totp_unavailable` is definite: no wait, no refresh flag, and the
     * authenticator isn't offered again in this pending sign-in. Every other outcome takes [completeRecovery]'s path.
     */
    override suspend fun completeTotp(code: String) {
        val active = begin(SessionPhase.PENDING_MFA) { it.pendingMfa?.totpOffered == true } ?: return
        try {
            val reply = active.api.totp(code, active.csrf!!)
            if (mutable.value.authFlow == AuthFlow.RESTORE && !reply.restored) throw ApiFailure(FailureKind.INCOMPATIBLE)
            authenticated(active, reply)
        } catch (failure: ApiFailure) {
            failed(active, failure)
            if (failure.isTotpUnavailable()) lock.withLock {
                if (runtime === active) mutable.value = mutable.value.let { it.copy(pendingMfa = it.pendingMfa?.copy(totpUnavailable = true)) }
            }
        }
    }

    /**
     * The pending sign-in or restoration with a passkey (mfa.md): the server's question, the phone's window, then one answer,
     * never resent. Until the answer is sent nothing can have happened, so whatever ends it leaves the sign-in pending and
     * every other way open. A lost answer takes [completeRecovery]'s path.
     */
    override suspend fun completePasskey() {
        val active = begin(SessionPhase.PENDING_MFA) { it.pendingMfa?.passkeyOffered == true } ?: return
        var sent = false
        try {
            val credential = askPhone(active, io.github.thiesi.chitchat.core.account.PasskeyStep.SIGN_IN)
            sent = true
            val reply = active.api.passkeySignIn(credential, active.csrf!!)
            if (mutable.value.authFlow == AuthFlow.RESTORE && !reply.restored) throw ApiFailure(FailureKind.INCOMPATIBLE)
            authenticated(active, reply)
        } catch (failure: ApiFailure) {
            if (sent && failure.passkeyProblem() == null) failed(active, failure) else passkeyRefused(active, failure)
        }
    }

    /** The question from the server and the phone's answer to it. Leaving meanwhile frees the session again. */
    private suspend fun askPhone(active: Runtime, step: io.github.thiesi.chitchat.core.account.PasskeyStep): String = try {
        passkeys.use(active.api.passkeyOptions(step, active.csrf!!))
    } catch (cancelled: CancellationException) {
        withContext(NonCancellable) { lock.withLock { if (runtime === active) mutable.value = mutable.value.copy(busy = false) } }
        throw cancelled
    }

    /** Nothing was proven and nothing changed: what's pending still is, and its token still works. */
    private suspend fun passkeyRefused(active: Runtime, failure: ApiFailure) = lock.withLock {
        if (runtime !== active) return@withLock
        val problem = failure.passkeyProblem()
        mutable.value = mutable.value.copy(busy = false) // First: a failed reset step would count as one that may have happened.
        if (problem == null) failLocked(active, failure, keepToken = true)
        else mutable.value = mutable.value.let {
            if (!problem.lasting) it.copy(error = failure)
            else it.copy(error = failure, pendingMfa = it.pendingMfa?.copy(passkeyOffered = false),
                reset = it.reset.copy(pending = it.reset.pending?.copy(passkeyOffered = false)))
        }
    }

    override suspend fun selectAuthFlow(flow: AuthFlow) = lock.withLock {
        val current = mutable.value
        val active = runtime ?: return@withLock
        if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.pending != null ||
            (flow == AuthFlow.REGISTER && (current.public?.registrationEnabled != true || current.public.lockdown.enabled)) ||
            (flow == AuthFlow.RESET && current.reset.support != ResetSupport.SUPPORTED) ||
            current.browser != null || current.pendingSignUp != null) return@withLock
        active.preparation++
        active.proof = null
        active.resetProof = null
        mutable.value = current.copy(authFlow = flow, registration = RegistrationPreparation.IDLE,
            error = null, registrationMayHaveSucceeded = false, browserInterrupted = false,
            reset = current.reset.copy(preparation = RegistrationPreparation.IDLE, outcome = null))
    }

    override suspend fun prepareRegistration() = prepareRegistration(keepError = false)

    /**
     * [keepError] (#426): the fresh check after a definite refusal keeps that refusal visible while it prepares. A session
     * that needs a refresh is refreshed first (one coalesced bootstrap) instead of leaving the form without a check.
     */
    private suspend fun prepareRegistration(keepError: Boolean) {
        mutable.value.let { if (it.refreshRequired && it.phase == SessionPhase.ANONYMOUS && it.authFlow == AuthFlow.REGISTER) refresh() }
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.authFlow != AuthFlow.REGISTER || current.busy ||
                current.refreshRequired || current.public?.registrationEnabled != true ||
                clock.millis() < current.retryAtMillis) return@withLock null
            active.proof = null
            val attempt = ++active.preparation
            active.proofIssuedAt = clock.millis()
            mutable.value = current.copy(registration = RegistrationPreparation.PREPARING, error = if (keepError) current.error else null)
            active to attempt
        } ?: return
        try {
            val proof = solveRegistration(pending.first.api.registrationChallenge())
            lock.withLock {
                if (runtime === pending.first && pending.first.preparation == pending.second) {
                    pending.first.proof = proof
                    mutable.value = mutable.value.copy(registration = RegistrationPreparation.READY)
                }
            }
        } catch (failure: ApiFailure) {
            lock.withLock {
                if (runtime === pending.first && pending.first.preparation == pending.second) {
                    failLocked(pending.first, failure, keepToken = true) // The challenge GET rotates nothing (#426).
                    mutable.value = mutable.value.copy(registration = RegistrationPreparation.FAILED)
                }
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (runtime === pending.first && pending.first.preparation == pending.second &&
                        mutable.value.registration == RegistrationPreparation.PREPARING) {
                        mutable.value = mutable.value.copy(registration = RegistrationPreparation.IDLE)
                    }
                }
            }
        }
    }

    override suspend fun discoverPasswordReset() {
        val active = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.support == ResetSupport.CHECKING ||
                current.reset.pending != null) return@withLock null
            mutable.value = current.copy(reset = current.reset.copy(support = ResetSupport.CHECKING))
            active
        } ?: return
        var support = ResetSupport.UNAVAILABLE
        try {
            val challenge = active.api.passwordResetChallenge()
            // The fresh challenge serves the first attempt while it's young; any later attempt fetches its own.
            lock.withLock { if (runtime === active) { active.resetChallenge = challenge; active.resetChallengeAt = clock.millis() } }
            support = ResetSupport.SUPPORTED
        } catch (failure: ApiFailure) {
            // Only a 404 means the server has no reset (#438); any other failure may be asked again. Not a session error.
            if (failure.status == 404) support = ResetSupport.UNSUPPORTED
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (runtime === active && mutable.value.reset.support == ResetSupport.CHECKING)
                        mutable.value = mutable.value.copy(reset = mutable.value.reset.copy(support = support))
                }
            }
        }
    }

    override suspend fun prepareReset() {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.authFlow != AuthFlow.RESET || current.busy ||
                current.refreshRequired || current.reset.pending != null || current.reset.support != ResetSupport.SUPPORTED ||
                clock.millis() < current.retryAtMillis) return@withLock null
            active.resetProof = null
            val attempt = ++active.preparation
            // The discovery challenge once, while young (the server expires it after five minutes); never twice.
            val fresh = active.resetChallenge?.takeIf { clock.millis() - active.resetChallengeAt in 0 until RESET_CHALLENGE_REUSE_MS }
            active.resetChallenge = null
            // A stale-challenge notice stays through the automatic renewal until the next tap (review, #294).
            mutable.value = current.copy(error = current.error?.takeIf { it.code == "reset_challenge_expired" },
                reset = current.reset.copy(preparation = RegistrationPreparation.PREPARING))
            Triple(active, attempt, fresh)
        } ?: return
        val (active, attempt, fresh) = pending
        try {
            val challenge = fresh ?: active.api.passwordResetChallenge()
            val issuedAt = if (fresh != null) active.resetChallengeAt else clock.millis()
            val proof = solveRegistration(challenge.challenge)
            lock.withLock {
                if (runtime === active && active.preparation == attempt) {
                    active.resetProof = proof
                    active.resetProofDate = challenge.serverDate
                    active.resetProofAt = issuedAt
                    mutable.value = mutable.value.copy(reset = mutable.value.reset.copy(preparation = RegistrationPreparation.READY))
                }
            }
        } catch (failure: ApiFailure) {
            lock.withLock {
                if (runtime === active && active.preparation == attempt) {
                    failLocked(active, failure)
                    mutable.value = mutable.value.copy(reset = mutable.value.reset.copy(preparation = RegistrationPreparation.FAILED))
                }
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (runtime === active && active.preparation == attempt &&
                        mutable.value.reset.preparation == RegistrationPreparation.PREPARING)
                        mutable.value = mutable.value.copy(reset = mutable.value.reset.copy(preparation = RegistrationPreparation.IDLE))
                }
            }
        }
    }

    override suspend fun resetPassword(username: String, recoveryKey: String, newPassword: String) {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.authFlow != AuthFlow.RESET || current.busy ||
                current.refreshRequired || current.reset.preparation != RegistrationPreparation.READY ||
                current.reset.pending != null || clock.millis() < current.retryAtMillis) return@withLock null
            val proof = active.resetProof ?: return@withLock null
            active.resetProof = null // Consumed even when refused (password-recovery.md); the next attempt prepares anew.
            if (clock.millis() - active.resetProofAt !in 0 until RESET_CHALLENGE_REUSE_MS) {
                mutable.value = current.copy(reset = current.reset.copy(preparation = RegistrationPreparation.IDLE),
                    error = ApiFailure(FailureKind.HTTP, 400, "reset_challenge_expired"))
                return@withLock null
            }
            mutable.value = current.copy(busy = true, error = null,
                reset = current.reset.copy(preparation = RegistrationPreparation.IDLE, outcome = null))
            Triple(active, proof, UncertainReset(username.trim(), active.resetProofDate))
        } ?: return
        val (active, proof, attempt) = pending
        try {
            when (val reply = active.api.resetPassword(username.trim(), recoveryKey.trim(), newPassword,
                proof.nonce!!, proof.solution!!, active.csrf!!)) {
                is SessionHttp.ResetReply.Complete -> authenticated(active, reply.auth, reset = true)
                is SessionHttp.ResetReply.PendingMfa -> lock.withLock {
                    if (runtime === active) {
                        active.csrf = reply.csrf
                        active.pendingReset = attempt
                        mutable.value = mutable.value.copy(busy = false,
                            reset = mutable.value.reset.copy(pending = PendingReset(reply.methods, reply.expiresAt,
                                passkeyOffered = "passkey" in reply.methods && mutable.value.public?.passkeys == true)))
                    }
                }
            }
        } catch (failure: ApiFailure) { resetFailed(active, failure, attempt, keepPending = false) }
    }

    override suspend fun completeResetRecovery(code: String) {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.pending == null ||
                "recovery_code" !in current.reset.pending.methods || active.csrf == null || current.refreshRequired ||
                clock.millis() < current.retryAtMillis) return@withLock null
            mutable.value = current.copy(busy = true, error = null)
            active to active.pendingReset
        } ?: return
        val (active, attempt) = pending
        try { authenticated(active, active.api.resetMfaRecovery(code.trim(), active.csrf!!), reset = true) }
        catch (failure: ApiFailure) {
            if (failure.status == 409 && failure.code == "reset_not_pending") lock.withLock {
                // Nothing was retried, so no completion committed: the pending reset expired or became invalid.
                if (runtime === active) {
                    active.pendingReset = null
                    mutable.value = mutable.value.copy(busy = false, error = null,
                        reset = mutable.value.reset.copy(pending = null, outcome = ResetOutcome.EXPIRED))
                }
            } else resetFailed(active, failure, attempt, keepPending = true)
        }
    }

    /**
     * #436: the pending reset's `mfa-totp.php`, gated like [completeResetRecovery] on its methods listing totp (and not
     * answered unavailable). `503 totp_unavailable` is definite: the pending reset is kept, nothing is uncertain, and the
     * authenticator isn't offered again for it. Never resent.
     */
    override suspend fun completeResetTotp(code: String) {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            val reset = current.reset.pending
            if (current.phase != SessionPhase.ANONYMOUS || current.busy || reset == null || "totp" !in reset.methods ||
                reset.totpUnavailable || active.csrf == null || current.refreshRequired ||
                clock.millis() < current.retryAtMillis) return@withLock null
            mutable.value = current.copy(busy = true, error = null)
            active to active.pendingReset
        } ?: return
        val (active, attempt) = pending
        try { authenticated(active, active.api.resetMfaTotp(code, active.csrf!!), reset = true) }
        catch (failure: ApiFailure) {
            if (failure.status == 409 && failure.code == "reset_not_pending") lock.withLock {
                if (runtime === active) {
                    active.pendingReset = null
                    mutable.value = mutable.value.copy(busy = false, error = null,
                        reset = mutable.value.reset.copy(pending = null, outcome = ResetOutcome.EXPIRED))
                }
            } else {
                resetFailed(active, failure, attempt, keepPending = true)
                if (failure.isTotpUnavailable()) lock.withLock {
                    if (runtime === active) mutable.value = mutable.value.let {
                        it.copy(reset = it.reset.copy(pending = it.reset.pending?.copy(totpUnavailable = true)))
                    }
                }
            }
        }
    }

    /** The pending reset's passkey: like [completePasskey], and its answer settles like [completeResetTotp]'s code. */
    override suspend fun completeResetPasskey() {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.pending?.passkeyOffered != true ||
                active.csrf == null || current.refreshRequired || clock.millis() < current.retryAtMillis) return@withLock null
            mutable.value = current.copy(busy = true, error = null)
            active to active.pendingReset
        } ?: return
        val (active, attempt) = pending
        var sent = false
        try {
            val credential = askPhone(active, io.github.thiesi.chitchat.core.account.PasskeyStep.RESET)
            sent = true
            authenticated(active, active.api.resetMfaPasskey(credential, active.csrf!!), reset = true)
        } catch (failure: ApiFailure) {
            if (failure.status == 409 && failure.code == "reset_not_pending") lock.withLock {
                if (runtime === active) {
                    active.pendingReset = null
                    mutable.value = mutable.value.copy(busy = false, error = null,
                        reset = mutable.value.reset.copy(pending = null, outcome = ResetOutcome.EXPIRED))
                }
            } else if (sent && failure.passkeyProblem() == null) resetFailed(active, failure, attempt, keepPending = true)
            else passkeyRefused(active, failure)
        }
    }

    override suspend fun cancelReset() {
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.pending == null || active.csrf == null)
                return@withLock null
            mutable.value = current.copy(busy = true, error = null)
            active to active.pendingReset
        } ?: return
        val (active, attempt) = pending
        val outcome = try {
            val csrf = active.api.cancelReset(active.csrf!!)
            lock.withLock { if (runtime === active) active.csrf = csrf }
            ResetOutcome.CANCELLED
        } catch (_: ApiFailure) { ResetOutcome.CANCEL_UNCERTAIN }
        lock.withLock {
            if (runtime !== active) return@withLock
            // An uncertain cancel may follow a completion that committed: the conditional marker decides later.
            if (outcome == ResetOutcome.CANCEL_UNCERTAIN) attempt?.let { active.uncertainReset = it }
            active.pendingReset = null
            if (outcome == ResetOutcome.CANCEL_UNCERTAIN) active.csrf = null
            mutable.value = mutable.value.copy(busy = false, authFlow = AuthFlow.SIGN_IN,
                refreshRequired = mutable.value.refreshRequired || outcome == ResetOutcome.CANCEL_UNCERTAIN,
                reset = mutable.value.reset.copy(pending = null, preparation = RegistrationPreparation.IDLE, outcome = outcome))
        }
    }

    /**
     * A reset POST that didn't sign in. Ambiguous means it may have committed: the Unknown outcome, never a resend. The
     * contract's refusals are definite and set no marker: 400s, 429 and `503 maintenance_lockdown` (password-recovery.md).
     * Any other 5xx, a lost connection, a timeout, a malformed reply or a redirect is ambiguous.
     */
    private suspend fun resetFailed(active: Runtime, failure: ApiFailure, attempt: UncertainReset?, keepPending: Boolean) = lock.withLock {
        if (runtime !== active) return@withLock
        val lockdown = failure.status == 503 && failure.code == "maintenance_lockdown"
        // #436: the authenticator's own 503 is rolled back with the verification, so nothing can have committed.
        val uncertain = failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.INCOMPATIBLE,
            FailureKind.REDIRECT) || ((failure.status ?: 0) >= 500 && !lockdown && !failure.isTotpUnavailable())
        if (uncertain) attempt?.let { active.uncertainReset = it }
        failLocked(active, failure)
        if (runtime !== active) return@withLock
        if (uncertain) active.pendingReset = null
        mutable.value = mutable.value.copy(reset = mutable.value.reset.copy(
            pending = if (keepPending && !uncertain) mutable.value.reset.pending else null,
            outcome = if (uncertain) ResetOutcome.UNCERTAIN else null))
    }

    override suspend fun register(username: String, password: String, birthDate: String?) {
        var expired = false
        // Someone the browser confirmed has no password here; everything else about the form is the same.
        var provider: SignInProvider? = null
        val pending = lock.withLock {
            val active = runtime ?: return@withLock null
            val current = mutable.value
            if (current.phase != SessionPhase.ANONYMOUS || current.authFlow != AuthFlow.REGISTER || current.busy ||
                current.refreshRequired || current.registration != RegistrationPreparation.READY ||
                current.public?.registrationEnabled != true || clock.millis() < current.retryAtMillis) return@withLock null
            val proof = active.proof ?: return@withLock null
            active.proof = null // Single-use even after validation errors or ambiguous network failure.
            provider = current.pendingSignUp
            if (clock.millis() < active.proofIssuedAt || clock.millis() - active.proofIssuedAt >= 1_800_000) {
                // #426 B: nothing was sent, so a fresh check follows at once (below), as after a definite refusal; the
                // notice stays. If that check fails too, the state is FAILED with its Refresh anti-bot check row.
                val expiredProof = ApiFailure(FailureKind.HTTP, 400, "registration_challenge_expired")
                mutable.value = current.copy(registration = RegistrationPreparation.IDLE, error = expiredProof,
                    registrationRefusal = expiredProof, registrationAttempt = current.registrationAttempt + 1)
                expired = true
                return@withLock null
            }
            mutable.value = current.copy(busy = true, error = null, registration = RegistrationPreparation.IDLE,
                registrationAttempt = current.registrationAttempt + 1, registrationRefusal = null)
            // The rules version of the session the form rendered with (policies.md): sent only when rules are published.
            Triple(active, proof, current.public?.policies?.rules?.version)
        } ?: run {
            if (expired) prepareRegistration(keepError = true)
            return
        }
        var rulesOutdated: ApiFailure? = null
        var definite = false
        try {
            val api = pending.first.api
            val reply = if (provider != null) api.registerWithProvider(username.trim(), birthDate, pending.second.nonce,
                pending.second.solution, pending.first.csrf!!, pending.third)
                else api.register(username.trim(), password, birthDate, pending.second.nonce, pending.second.solution,
                    pending.first.csrf!!, acceptedRulesVersion = pending.third)
            authenticated(pending.first, reply, registration = provider == null) // Only a password account gets a recovery key.
        } catch (failure: ApiFailure) {
            if (failure.status == 409 && failure.code == "rules_version_outdated") rulesOutdated = failure
            lock.withLock {
                if (runtime === pending.first) {
                    val uncertain = failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT,
                        FailureKind.INCOMPATIBLE, FailureKind.REDIRECT) || (failure.status ?: 0) >= 500
                    if (uncertain && provider == null) pending.first.uncertainRegistration = username.trim()
                    failLocked(pending.first, failure)
                    // #426: a definite refusal used up the single-use proof; a fresh check follows at once below, so
                    // Create comes back without "Refresh anti-bot check". A 429/503 waits for the server's time instead.
                    val now = mutable.value
                    definite = !uncertain && failure.code != "registration_disabled" && failure.status != 429 &&
                        failure.status != 503 && runtime === pending.first && now.phase == SessionPhase.ANONYMOUS &&
                        now.authFlow == AuthFlow.REGISTER && !now.refreshRequired && clock.millis() >= now.retryAtMillis
                    // #445 (TL): register.php consumes its limiter before the check and the account, so its 429 is
                    // definite too: IDLE, not FAILED. The form prepares one fresh check once the wait ends (prepare
                    // refuses inside retryAtMillis); nothing here prepares or resends. A 503 keeps FAILED and its refresh.
                    val rateLimited = !uncertain && failure.status == 429
                    mutable.value = mutable.value.copy(registrationMayHaveSucceeded = uncertain,
                        registrationRefusal = mutable.value.error?.takeIf { it === failure },
                        registration = if (definite || rateLimited) RegistrationPreparation.IDLE else RegistrationPreparation.FAILED,
                        public = if (failure.code == "registration_disabled") mutable.value.public?.copy(registrationEnabled = false)
                            else mutable.value.public)
                    if (provider != null && runtime === pending.first && failure.browserProblem() != null) {
                        // The browser's confirmation is used up or no longer counts: back to the start, which says why.
                        definite = false
                        pending.first.expectSignUp = false
                        mutable.value = mutable.value.copy(pendingSignUp = null, authFlow = AuthFlow.SIGN_IN, registrationRefusal = null,
                            registration = RegistrationPreparation.IDLE)
                    }
                }
            }
        }
        // The account wasn't created; re-read the session so the form shows the new rules version. Never resubmitted.
        // The notice stays after that re-read (the bootstrap clears errors), unless something newer replaced it.
        rulesOutdated?.let { outdated ->
            refresh()
            lock.withLock {
                if (runtime === pending.first && mutable.value.phase == SessionPhase.ANONYMOUS && mutable.value.error == null)
                    mutable.value = mutable.value.copy(error = outdated, registrationRefusal = outdated)
            }
        }
        if (definite && runtime === pending.first) prepareRegistration(keepError = true)
    }

    /**
     * Signing in with another service (native-auth.md). The secrets stay in this runtime's memory; the browser gets only a
     * page of the server the person chose. Nothing is signed in until [finishBrowser].
     */
    override suspend fun startBrowser(provider: String, restore: Boolean): BrowserPage? {
        val active = begin(SessionPhase.ANONYMOUS) { it.public?.browserSignIn == true && it.reset.pending == null &&
            it.pendingSignUp == null && it.public.providers.any { offered -> offered.id == provider } } ?: return null
        val attempt = lock.withLock {
            if (runtime !== active) return null
            val now = mutable.value
            // Where a failure or Cancel leads: the form it started from, or Sign in from Server found.
            val from = now.authFlow.takeIf { it == AuthFlow.REGISTER || it == AuthFlow.RESTORE && restore } ?: AuthFlow.SIGN_IN
            BrowserAttempt(now.public!!.providers.first { it.id == provider },
                if (restore) BrowserPurpose.RESTORE else BrowserPurpose.SIGN_IN, from).also {
                active.browser = it
                browserStarted = true
                active.preparation++
                active.proof = null
                active.signInMayFollowUncertainRegistration = false
                active.signInMayFollowUncertainReset = null
                mutable.value = now.copy(authFlow = if (restore) AuthFlow.RESTORE else AuthFlow.SIGN_IN, browserInterrupted = false,
                    registration = RegistrationPreparation.IDLE, registrationMayHaveSucceeded = false, browser = BrowserSignIn(it.provider, it.purpose),
                    reset = now.reset.copy(outcome = null))
            }
        }
        var settled = false
        return try {
            val reply = active.api.startBrowser(provider, attempt.purpose, attempt.challenge, attempt.state, active.csrf!!)
            val page = browserPage(active.server, reply.url) ?: throw ApiFailure(FailureKind.HTTP, code = "native_auth_unavailable")
            lock.withLock {
                settled = true
                if (runtime !== active || active.browser !== attempt) null else {
                    attempt.transaction = reply.transaction
                    mutable.value = mutable.value.let { it.copy(busy = false, browser = it.browser?.copy(page = page)) }
                    page
                }
            }
        } catch (failure: ApiFailure) { settled = true; browserFailed(active, attempt, failure); null }
        finally { if (!settled) browserDropped(active, sent = false) }
    }

    /**
     * One exchange of the browser's code for the attempt it belongs to; any other return changes nothing. When the answer
     * is lost the sign-in may have happened, so the session is read once; the code is never sent again.
     */
    override suspend fun finishBrowser(back: BrowserReturn) {
        // The app may still be starting, or reading the session on its way to the front.
        withTimeoutOrNull(BROWSER_SETTLE_MS) { mutable.first { !it.busy && it.phase != SessionPhase.CONNECTING && it.phase != SessionPhase.NO_SERVER } }
        val known = lock.withLock {
            val now = mutable.value
            val waiting = runtime?.browser
            // A return after Cancel, or a second one, isn't an interruption: this process knows what it started.
            if (!browserStarted && now.phase == SessionPhase.ANONYMOUS) mutable.value = now.copy(browserInterrupted = true)
            waiting?.takeIf { it.matches(back) }
        } ?: return
        if (mutable.value.refreshRequired) refresh()
        if (known.purpose.signedIn) return finishSignedIn(known, back)
        val active = begin(SessionPhase.ANONYMOUS) { it.browser?.page != null } ?: return
        val attempt = lock.withLock {
            if (runtime !== active) return
            active.browser?.takeIf { it.matches(back) }.also { waiting ->
                if (waiting != null) active.browser = null
                mutable.value = mutable.value.let { if (waiting == null) it.copy(busy = false) else it.copy(browser = it.browser?.copy(finishing = true)) }
            }
        } ?: return
        var settled = false
        try {
            val reply = active.api.finishBrowser(attempt.transaction!!, back.code, attempt.verifier, attempt.state, attempt.purpose, active.csrf!!)
            settled = true
            when (reply) {
                is io.github.thiesi.chitchat.core.network.BrowserReply.Signed -> authenticated(active, reply.reply)
                is io.github.thiesi.chitchat.core.network.BrowserReply.New -> lock.withLock {
                    if (runtime === active) {
                        active.csrf = reply.csrfToken
                        active.expectSignUp = true
                        mutable.value = mutable.value.copy(busy = false, error = null, browser = null, pendingSignUp = reply.provider,
                            authFlow = AuthFlow.REGISTER, registration = RegistrationPreparation.IDLE)
                    }
                }
            }
        } catch (failure: ApiFailure) {
            settled = true
            browserFailed(active, attempt, failure)
            if (failure.status in 400..499) return
            val settling = lock.withLock {
                (runtime === active && mutable.value.phase == SessionPhase.ANONYMOUS).also { if (it) {
                    active.csrf = null
                    active.expectSignUp = true
                    mutable.value = mutable.value.copy(refreshRequired = true)
                } }
            }
            if (!settling) return
            refresh()
            lock.withLock {
                val now = mutable.value
                if (runtime === active && now.phase == SessionPhase.ANONYMOUS && now.pendingSignUp == null && now.error == null) {
                    active.expectSignUp = false
                    mutable.value = now.copy(error = if (failure.status == 503) failure else ApiFailure(FailureKind.HTTP, code = BROWSER_UNFINISHED))
                }
            }
        } finally { if (!settled) browserDropped(active, sent = true) }
    }

    /**
     * Connecting [provider] to the account that's signed in, or confirming with it ([purpose]). Returns once the person came
     * back from their browser and the server accepted it; [access] then carries the new token. Everyone else's access is
     * refused as busy meanwhile and opened again afterwards. Cancelling the caller ends the wait, never an exchange that
     * was sent.
     */
    internal suspend fun inBrowser(access: SessionAccess, provider: SignInProvider, purpose: BrowserPurpose) {
        val attempt = BrowserAttempt(provider, purpose, AuthFlow.SIGN_IN)
        val active = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            if (active.browser != null || mutable.value.browser != null) throw busyRefusal()
            active.browser = attempt
            browserStarted = true
            mutable.value = mutable.value.copy(browser = BrowserSignIn(provider, purpose))
            active
        }
        try {
            val reply = authorized(access, RateBudget.NATIVE_AUTH_START) {
                startBrowser(provider.id, purpose, attempt.challenge, attempt.state, access.csrf)
            }
            val page = browserPage(active.server, reply.url) ?: throw ApiFailure(FailureKind.HTTP, code = "native_auth_unavailable")
            lock.withLock {
                ensureSameSession(access)
                attempt.transaction = reply.transaction
                mutable.value = mutable.value.let { it.copy(browser = it.browser?.copy(page = page)) }
            }
            attempt.done.await()
            lock.withLock {
                ensureSameSession(access)
                access.csrf = active.csrf ?: throw mutable.value.flagRefusal()
            }
        } finally { withContext(NonCancellable) { stopWaiting(active, attempt) } }
    }

    /** Nobody waits for [attempt] any more. Telling the server is a courtesy: an abandoned one expires by itself. */
    private suspend fun stopWaiting(active: Runtime, attempt: BrowserAttempt) = lock.withLock {
        if (active.browser !== attempt) return@withLock // Its exchange has begun, or it's over.
        active.browser = null
        if (runtime !== active) return@withLock
        mutable.value = mutable.value.copy(browser = null)
        val transaction = attempt.transaction ?: return@withLock
        val csrf = active.csrf ?: return@withLock
        active.scope.launch { try { active.api.cancelBrowser(transaction, csrf) } catch (_: ApiFailure) { } }
    }

    /**
     * [inBrowser]'s one exchange. The server gives this sign-in a new session ID and token with the answer, so nothing else
     * is sent from here until it's in; what was already out carried the old one and doesn't decide anything. A lost answer
     * may have taken the old session with it: one session read says, and the code is never sent again.
     */
    private suspend fun finishSignedIn(attempt: BrowserAttempt, back: BrowserReturn) = withContext(NonCancellable) {
        var ready: Runtime? = null
        withTimeoutOrNull(BROWSER_SETTLE_MS) {
            while (ready == null) {
                mutable.first { !it.busy }
                lock.withLock {
                    val active = runtime?.takeIf { it.browser === attempt } ?: return@withTimeoutOrNull
                    val now = mutable.value
                    if (now.refreshRequired || now.storageWarning || active.csrf == null) return@withTimeoutOrNull
                    if (now.busy || active.bootstrapActive || active.policyChanging) return@withLock
                    active.browser = null
                    active.policyChanging = true
                    active.replacingSession = true
                    mutable.value = now.copy(busy = true, browser = now.browser?.copy(finishing = true))
                    ready = active
                }
                if (ready == null) kotlinx.coroutines.yield()
            }
        }
        val active = ready
        if (active == null) {
            attempt.done.completeExceptionally(ApiFailure(FailureKind.HTTP, code = BROWSER_UNFINISHED))
            return@withContext
        }
        val before = mutable.value.user
        val failure = try {
            val reply = active.api.confirmBrowser(attempt.transaction!!, back.code, attempt.verifier, attempt.state, attempt.purpose, active.csrf!!)
            if (reply.user == null || reply.user.id != before?.id || reply.user.sessionVersion != before.sessionVersion)
                throw ApiFailure(FailureKind.INCOMPATIBLE)
            lock.withLock {
                active.settled()
                if (runtime === active) {
                    active.csrf = reply.csrfToken
                    mutable.value = mutable.value.copy(busy = false, browser = null)
                    persist(active, mutable.value.user, finishOperation = false)
                }
            }
            attempt.done.complete(Unit)
            return@withContext
        } catch (failure: ApiFailure) { failure }
        // Signed out under it: whoever still waits has nothing to wait for.
        catch (cancelled: CancellationException) { attempt.done.cancel(); throw cancelled }
        // The server answers its refusals before it changes anything.
        val refused = failure.status in 400..499 || failure.browserProblem() != null
        lock.withLock {
            active.settled()
            if (runtime !== active) return@withLock
            mutable.value = mutable.value.copy(busy = false, browser = null)
            if (!refused) {
                active.csrf = null
                mutable.value = mutable.value.copy(refreshRequired = true)
            } else if (failure.browserProblem() == null && !failure.isServerRateBudget() &&
                (failure.status == 401 || failure.status == 429 || failure.code == "csrf_failed")) failLocked(active, failure)
        }
        if (!refused) refresh()
        attempt.done.completeExceptionally(if (refused) failure else ApiFailure(FailureKind.HTTP, code = BROWSER_UNFINISHED))
    }

    /** The screen that was waiting is gone. After a [sent] exchange only a session read can say what happened. */
    private suspend fun browserDropped(active: Runtime, sent: Boolean) = withContext(NonCancellable) { lock.withLock {
        if (runtime !== active) return@withLock
        active.browser = null
        if (sent) { active.csrf = null; active.expectSignUp = true }
        mutable.value = mutable.value.let { it.copy(busy = false, browser = null, refreshRequired = it.refreshRequired || sent) }
    } }

    private suspend fun browserFailed(active: Runtime, attempt: BrowserAttempt, failure: ApiFailure) = lock.withLock {
        if (runtime !== active) return@withLock
        if (active.browser === attempt) active.browser = null
        failLocked(active, failure)
        if (runtime === active) mutable.value = mutable.value.copy(browser = null, authFlow = attempt.returnsTo)
    }

    /** The wait ends here at once. Telling the server is a courtesy: an abandoned attempt expires by itself. */
    override suspend fun cancelBrowser() {
        val active = runtime ?: return
        val csrf: String?
        val attempt = lock.withLock {
            val now = mutable.value
            if (runtime !== active || now.phase != SessionPhase.ANONYMOUS || now.busy) return
            csrf = active.csrf
            active.browser.also {
                active.browser = null
                mutable.value = now.copy(browser = null, error = null, authFlow = it?.returnsTo ?: now.authFlow)
            }
        }
        val transaction = attempt?.transaction ?: return
        try { if (csrf != null) active.api.cancelBrowser(transaction, csrf) } catch (_: ApiFailure) { /* It expires. */ }
    }

    override suspend fun cancelSignUp() {
        val active = runtime ?: return
        val csrf: String?
        lock.withLock {
            val now = mutable.value
            if (runtime !== active || now.phase != SessionPhase.ANONYMOUS || now.busy || now.pendingSignUp == null) return
            csrf = active.csrf
            active.expectSignUp = false
            active.preparation++
            active.proof = null
            mutable.value = now.copy(pendingSignUp = null, authFlow = AuthFlow.SIGN_IN, registration = RegistrationPreparation.IDLE,
                registrationMayHaveSucceeded = false, registrationRefusal = null, error = null)
        }
        try { if (csrf != null) active.api.cancelSignUp(csrf) } catch (_: ApiFailure) { /* It expires. */ }
    }

    /**
     * A guest visit (guest-access.md): a fresh challenge per tap, then one POST, never resent. A lost answer is UNKNOWN and
     * only a session read settles it. The server's own refusals are typed and set no session-wide wait: three visits from
     * one connection say nothing about signing in.
     */
    override suspend fun startVisit(acceptedRulesVersion: Int?) {
        val active = begin(SessionPhase.ANONYMOUS) { it.public?.guestVisits == true && it.reset.pending == null } ?: return
        var sent = false
        var settled = false
        try {
            lock.withLock { if (runtime === active) mutable.value = mutable.value.copy(guestStart = GuestStart.STARTING) }
            val proof = solveRegistration(active.api.guestChallenge())
            val csrf = lock.withLock { active.csrf.takeIf { runtime === active } } ?: return
            sent = true
            val reply = active.api.startVisit(proof.nonce, proof.solution, acceptedRulesVersion, csrf)
            withContext(NonCancellable) { visitStarted(active, reply) }
            settled = true
        } catch (failure: ApiFailure) {
            settled = true
            val next = withContext(NonCancellable) { visitRefused(active, failure, sent) }
            // The rules or the sign-in changed: read the session again, so the next choice is about what's true now.
            if (next) refresh()
        } finally {
            if (!settled) withContext(NonCancellable) { lock.withLock {
                if (runtime === active) {
                    if (sent) active.csrf = null
                    mutable.value = mutable.value.copy(busy = false, refreshRequired = mutable.value.refreshRequired || sent,
                        guestStart = if (sent) GuestStart.UNKNOWN else GuestStart.IDLE)
                }
            } }
        }
    }

    private suspend fun visitStarted(active: Runtime, reply: AuthReply) = lock.withLock {
        if (runtime !== active) return@withLock
        active.csrf = reply.csrfToken
        active.signedInAt = clock.millis()
        active.expectedUserId = reply.user!!.id
        mutable.value = mutable.value.copy(phase = SessionPhase.GUEST, user = reply.user, busy = true, error = null,
            pendingMfa = null, recoveryCodesRemaining = null, chatPolicy = null, privacy = null, shareTyping = null,
            uploadsAllowed = false, attachmentPolicy = AttachmentPolicy.Unavailable, webPush = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unavailable,
            rules = reply.rules, rulesRefused = false, recoveryKey = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.NotApplicable,
            reset = ResetState(), registrationMayHaveSucceeded = false, passwordUnconfirmed = false,
            guestStart = GuestStart.IDLE, visitEnds = reply.visitEnds, endedVisit = null)
        persist(active, reply.user)
    }

    /** True when the session must be read again. */
    private suspend fun visitRefused(active: Runtime, failure: ApiFailure, sent: Boolean): Boolean = lock.withLock {
        if (runtime !== active) return@withLock false
        val current = mutable.value
        val refusal = when (failure.status to failure.code) {
            403 to "guest_access_disabled" -> GuestStart.NOT_OFFERED
            403 to "guest_access_paused" -> GuestStart.PAUSED
            403 to "guest_access_blocked" -> GuestStart.BLOCKED
            429 to "guest_limit_reached" -> GuestStart.FULL
            409 to "rules_version_outdated" -> GuestStart.RULES_CHANGED
            else -> null
        }
        when {
            refusal != null -> mutable.value = current.copy(busy = false, error = null, guestStart = refusal,
                public = if (refusal == GuestStart.NOT_OFFERED) current.public?.copy(guestVisits = false) else current.public)
            sent && (failure.status == null || failure.status >= 500 || failure.status in 200..399) -> {
                // The visit may have started, and its sign-in cookie and token with it.
                active.csrf = null
                mutable.value = current.copy(busy = false, error = null, refreshRequired = true, guestStart = GuestStart.UNKNOWN)
            }
            else -> {
                failLocked(active, failure, keepToken = !sent) // The challenge GET rotates nothing.
                if (runtime === active) mutable.value = mutable.value.copy(guestStart = GuestStart.IDLE)
            }
        }
        refusal == GuestStart.RULES_CHANGED || refusal == GuestStart.PAUSED || failure.status == 409 && refusal == null
    }

    /**
     * One `policies/accept.php` POST for the rules [version] that was shown (policies.md, P-171), for the rendered
     * [expected] session. The confirmed status is published only into that same session. Never resent: an ambiguous
     * result is Unknown (settle with a session GET), and 409 is Outdated (re-read, then a new choice).
     */
    override suspend fun acceptRules(version: Int, expected: SessionState): io.github.thiesi.chitchat.core.policies.RulesAcceptResult {
        val access = try { openAccess(expected, guests = true) } catch (failure: ApiFailure) {
            return io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Failed(failure)
        }
        return try {
            val status = access.api.acceptRules(version, access.csrf)
            lock.withLock {
                // #428: the server confirmed the accept; a flag set meanwhile doesn't undo it (memory only, no vault).
                ensureSameSession(access)
                mutable.value = mutable.value.copy(rules = status, rulesRefused = false)
            }
            io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Accepted(status)
        } catch (failure: ApiFailure) {
            when {
                failure.status == 409 && failure.code == "rules_version_outdated" -> io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Outdated
                failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT) || (failure.status ?: 0) >= 500 ->
                    io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Unknown(failure)
                else -> io.github.thiesi.chitchat.core.policies.RulesAcceptResult.Failed(failure)
            }
        }
    }

    /**
     * One `account/username.php` POST for the rendered [expected] session (username-change.md). The returned name is
     * adopted into that same session, which the server doesn't rotate. Every refusal comes before the server commits.
     */
    override suspend fun chooseUsername(name: String, expected: SessionState): UsernameChoice {
        var sent = false
        return try {
            val access = openAccess(expected)
            val user = authorized(access, RateBudget.USERNAME_CHANGE) {
                sent = true
                chooseUsername(name, access.csrf).also { if (it.id != access.userId) throw ApiFailure(FailureKind.INCOMPATIBLE) }
            }
            lock.withLock {
                ensureSameSession(access)
                mutable.value = mutable.value.let { it.copy(user = it.user?.copy(username = user.username), requiredUsername = null) }
            }
            UsernameChoice.Saved(user.username)
        } catch (failure: ApiFailure) {
            when {
                failure.code == "invalid_username" -> UsernameChoice.Invalid
                failure.code == "username_taken" -> UsernameChoice.Taken
                failure.code == "username_change_not_required" -> UsernameChoice.NotRequired
                sent && failure.status !in 400..499 -> UsernameChoice.Unknown
                else -> UsernameChoice.Failed(failure)
            }
        }
    }

    private suspend fun begin(phase: SessionPhase, allowed: (SessionState) -> Boolean = { true }): Runtime? = lock.withLock {
        val active = runtime ?: return@withLock null
        val current = mutable.value
        if (current.phase != phase || current.busy || active.csrf == null || current.refreshRequired ||
            clock.millis() < current.retryAtMillis || !allowed(current)) return@withLock null
        mutable.value = current.copy(busy = true, error = null)
        active
    }

    private suspend fun bootstrap(active: Runtime) {
        try {
            val current = lock.withLock {
                if (runtime !== active) false else { active.bootstrapActive = true; true }
            }
            if (!current) return
            val reply = active.api.bootstrap()
            // #426: the reply is applied whole. Ending this session from inside (invalidate clears `runtime`, which
            // cancels this runtime's scope and so this very bootstrap) must not stop its own teardown halfway; an outside
            // retirement is still seen through the `runtime !== active` fence once the lock is free.
            withContext(NonCancellable) { lock.withLock {
                if (runtime !== active) return@withLock
                val previousId = active.expectedUserId ?: mutable.value.user?.id
                if (previousId != null && reply.user?.id != previousId) {
                    invalidate(active, ApiFailure(FailureKind.EXPIRED))
                    return@withLock
                }
                active.csrf = reply.csrfToken
                val signUp = reply.pendingSignUp.takeIf { reply.user == null && active.expectSignUp }
                val signUpOver = signUp == null && reply.user == null && mutable.value.pendingSignUp != null
                if (signUpOver) active.expectSignUp = false
                mutable.value = mutable.value.copy(
                    phase = when { reply.user == null -> SessionPhase.ANONYMOUS; reply.user.guest -> SessionPhase.GUEST; else -> SessionPhase.AUTHENTICATED },
                    user = reply.user,
                    public = reply.publicSession(), busy = true, refreshRequired = false,
                    error = if (signUpOver) ApiFailure(FailureKind.HTTP, code = "oidc_sign_up_expired") else null,
                    pendingSignUp = signUp,
                    browser = mutable.value.browser.takeIf { active.browser != null && it?.purpose?.signedIn == (reply.user != null) },
                    authFlow = when { signUp != null -> AuthFlow.REGISTER; signUpOver -> AuthFlow.SIGN_IN; else -> mutable.value.authFlow },
                    chatPolicy = if (reply.user == null || reply.ignoredUserIds == null) null else
                        ChatPolicy(reply.ignoredUserIds.toSet(), reply.mutedEverywhere, reply.preferences ?: DisplayPreferences()),
                    registrationMayHaveSucceeded = if (reply.user != null) false else mutable.value.registrationMayHaveSucceeded,
                    privacy = reply.privacy.takeIf { reply.user != null },
                    shareTyping = reply.shareTyping.takeIf { reply.user != null },
                    attachmentPolicy = if (reply.user != null && !reply.user.guest) reply.attachmentPolicy
                        else AttachmentPolicy.Unavailable,
                    uploadsAllowed = when { reply.user == null -> null; reply.user.guest -> false; else -> reply.uploadsAllowed },
                    webPush = if (reply.user != null && !reply.user.guest) reply.webPush else io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unavailable,
                    installationName = io.github.thiesi.chitchat.core.network.installationName(reply.application),
                    updateRequired = reply.discovery?.let { needsServerUpdate(it, member = reply.user != null && !reply.user.guest) } ?: false,
                    rules = reply.rules.takeIf { reply.user != null },
                    recoveryKey = if (reply.user != null) reply.recoveryKey else io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Unknown,
                    rulesRefused = false,
                    reportedVersion = displayedServerVersion(reply.discovery?.version),
                    bootstrapSequence = mutable.value.bootstrapSequence + 1,
                    signInPlacesOffered = reply.signInPlacesOffered && reply.user != null && !reply.user.guest,
                    authenticatorOffered = reply.authenticatorOffered && reply.user != null && !reply.user.guest,
                    requiredUsername = reply.requiredUsername.takeIf { reply.user != null && !reply.user.guest },
                    guestStart = when {
                        reply.user != null -> GuestStart.IDLE
                        mutable.value.guestStart == GuestStart.UNKNOWN -> GuestStart.NOT_STARTED
                        else -> mutable.value.guestStart
                    },
                    visitEnds = reply.visitEnds.takeIf { reply.user?.guest == true },
                    // The same sign-in still works, so a change whose answer was lost never happened.
                    passwordUnconfirmed = mutable.value.passwordUnconfirmed && reply.user == null,
                )
                active.bootstrapActive = false
                persist(active, reply.user)
            } }
        } catch (failure: ApiFailure) {
            // The same for a refusal: a 401 ends the session from inside this bootstrap (see above).
            withContext(NonCancellable) { failed(active, failure, keepToken = true) }
        }
        catch (cancelled: CancellationException) {
            // Only the runtime's retirement reaches here now (#426: callers never cancel a shared bootstrap); kept fenced.
            withContext(NonCancellable) { lock.withLock {
                if (runtime === active) {
                    val current = mutable.value
                    // Headers/cookies may already have arrived. Rebootstrap before using CSRF,
                    // but never leave navigation cancellation holding the whole session busy.
                    active.csrf = null
                    active.bootstrapActive = false
                    mutable.value = current.copy(busy = false, refreshRequired = true,
                        shareTyping = null, attachmentPolicy = AttachmentPolicy.Unknown, webPush = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown,
                        phase = if (current.phase == SessionPhase.CONNECTING) SessionPhase.INVALIDATED else current.phase,
                        error = if (current.phase == SessionPhase.CONNECTING) current.error ?: ApiFailure(FailureKind.NETWORK) else current.error)
                }
            } }
            throw cancelled
        }
    }

    private suspend fun authenticated(active: Runtime, reply: AuthReply, registration: Boolean = false, reset: Boolean = false) = lock.withLock {
        if (runtime !== active) return@withLock
        active.csrf = reply.csrfToken
        active.browser = null
        active.expectSignUp = false
        mutable.value = mutable.value.copy(browser = null, pendingSignUp = null, browserInterrupted = false)
        if (reply.mfaRequired) {
            mutable.value = mutable.value.copy(phase = SessionPhase.PENDING_MFA, user = null, busy = true,
                pendingMfa = PendingMfa(reply.methods.filter { it in io.github.thiesi.chitchat.core.network.SUPPORTED_MFA_METHODS }.toSet(),
                    passkeyOffered = "passkey" in reply.methods && mutable.value.public?.passkeys == true),
                error = null, recoveryCodesRemaining = null, chatPolicy = null, privacy = null, shareTyping = null,
                uploadsAllowed = null, attachmentPolicy = AttachmentPolicy.Unknown, webPush = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown)
            persist(active, null)
        } else {
            active.signedInAt = clock.millis()
            active.expectedUserId = reply.user!!.id
            mutable.value = mutable.value.copy(phase = SessionPhase.AUTHENTICATED, user = reply.user, pendingMfa = null,
                busy = true, error = null, recoveryCodesRemaining = reply.recoveryCodesRemaining,
                chatPolicy = null, privacy = null, shareTyping = null, uploadsAllowed = null, attachmentPolicy = AttachmentPolicy.Unknown, webPush = io.github.thiesi.chitchat.core.push.WebPushDiscovery.Unknown,
                accountRestored = reply.restored, registrationMayHaveSucceeded = false, rules = reply.rules,
                requiredUsername = reply.requiredUsername,
                recoveryKey = reply.recoveryKeyStatus,
                registrationRecoveryKey = reply.registrationRecoveryKey.takeIf { registration || reset },
                recoveryKeyOrigin = if (reset) io.github.thiesi.chitchat.core.account.KeyOrigin.RESET else io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION,
                reset = ResetState(), passwordUnconfirmed = false, passwordChanged = null,
                // The key display is the only way to see it: a registration or reset without one, or a sign-in after an
                // ambiguous registration, may have left a key that never reached this phone. After an Unknown reset, only
                // a key created at or after that attempt's server time counts (TL, O4b); an earlier one means the reset
                // never committed, and unknown times show nothing.
                recoveryKeyUndelivered = when {
                    registration -> io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION.takeIf { reply.registrationRecoveryKey == null }
                    reset -> io.github.thiesi.chitchat.core.account.KeyOrigin.RESET.takeIf { reply.registrationRecoveryKey == null }
                    active.signInMayFollowUncertainRegistration -> io.github.thiesi.chitchat.core.account.KeyOrigin.REGISTRATION
                    active.signInMayFollowUncertainReset?.let {
                        io.github.thiesi.chitchat.core.account.resetKeyCreatedSince(reply.recoveryKeyStatus, it.serverDate) } == true -> io.github.thiesi.chitchat.core.account.KeyOrigin.RESET
                    else -> null
                })
            // Runtime memory only: cleared by this (or any) completed authentication, by sign-out (the runtime is
            // replaced) and by process death. Never in session state, saved state, the vault or a log.
            active.uncertainRegistration = null
            active.signInMayFollowUncertainRegistration = false
            active.uncertainReset = null
            active.signInMayFollowUncertainReset = null
            active.pendingReset = null
            persist(active, reply.user)
        }
    }

    private suspend fun persist(active: Runtime, user: SessionUser?, finishOperation: Boolean = true) {
        // Called under lock: a late save cannot run after logout/server change.
        val person = user?.takeIf { !it.guest }
        if (person != null && active.signedInAt == null) active.signedInAt = clock.millis()
        try { withContext(Dispatchers.IO) {
            if (user?.guest == true) push.guestSession(active.server.value, user.id)
            else push.sessionChanged(active.server.value, person?.id, person?.let { active.signedInAt })
        } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Push state never decides the session. */ }
        try {
            if (user?.guest == true) {
                // A visit is never stored. This runs after every success, so the vault is cleared once per runtime.
                active.lastValidatedAt = clock.millis()
                if (active.signedInAt == null) active.signedInAt = active.lastValidatedAt
                active.expectedUserId = user.id
                if (!active.visitCleared) { active.stored = null; vault.clear(); active.visitCleared = true }
            } else if (user == null) { active.stored = null; vault.clear() } else {
                val now = clock.millis()
                if (active.signedInAt == null) active.signedInAt = now
                active.lastValidatedAt = now
                active.expectedUserId = user.id
                val cookies = active.api.savedCookies()
                if (cookies.isEmpty()) throw IOException("No restorable session cookie")
                val next = SavedSession(active.server.value, user.id, cookies, active.signedInAt!!, now)
                val stored = active.stored
                // #438: this runs under the session lock after every success, and a save encrypts and syncs to disk. An
                // unchanged sign-in is saved again only to keep its last use current, at most once an hour.
                if (stored == null || !next.sameSignIn(stored)) {
                    active.stored = null
                    vault.save(next)
                    active.stored = next
                } else if (kotlin.math.abs(now - stored.lastValidatedAt) >= LAST_USE_SAVE_MS) {
                    // The stored copy still restores this sign-in, so a failure here keeps it: no warning, no clearing.
                    try { vault.save(next); active.stored = next } catch (_: IOException) { }
                }
            }
            mutable.value = mutable.value.copy(storageWarning = false, busy = if (finishOperation) false else mutable.value.busy)
        } catch (_: IOException) {
            active.stored = null
            try { vault.clear() } catch (_: IOException) { /* Warning stays visible. */ }
            mutable.value = mutable.value.copy(storageWarning = true, busy = if (finishOperation) false else mutable.value.busy)
        }
    }

    /**
     * A capability for one reauthorized runtime, not a second cookie/session manager. Closed to a guest unless the caller
     * opts in with [guests], as each endpoint does on the server (`requireUserOrGuest`).
     */
    internal suspend fun openAccess(expected: SessionState = mutable.value, guests: Boolean = false): SessionAccess = lock.withLock {
        val current = mutable.value
        // The default is captured before waiting for the vault/state lock. Never upgrade an
        // operation queued for one identity into a replacement account/session capability.
        if (current.server != expected.server || current.generation != expected.generation ||
            current.phase != expected.phase || current.user?.id != expected.user?.id ||
            current.user?.sessionVersion != expected.user?.sessionVersion)
            throw CancellationException("Session changed before access")
        val active = runtime ?: throw ApiFailure(FailureKind.EXPIRED)
        if (current.user == null || !(current.phase == SessionPhase.AUTHENTICATED || guests && current.phase == SessionPhase.GUEST))
            throw ApiFailure(FailureKind.EXPIRED)
        // #449: bootstrapActive and policyChanging are only ever true while state.busy is, so this refusal always ends in a
        // busy=false state; a background sync waits for it instead of showing a false error.
        // #442: still connecting (session_not_ready), never "expired": nothing was sent and nothing has expired.
        if (current.busy || active.bootstrapActive || active.policyChanging) throw busyRefusal()
        // #428: a flagged session is the app's own refusal naming why (storage, a needed refresh), never "expired". Before
        // the token check: failLocked clears the token whenever it sets refreshRequired.
        if (current.refreshRequired) throw current.flagRefusal()
        // #442: not reached in practice (a cleared token always comes with refreshRequired, refused above); if it is, it's
        // the same not-ready refusal, without sessionBusy since no update is running that a sync could wait for.
        if (active.csrf == null) throw ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)
        // P-182: against a server that needs an update nothing NEW starts. Work that already holds access finishes under
        // its own rules (a POST is never cancelled); Check again is the ordinary refresh bootstrap.
        if (current.updateRequired) throw ApiFailure(FailureKind.INCOMPATIBLE)
        if (!active.withinLifetime(clock.millis())) {
            invalidate(active, ApiFailure(FailureKind.EXPIRED))
            throw ApiFailure(FailureKind.EXPIRED)
        }
        if (current.storageWarning) throw current.flagRefusal()
        if (clock.millis() < current.retryAtMillis) throw ApiFailure(FailureKind.HTTP, 429,
            retryAfterSeconds = (current.retryAtMillis - clock.millis() + 999) / 1000)
        SessionAccess(current.generation, current.user.id, current.user.sessionVersion, active.api, active.csrf!!)
    }

    /** Fresh policy/CSRF through ordinary bootstrap, still bound to the caller's original identity. */
    internal suspend fun refreshedAccess(expected: SessionState = mutable.value, guests: Boolean = false): SessionAccess {
        val before = mutable.value.bootstrapSequence
        // #426: a bootstrap already running is joined (openAccess refuses while it runs), so concurrent callers share one
        // session read; otherwise this caller starts one. Either way it's the runtime's, and cancelling only ends this wait.
        val running = lock.withLock { runtime?.bootstrapJob?.takeIf { it.isActive } }
        val ran = if (running != null) { join(running); true } else refreshFor(openAccess(expected, guests))
        withTimeoutOrNull(30_000) { state.first {
            !it.busy || it.generation != expected.generation || it.user?.id != expected.user?.id ||
                it.user?.sessionVersion != expected.user?.sessionVersion
        } } ?: throw ApiFailure(FailureKind.TIMEOUT)
        // #428: a changed identity still cancels (openAccess below); a flag on the same session is the typed refusal.
        mutable.value.let { if ((it.refreshRequired || it.storageWarning) && it.generation == expected.generation &&
            it.user?.id == expected.user?.id && it.user?.sessionVersion == expected.user?.sessionVersion) throw it.flagRefusal() }
        val access = openAccess(expected, guests)
        // A session read that failed in transit keeps the session usable (#426), but this caller asked for fresh policy.
        mutable.value.let { if (ran && it.bootstrapSequence == before) throw it.error ?: ApiFailure(FailureKind.TIMEOUT) }
        return access
    }

    /**
     * #447: an invalidation sync's access (an event, the periodic tick, a reconcile hint, the reload after a confirmed write).
     * It joins a bootstrap already running and reads the policy that bootstrap leaves, but never starts one, so a live
     * conversation doesn't re-read session.php (busy, "Updating…", Send disabled) every time something arrives. A flagged
     * session refuses exactly as [refreshedAccess] does. A csrf == null session always carries refreshRequired (every
     * place that clears it sets the flag in the same step: the cancelled bootstrap, failed(), an interrupted policy write,
     * an uncertain reset cancel), so it refuses here and on [refreshedAccess] alike until an ordinary refresh heals it.
     * Fresh policy comes from entry, explicit reads, the foreground return (ON_START) and the coordinator's one refresh
     * per failed reconnect.
     */
    internal suspend fun joinedAccess(expected: SessionState = mutable.value, guests: Boolean = false): SessionAccess {
        val running = lock.withLock { runtime?.bootstrapJob?.takeIf { it.isActive } }
        if (running != null) {
            join(running)
            withTimeoutOrNull(30_000) { state.first {
                !it.busy || it.generation != expected.generation || it.user?.id != expected.user?.id ||
                    it.user?.sessionVersion != expected.user?.sessionVersion
            } } ?: throw ApiFailure(FailureKind.TIMEOUT)
        }
        mutable.value.let { if ((it.refreshRequired || it.storageWarning) && it.generation == expected.generation &&
            it.user?.id == expected.user?.id && it.user?.sessionVersion == expected.user?.sessionVersion) throw it.flagRefusal() }
        return openAccess(expected, guests)
    }

    internal fun ensureCurrent(access: SessionAccess) {
        ensureSameSession(access)
        val current = mutable.value
        if (current.refreshRequired || current.storageWarning) throw CancellationException("Session is no longer current")
    }

    /**
     * #428: the caller's identity only (generation, phase, account, session version). A refresh or storage flag set while
     * a request was out doesn't change who the result belongs to.
     */
    private fun ensureSameSession(access: SessionAccess) {
        val current = mutable.value
        if (current.generation != access.generation || !current.signedIn ||
            current.user?.id != access.userId || current.user.sessionVersion != access.sessionVersion)
            throw CancellationException("Session is no longer current")
    }

    /** One explicit preference POST, serialized against bootstrap without holding a network lock. */
    internal suspend fun setTypingPreference(shared: Boolean, expected: SessionState = mutable.value): Boolean {
        val access = openAccess(expected)
        val active = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            // #442: before the try, so the finally below never runs for it; nothing was sent.
            if (mutable.value.busy || active.bootstrapActive || active.policyChanging) throw busyRefusal()
            active.policyChanging = true
            mutable.value = mutable.value.copy(busy = true, shareTyping = null)
            active
        }
        var confirmed: Boolean? = null
        var interrupted = false
        try {
            val result = authorized(access) { setTypingPreference(shared, access.csrf) }
            confirmed = result
            return result
        } catch (cancelled: CancellationException) {
            interrupted = true
            throw cancelled
        } finally {
            withContext(NonCancellable) { lock.withLock {
                if (runtime === active) {
                    active.policyChanging = false
                    if (interrupted) active.csrf = null
                    mutable.value = mutable.value.copy(busy = false, shareTyping = confirmed,
                        refreshRequired = mutable.value.refreshRequired || interrupted)
                }
            } }
        }
    }

    /**
     * The account's date format and clock: one POST, serialized against bootstrap. The old choice stays in place until the
     * server confirms the new one. Choosing again is harmless, so only a cancelled request asks for a session read.
     */
    internal suspend fun setDisplayPreferences(value: DisplayPreferences, expected: SessionState): DisplayPreferences {
        val access = openAccess(expected)
        val active = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            if (mutable.value.busy || active.bootstrapActive || active.policyChanging) throw busyRefusal()
            if (mutable.value.chatPolicy == null) throw ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)
            active.policyChanging = true
            mutable.value = mutable.value.copy(busy = true)
            active
        }
        var confirmed: DisplayPreferences? = null
        var interrupted = false
        try {
            return authorized(access) { setDisplayPreferences(value, access.csrf) }.also { confirmed = it }
        } catch (cancelled: CancellationException) {
            interrupted = true
            throw cancelled
        } finally {
            withContext(NonCancellable) { lock.withLock {
                if (runtime === active) {
                    active.policyChanging = false
                    if (interrupted) active.csrf = null
                    val policy = mutable.value.chatPolicy
                    val saved = confirmed
                    mutable.value = mutable.value.copy(busy = false,
                        chatPolicy = if (policy != null && saved != null) ChatPolicy(policy.ignoredUserIds, policy.mutedEverywhere, saved) else policy,
                        refreshRequired = mutable.value.refreshRequired || interrupted)
                }
            } }
        }
    }

    /** Apply the returned complete list, not a local toggle; never race bootstrap or replay a POST. */
    internal suspend fun setIgnored(userId: Long, ignored: Boolean, expected: SessionState): Set<Long> {
        val access = openAccess(expected, guests = true)
        if (userId <= 0 || userId == access.userId) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val active = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            // #442: before the try, so the finally below never runs for it; nothing was sent.
            if (mutable.value.busy || active.bootstrapActive || active.policyChanging) throw busyRefusal()
            // #442 (TL): reachable only as a race past IgnorePersonViewModel's own chatPolicy != null gate. Nothing was
            // sent; still connecting (the next bootstrap brings the policy), without sessionBusy.
            if (mutable.value.chatPolicy == null) throw ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_NOT_READY)
            active.policyChanging = true
            mutable.value = mutable.value.copy(busy = true)
            active
        }
        var confirmed: Set<Long>? = null
        var interrupted = false
        // #442: authorized's own refusal before the request (a flag set since openAccess). Nothing was sent, so the list
        // is as confirmed as it was and no refresh is forced; a server refusal keeps M4c3a's explicit-GET rule.
        var refusedLocally = false
        try {
            val result = authorized(access) { setIgnored(userId, ignored, access.csrf) }
            confirmed = result
            return result
        } catch (cancelled: CancellationException) {
            interrupted = true
            throw cancelled
        } catch (failure: ApiFailure) {
            refusedLocally = failure.isLocalRefusal()
            throw failure
        } finally {
            withContext(NonCancellable) { lock.withLock {
                if (runtime === active) {
                    active.policyChanging = false
                    if (interrupted) active.csrf = null
                    val policy = mutable.value.chatPolicy
                    mutable.value = mutable.value.copy(busy = false,
                        chatPolicy = if (confirmed != null && policy != null)
                            ChatPolicy(confirmed, policy.mutedEverywhere, policy.display) else policy,
                        refreshRequired = mutable.value.refreshRequired || (confirmed == null && !refusedLocally))
                }
            } }
        }
    }

    /** The key display confirmed "I've saved it" (or closed): the registration key is dropped from memory. */
    override suspend fun dropRegistrationRecoveryKey(expected: SessionState) = lock.withLock {
        val current = mutable.value
        if (current.generation == expected.generation && current.user?.id == expected.user?.id)
            mutable.value = current.copy(registrationRecoveryKey = null)
    }

    /** "Password changed" was read. */
    internal suspend fun dismissPasswordChanged(expected: SessionState) = lock.withLock {
        val current = mutable.value
        if (current.generation == expected.generation) mutable.value = current.copy(passwordChanged = null)
    }

    /** "Didn't reach this phone" was acted on or no longer applies. */
    internal suspend fun clearRecoveryKeyUndelivered(expected: SessionState) = lock.withLock {
        val current = mutable.value
        if (current.generation == expected.generation && current.user?.id == expected.user?.id)
            mutable.value = current.copy(recoveryKeyUndelivered = null)
    }

    /** See [io.github.thiesi.chitchat.core.account.AccountAccess.recoveryKeyAfterRefresh]. */
    internal suspend fun recoveryKeyAfterRefresh(access: SessionAccess): io.github.thiesi.chitchat.core.account.RecoveryKeyStatus? {
        val before = mutable.value.bootstrapSequence
        refreshFor(access)
        val now = mutable.value
        return now.recoveryKey.takeIf { now.generation == access.generation && now.user?.id == access.userId &&
            now.bootstrapSequence > before && now.error == null && !now.refreshRequired }
    }

    /**
     * A confirmed Generate or Replace: the status shows the new key's date (the key itself never enters state). #428: the
     * server has already rotated the key, so a refresh or storage flag set meanwhile must not drop the one-shot key; only
     * a different identity does (never shown to a replaced or signed-out session). Memory only, no vault write.
     */
    internal suspend fun recoveryKeyCreated(access: SessionAccess, createdAt: String) = lock.withLock {
        ensureSameSession(access)
        mutable.value = mutable.value.copy(recoveryKey = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, createdAt),
            recoveryKeyUndelivered = null)
    }

    /** #428: the server consumed the code; its confirmed count is kept under a flag too (memory only, no vault write). */
    internal suspend fun recoveryConsumed(access: SessionAccess, remaining: Int) = lock.withLock {
        ensureSameSession(access)
        mutable.value = mutable.value.copy(recoveryCodesRemaining = remaining)
    }

    /** False while a password change is in flight: the server ends the old sign-in as part of it, and its answer decides. */
    internal suspend fun invalidateFromRealtime(access: SessionAccess, elsewhere: Boolean = false): Boolean = lock.withLock {
        ensureCurrent(access)
        if (passwordMarker != null) return@withLock false
        runtime?.let { invalidate(it, ApiFailure(FailureKind.EXPIRED, code = SESSION_REVOKED.takeIf { elsewhere }), told = true) }
        true
    }

    /**
     * Change password (`password.php`): one POST, never resent, and once started it settles even if the caller is gone.
     *
     * The server ends every sign-in of the account and answers with a new one, so the request runs on its own client with
     * a copy of this session's cookies: nothing that ends the old session (its live stream, a late 401) can cancel it, and
     * no late answer on the old client can overwrite the new cookie. On success that client becomes the session, under a
     * new generation like any sign-in. A session read first makes "you're offline" definite, with nothing sent.
     *
     * When the answer is lost, one session read on the old client settles it: the old sign-in still works (not changed), or
     * the session ends with [SessionState.passwordUnconfirmed] set, or it stays unknown until the next read succeeds.
     */
    internal suspend fun changePassword(access: SessionAccess, current: String, next: String): PasswordChange =
        passwordChange(renewSignIn(access, setOf("invalid_current_password", "weak_password"), Renewal.PASSWORD_CHANGED) { changePassword(current, next, it) })

    /** The first password of an account that has none. A `403 step_up_required` is thrown for `withStepUp`. */
    internal suspend fun setPassword(access: SessionAccess, next: String): PasswordChange =
        renewSignIn(access, setOf("step_up_required", "weak_password"), Renewal.PASSWORD_SET) { changePassword("", next, it) }.let {
            if (it is SignInRenewal.Refused && it.failure.code == "step_up_required") throw it.failure
            passwordChange(it)
        }

    private fun passwordChange(renewal: SignInRenewal): PasswordChange =
        when (renewal) {
            SignInRenewal.Renewed -> PasswordChange.Changed
            SignInRenewal.NotChanged -> PasswordChange.NotChanged
            SignInRenewal.Unknown -> PasswordChange.Unknown
            is SignInRenewal.Refused -> when (renewal.failure.code) {
                "invalid_current_password" -> PasswordChange.WrongCurrentPassword
                "weak_password" -> PasswordChange.WeakPassword
                else -> PasswordChange.Failed(renewal.failure)
            }
        }

    /** `account/mfa/disable.php`; a `403 step_up_required` is thrown for `withStepUp` (nothing changed yet). */
    internal suspend fun turnOffTwoStep(access: SessionAccess): SignInRenewal =
        renewSignIn(access, setOf("step_up_required", "mfa_required_by_policy"), Renewal.TWO_STEP_OFF) { turnOffTwoStep(it) }.also {
            if (it is SignInRenewal.Refused && it.failure.code == "step_up_required") throw it.failure
        }

    private enum class Renewal { PASSWORD_CHANGED, PASSWORD_SET, TWO_STEP_OFF }

    /** [changePassword]'s exchange. [definite] refusals belong to the request and never touch the session. */
    private suspend fun renewSignIn(access: SessionAccess, definite: Set<String>, kind: Renewal,
        send: suspend SessionHttp.(String) -> AuthReply): SignInRenewal = withContext(NonCancellable) {
        val marker = Any()
        val (active, fresh) = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            if (mutable.value.busy || active.bootstrapActive || active.policyChanging) throw busyRefusal()
            if (active.csrf != access.csrf) throw CancellationException("Session token changed")
            val fresh = Runtime(active.server, http(active.server))
            if (!fresh.api.restoreCookies(active.api.savedCookies())) {
                fresh.api.close()
                throw ApiFailure(FailureKind.INCOMPATIBLE)
            }
            active.policyChanging = true
            passwordMarker = marker
            mutable.value = mutable.value.copy(busy = true)
            active to fresh
        }
        val csrf = try {
            val read = fresh.api.bootstrap()
            if (read.user?.id != access.userId || read.user.sessionVersion != access.sessionVersion)
                throw ApiFailure(FailureKind.HTTP, 401, "authentication_required")
            read.csrfToken
        } catch (failure: ApiFailure) { return@withContext passwordNotSent(active, fresh, marker, failure) }
        val reply = try {
            fresh.api.send(csrf).also {
                if (it.user?.id != access.userId) throw ApiFailure(FailureKind.INCOMPATIBLE)
            }
        } catch (failure: ApiFailure) {
            // The server answers every refusal before it commits (AuthService::changePassword); anything else may have committed.
            if (failure.status in 400..499) {
                passwordNotSent(active, fresh, marker, failure.takeUnless { it.code in definite })
                return@withContext SignInRenewal.Refused(failure)
            }
            return@withContext renewalUnknown(active, fresh, marker, password = kind != Renewal.TWO_STEP_OFF)
        }
        val bootstrap = lock.withLock {
            if (passwordMarker !== marker) return@withLock null // Signed out or connected elsewhere meanwhile.
            passwordMarker = null
            val before = mutable.value
            val pushStopped = try { withContext(Dispatchers.IO) { push.stopsForGood() } } catch (_: Exception) { false }
            active.api.close()
            runtime = fresh
            watchRulesRefusals(fresh)
            generation++
            fresh.csrf = reply.csrfToken
            fresh.signedInAt = clock.millis()
            fresh.expectedUserId = reply.user!!.id
            mutable.value = SessionState(active.server, generation, SessionPhase.AUTHENTICATED, user = reply.user,
                public = before.public, busy = true, installationName = before.installationName,
                passwordChanged = PasswordChangedNotice(pushStopped, twoStepOff = kind == Renewal.TWO_STEP_OFF, firstPassword = kind == Renewal.PASSWORD_SET))
            persist(fresh, reply.user, finishOperation = false)
            launchBootstrap(fresh)
        }
        if (bootstrap == null) try { fresh.api.sendLogout(fresh.api.logoutRequest(reply.csrfToken)) } // Nobody holds the new sign-in.
            catch (_: ApiFailure) { } finally { fresh.api.close() }
        join(bootstrap)
        SignInRenewal.Renewed
    }

    /** Nothing changed: the old session carries on, or ends when [failure] says it's over. */
    private suspend fun passwordNotSent(active: Runtime, fresh: Runtime, marker: Any, failure: ApiFailure?): SignInRenewal {
        fresh.api.close()
        lock.withLock {
            if (passwordMarker === marker) passwordMarker = null
            if (runtime === active) {
                active.policyChanging = false
                mutable.value = mutable.value.copy(busy = false)
                if (failure != null && (failure.status == 401 || failure.status == 429 || failure.status == 503 || failure.code == "csrf_failed" ||
                        failure.kind == FailureKind.REDIRECT)) failLocked(active, failure)
            }
        }
        return SignInRenewal.Refused(failure ?: ApiFailure(FailureKind.HTTP))
    }

    private suspend fun renewalUnknown(active: Runtime, fresh: Runtime, marker: Any, password: Boolean): SignInRenewal {
        fresh.api.close()
        var before = 0L
        val check = lock.withLock {
            if (passwordMarker !== marker) return SignInRenewal.Unknown
            passwordMarker = null
            before = mutable.value.bootstrapSequence
            if (password) mutable.value = mutable.value.copy(passwordUnconfirmed = true)
            if (runtime !== active) return SignInRenewal.Unknown // Already ended; the sign-in form says the rest.
            active.policyChanging = false
            launchBootstrap(active)
        }
        join(check)
        return lock.withLock {
            if (runtime === active && mutable.value.bootstrapSequence > before && !mutable.value.passwordUnconfirmed) SignInRenewal.NotChanged
            else SignInRenewal.Unknown
        }
    }

    /**
     * [budget] (#323) opts a call site into its server policy's own limiter. Its `429 rate_limited` stays with that
     * policy: no session-wide wait, and while the server's wait runs the same policy is refused locally (a typed 429
     * with [ApiFailure.localGate], no request). An unknown wait sets no gate. Every other failure, a proxy's 429 included,
     * takes the unchanged session-wide path; so does everything from a call site without a budget.
     *
     * [decoration] is for a picture beside a name only: a 429 or 503 for it, whoever sent it, sets no session-wide wait and
     * no error, because a missing picture mustn't hold up a message. The caller must pause by itself. A 401, a redirect and
     * everything else are handled as for any other call.
     */
    internal suspend fun <T> authorized(access: SessionAccess, budget: RateBudget? = null,
        alsoGatedBy: RateBudget? = null, decoration: Boolean = false, operation: suspend SessionHttp.() -> T): T {
        var sentWith: String? = null
        lock.withLock {
            // #428: a changed identity cancels (account scoping); a flag set on the same session since openAccess is the
            // typed local refusal, so the caller's line names why and its write is definitely not sent.
            ensureSameSession(access)
            mutable.value.let { if (it.refreshRequired || it.storageWarning) throw it.flagRefusal() }
            val active = runtime ?: throw CancellationException("Session retired")
            if (!active.withinLifetime(clock.millis())) {
                invalidate(active, ApiFailure(FailureKind.EXPIRED))
                throw ApiFailure(FailureKind.EXPIRED)
            }
            // The browser's answer is replacing this session's ID and token: nothing was sent, and the caller opens access
            // again once it's in. The same for one that holds the token from before.
            if (active.replacingSession || active.csrf != null && active.csrf != access.csrf) throw busyRefusal()
            sentWith = access.csrf
            // #442 (b), kept by design (TL 2026-12-10): this stays a cancellation. Within this lock the flag refusal
            // above runs first, and every in-app clear of the token sets refreshRequired with it (bootstrap cancellation,
            // setTypingPreference, setIgnored, failLocked), so a cleared token is refused there, typed and definite. A
            // refresh refills the same token: the server keeps one per session and replaces it only on sign-in, sign-out,
            // MFA and the like (ChitChat v3.10.0 b2791a0, SessionManager::csrfToken, read from the read-only checkout),
            // which change the session version, so ensureSameSession cancels first. Reaching this line would take a new
            // token for one identity with no flag, which the server doesn't produce; a typed refusal here would surface on
            // a dozen silent background paths for no reachable case.
            if (active.csrf != access.csrf) throw CancellationException("Session token changed")
            if (clock.millis() < mutable.value.retryAtMillis) throw ApiFailure(FailureKind.HTTP, 429,
                retryAfterSeconds = (mutable.value.retryAtMillis - clock.millis() + 999) / 1000)
            // #323b3: [alsoGatedBy] first (a policy the server consumes before [budget], such as room_send before
            // room_broadcast_mention), so its wait takes precedence; a server 429 is still recorded under [budget].
            for (gate in listOfNotNull(alsoGatedBy, budget)) active.budgets[gate]?.let { wait ->
                val left = wait.untilElapsed - elapsed()
                if (wait.generation != access.generation || wait.userId != access.userId || left <= 0) {
                    active.budgets.remove(gate)
                    mutable.value = mutable.value.copy(rateWaits = mutable.value.rateWaits - gate)
                }
                else throw ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = (left + 999) / 1000,
                    localGate = true, gatedBudget = gate)
            }
        }
        try {
            val result = access.api.operation()
            lock.withLock {
                // #428: the server confirmed this call, so its result is returned whenever the identity is unchanged, even
                // if another call flagged the session meanwhile (a csrf_failed, a vault failure). Dropping it would leave a
                // delivered message's draft behind with no marker, and a second Send would post it twice. The flag stays
                // set; only a flagged session isn't persisted. A changed identity still drops the result (account scoping).
                ensureSameSession(access)
                val active = runtime ?: throw CancellationException("Session retired")
                if (!mutable.value.refreshRequired && !mutable.value.storageWarning)
                    persist(active, mutable.value.user, finishOperation = false)
            }
            return result
        } catch (failure: ApiFailure) {
            lock.withLock {
                if (mutable.value.generation != access.generation) throw CancellationException("Session retired")
                else {
                    val active = runtime
                    val budgeted = budget != null && failure.isServerRateBudget()
                    // The server's wait (already capped, Retry-After first) on the monotonic clock; unknown sets no gate.
                    if (budgeted && active != null) failure.retryAfterSeconds?.takeIf { it > 0 }?.let { seconds ->
                        val until = elapsed() + seconds * 1000
                        active.budgets[checkNotNull(budget)] = BudgetWait(access.generation, access.userId, until)
                        if (runtime === active) mutable.value = mutable.value.copy(
                            rateWaits = mutable.value.rateWaits + (budget to RateWait(until, access.generation, access.userId)))
                    }
                    // Resource validation/permission errors belong to that screen, not global logout.
                    // #426: a dropped connection or a timeout belongs to that screen too. No endpoint an ordinary call
                    // reaches rotates the session (only login, restore, register, reset, MFA, logout and close do, on their
                    // own paths), so the token stays valid: no refresh needed, nothing cleared, nothing resent.
                    // A password change in flight retires the old sign-in itself, so an old request's 401 isn't news.
                    val replacing = failure.status == 401 && passwordMarker != null
                    val skipped = decoration && (failure.status == 429 || failure.status == 503)
                    // Sent before a connected service or a confirmation replaced the session: the server refused it
                    // unread, and this sign-in is fine.
                    if (active != null && (failure.status == 401 || failure.code == "csrf_failed") &&
                        (active.replacingSession || active.csrf != null && active.csrf != sentWith)) throw busyRefusal()
                    // An operator's setting for browser sign-in or passkeys says nothing about the rest of the server.
                    val notHere = failure.browserProblem() == BrowserProblem.NOT_HERE || failure.passkeyProblem()?.lasting == true
                    if (active != null && !budgeted && !replacing && !skipped && !notHere && (failure.status == 401 || failure.status == 429 || failure.status == 503 ||
                            failure.code == "csrf_failed" || failure.kind == FailureKind.REDIRECT)) failLocked(active, failure)
                }
            }
            throw failure
        }
    }

    private suspend fun failed(active: Runtime, failure: ApiFailure, keepToken: Boolean = false) = lock.withLock {
        if (runtime === active) {
            active.bootstrapActive = false
            failLocked(active, failure, keepToken)
            if (runtime === active) mutable.value = mutable.value.copy(shareTyping = null)
        }
    }

    /**
     * [keepToken] (#426): a session read that failed in transit (a dropped connection, a timeout) after an earlier one
     * succeeded keeps that token; session.php rotates nothing the app still holds, so no refresh is needed. The first
     * connect and every sign-in, registration, reset, MFA and closure path keep the old rule.
     */
    private suspend fun failLocked(active: Runtime, failure: ApiFailure, keepToken: Boolean = false) {
        if (runtime !== active) return
        val current = mutable.value
        if ((failure.status == 401 && current.phase != SessionPhase.ANONYMOUS) ||
            failure.kind == FailureKind.INCOMPATIBLE || failure.kind == FailureKind.REDIRECT) {
            invalidate(active, failure)
            return
        }
        val transient = failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT)
        val needsRefresh = failure.code == "csrf_failed" ||
            (transient && !(keepToken && current.phase != SessionPhase.CONNECTING && active.csrf != null)) ||
            ((current.authFlow == AuthFlow.REGISTER || current.authFlow == AuthFlow.RESET) && current.busy && (failure.status ?: 0) >= 500 &&
                !failure.isTotpUnavailable()) // #436: definite, the reset stays usable

        if (needsRefresh) active.csrf = null
        mutable.value = current.copy(
            phase = if (current.phase == SessionPhase.CONNECTING) SessionPhase.INVALIDATED else current.phase,
            busy = false, error = failure, refreshRequired = needsRefresh,
            // #436: `503 totp_unavailable` sets no wait, so the recovery code stays usable at once.
            retryAtMillis = if (failure.status == 429 || (failure.status == 503 && !failure.isTotpUnavailable() &&
                    failure.browserProblem() != BrowserProblem.NOT_HERE))
                clock.millis() + (failure.retryAfterSeconds ?: 30) * 1000 else current.retryAtMillis,
        )
    }

    /** Also used for a server 200 whose user became null: expiry is not necessarily an HTTP 401. */
    /** [told]: the server ended this session on purpose, rather than the app finding it gone. */
    private suspend fun invalidate(active: Runtime, failure: ApiFailure?, closure: ClosureStateOverride? = null, told: Boolean = false) {
        if (runtime !== active) return
        val userId = mutable.value.user?.id ?: active.expectedUserId
        // A deletion in flight for this origin and account: its own forced_logout (or any ended session) waits for the
        // POST's result instead of showing plain sign-in. An Unknown deletion stays Unknown (an admin can force a logout
        // too), and every other outcome is fenced to its own origin and account (TL C1).
        val carried = closure?.state ?: closureMarker?.takeIf { it.origin == active.server.value && it.userId == userId }
            ?.let { io.github.thiesi.chitchat.core.account.ClosureState.Waiting(it.origin, it.userId) }
            ?: mutable.value.closure?.takeIf { it.origin == active.server.value && it.userId == userId }
        // Closing the client would cancel the deletion POST itself (it shares this runtime's client). While one is in
        // flight for this origin and account, everything else on the client is retired now (jar, every other call, no
        // new requests) and only the final shutdown waits for that POST to settle (TL C1, #296).
        if (closureMarker?.let { it.origin == active.server.value && it.userId == userId } == true) {
            active.api.retireExcept()
            closureClientToClose = active.api
        } else active.api.close()
        runtime = null
        generation++
        var storageWarning = false
        try { vault.clear() } catch (_: IOException) { storageWarning = true }
        // Local only: the session is gone.
        if (failure?.kind == FailureKind.EXPIRED && !told && carried == null) expirePush(active.server.value, userId)
        else retirePush(active.server.value, userId)
        mutable.value = SessionState(active.server, generation, SessionPhase.INVALIDATED,
            error = failure, storageWarning = storageWarning, closure = carried,
            passwordUnconfirmed = mutable.value.passwordUnconfirmed,
            endedVisit = mutable.value.user?.takeIf { it.guest }?.let { EndedVisit(it.username) })
    }

    /** A deletion outcome to set during teardown, replacing whatever would otherwise be carried. */
    private class ClosureStateOverride(val state: io.github.thiesi.chitchat.core.account.ClosureState)

    /**
     * Delete account (D1; account.md "Account closure"): one POST, never resent, through `withStepUp` (a live session's
     * `403 step_up_required` is rethrown for it). The server fires `forced_logout` before it destroys the session and
     * before this reply arrives, so the result is applied against an app-scoped marker (origin, account, attempt), never
     * against the generation, which may already have retired (TL C1). After a confirmed closure the ended-session teardown
     * runs with no network: the session is already gone, and the server deleted this account's push subscriptions.
     */
    internal suspend fun closeAccount(access: SessionAccess): io.github.thiesi.chitchat.core.account.ClosureResult {
        val marker = lock.withLock {
            ensureCurrent(access)
            val active = runtime ?: throw CancellationException("Session retired")
            if (active.csrf != access.csrf) throw CancellationException("Session token changed")
            if (clock.millis() < mutable.value.retryAtMillis) return io.github.thiesi.chitchat.core.account.ClosureResult.RateLimited(
                (mutable.value.retryAtMillis - clock.millis() + 999) / 1000)
            ClosureMarker(active.server.value, access.userId, ++closureAttempts).also { closureMarker = it }
        }
        var settled = false
        try {
            val result = try {
                closed(access, marker, access.api.closeAccount(access.csrf))
            } catch (failure: ApiFailure) {
                // A reply arrived: settled, even when a live session's step-up refusal is rethrown for withStepUp
                // (the server refused before committing, so it must never read as Unknown; review on #296).
                try { closureFailed(access, marker, failure) } finally { settled = true }
            }
            settled = true
            return result
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    // Cancelled after sending (genuine background or navigation, M2b2): it may have committed.
                    if (!settled) markClosureUnknown(access, marker)
                    if (closureMarker === marker) closureMarker = null
                    // A runtime retired meanwhile closes its client now that the POST has settled.
                    if (closureClientToClose === access.api) { access.api.close(); closureClientToClose = null }
                }
            }
        }
    }

    private suspend fun closed(access: SessionAccess, marker: ClosureMarker, finalizesAt: String) = lock.withLock {
        val scheduled = io.github.thiesi.chitchat.core.account.ClosureState.Scheduled(marker.origin, marker.userId, finalizesAt)
        val active = runtime
        if (active != null && mutable.value.generation == access.generation) invalidate(active, null, ClosureStateOverride(scheduled))
        else if (mutable.value.closure.matches(marker)) mutable.value = mutable.value.copy(closure = scheduled)
        io.github.thiesi.chitchat.core.account.ClosureResult.Closed(finalizesAt)
    }

    private suspend fun closureFailed(access: SessionAccess, marker: ClosureMarker, failure: ApiFailure): io.github.thiesi.chitchat.core.account.ClosureResult {
        val result = io.github.thiesi.chitchat.core.account.closureResult(failure)
        val stepUp = failure.status == 403 && failure.code == "step_up_required"
        lock.withLock {
            val active = runtime
            val live = active != null && mutable.value.generation == access.generation
            // The same session-wide effects as any authorized request (an ended session, a wait, a stale token).
            if (live && (failure.status == 401 || failure.status == 429 || failure.status == 503 || failure.code == "csrf_failed" ||
                    failure.kind in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.REDIRECT, FailureKind.INCOMPATIBLE)))
                failLocked(active!!, failure)
            val current = mutable.value
            when {
                // The session ended meanwhile: the result lands on the waiting marker.
                current.closure is io.github.thiesi.chitchat.core.account.ClosureState.Waiting && current.closure.matches(marker) ->
                    mutable.value = current.copy(closure = if (result == io.github.thiesi.chitchat.core.account.ClosureResult.Unknown)
                        io.github.thiesi.chitchat.core.account.ClosureState.Unknown(marker.origin, marker.userId)
                        else io.github.thiesi.chitchat.core.account.ClosureState.EndedWithRefusal(marker.origin, marker.userId, result))
                runtime != null && mutable.value.generation == access.generation && result == io.github.thiesi.chitchat.core.account.ClosureResult.Unknown ->
                    mutable.value = current.copy(closure = io.github.thiesi.chitchat.core.account.ClosureState.Unknown(marker.origin, marker.userId))
            }
        }
        if (stepUp && runtime != null && mutable.value.generation == access.generation) throw failure
        return result
    }

    /** Under the lock: a cancelled, sent deletion is Unknown, wherever the session now is (same origin and account only). */
    private fun markClosureUnknown(access: SessionAccess, marker: ClosureMarker) {
        val current = mutable.value
        val live = runtime != null && current.generation == access.generation
        if (live || (current.closure is io.github.thiesi.chitchat.core.account.ClosureState.Waiting && current.closure.matches(marker)))
            mutable.value = current.copy(closure = io.github.thiesi.chitchat.core.account.ClosureState.Unknown(marker.origin, marker.userId))
    }

    private fun io.github.thiesi.chitchat.core.account.ClosureState?.matches(marker: ClosureMarker) = this != null && origin == marker.origin && userId == marker.userId

    override suspend fun checkClosure() {
        val unknown = mutable.value.closure as? io.github.thiesi.chitchat.core.account.ClosureState.Unknown ?: return
        val live = lock.withLock { runtime != null && mutable.value.phase == SessionPhase.AUTHENTICATED }
        if (live) {
            // The ordinary session read. Still signed in: nothing changed. An anonymous reply or a 401 ends the session
            // (the teardown runs there) and keeps the Unknown, which becomes LikelyClosed below; a failed read stays Unknown.
            val before = mutable.value.bootstrapSequence
            refreshFor(null)
            lock.withLock {
                val now = mutable.value
                when {
                    now.phase == SessionPhase.AUTHENTICATED && now.user?.id == unknown.userId && now.bootstrapSequence > before &&
                        now.error == null -> mutable.value = now.copy(closure = io.github.thiesi.chitchat.core.account.ClosureState.NotClosed(unknown.origin, unknown.userId))
                    now.phase == SessionPhase.INVALIDATED && now.closure == unknown ->
                        mutable.value = now.copy(closure = io.github.thiesi.chitchat.core.account.ClosureState.LikelyClosed(unknown.origin, unknown.userId))
                }
            }
        } else {
            // The session already ended: an anonymous session read for this server is what Check can still do. connect()
            // replaces the session state (closure included), so the outcome is put back unconditionally, even when the
            // Check is cancelled or connect fails mid-way (TL, #300): an Unknown deletion never silently disappears.
            var read = false
            try { connect(selected); read = true }
            finally {
                withContext(NonCancellable) {
                    lock.withLock {
                        val now = mutable.value
                        // Only into this server's state, never another account's, and never over an outcome set meanwhile.
                        if (now.closure == null && now.server?.value == unknown.origin && (now.user == null || now.user.id == unknown.userId))
                            mutable.value = now.copy(closure = if (read && now.phase == SessionPhase.ANONYMOUS)
                                io.github.thiesi.chitchat.core.account.ClosureState.LikelyClosed(unknown.origin, unknown.userId) else unknown)
                    }
                }
            }
        }
    }

    override suspend fun dismissClosure() = lock.withLock { mutable.value = mutable.value.copy(closure = null) }

    override suspend fun signOut() {
        val pending = lock.withLock {
            val active = runtime
            val alreadyConfirmed = active == null && mutable.value.phase == SessionPhase.SIGNED_OUT &&
                !mutable.value.logoutUnconfirmed
            val csrf = active?.csrf
            // Local push cleanup happens now, offline or not; the revoke is prepared from the still-valid
            // runtime before its credentials are retired below.
            val revokeId = retirePush(active?.server?.value ?: selected?.value, mutable.value.user?.id ?: active?.expectedUserId)
            val revoke = if (active != null && csrf != null && revokeId != null) active.api.revokePushRequest(revokeId, csrf) else null
            val request = csrf?.let { active.api.logoutRequest(it) }
            passwordMarker = null
            active?.api?.close()
            runtime = null
            generation++
            var storageWarning = false
            try { vault.clear() } catch (_: IOException) { storageWarning = true }
            mutable.value = SessionState(selected, generation, SessionPhase.SIGNED_OUT,
                storageWarning = storageWarning, logoutUnconfirmed = !alreadyConfirmed, busy = request != null)
            if (active != null && request != null) PendingLogout(active, request, revoke, generation) else null
        } ?: return
        var confirmed = false
        try {
            coroutineScope {
                // Concurrent with logout, so the bounded logout wait is not extended. Logout also removes this
                // session's registrations on the server; the explicit revoke covers a failed logout, so a
                // logout failure is caught inside the scope and never cancels the revoke.
                pending.revoke?.let { revoke -> launch {
                    try { pending.runtime.api.sendRevokePush(revoke) } catch (_: ApiFailure) { /* Best effort. */ }
                } }
                confirmed = try { pending.runtime.api.sendLogout(pending.logout); true }
                    catch (_: ApiFailure) { false } // Local sign-out is immediate even without connectivity.
            }
        }
        catch (cancelled: CancellationException) { throw cancelled }
        finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (generation == pending.generation) mutable.value = mutable.value.copy(logoutUnconfirmed = !confirmed, busy = false)
                }
            }
        }
    }

    private class PendingLogout(val runtime: Runtime, val logout: okhttp3.Request, val revoke: okhttp3.Request?, val generation: Long)

    /**
     * The locally stored account (origin and user ID), read from the vault with no network and before any bootstrap; null
     * when none is stored. F5's start-up sweep uses it to delete other accounts' share copies (TL, 2026-11-20).
     */
    internal suspend fun storedAccount(): Pair<String, Long>? = lock.withLock {
        try { vault.read() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
    }?.let { it.origin to it.userId }

    /** Under the lock. Push cleanup never fails a sign-out; storage problems leave keys unreadable at worst. */
    private suspend fun expirePush(origin: String, userId: Long?) =
        try { withContext(Dispatchers.IO) { push.expired(origin, userId) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }

    /** Under the lock, as [expirePush]. */
    private suspend fun retirePush(origin: String?, userId: Long?): Long? =
        try { withContext(Dispatchers.IO) { push.retire(origin, userId) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }

    private fun SessionReply.publicSession() = PublicSession(registrationEnabled, providers,
        lockdown.copy(message = lockdown.message?.take(500)),
        io.github.thiesi.chitchat.core.network.accessibilityFeedbackUrl(accessibilityFeedback),
        io.github.thiesi.chitchat.core.policies.policyDiscovery(policies), guestVisitsOffered, browserSignInOffered,
        passkeys = appPasskeysOffered && this@SessionRepository.passkeys.supported,
        about = io.github.thiesi.chitchat.core.network.installationAbout(about, aboutLanguage))

    /** The account scope a request starts in; a refusal counts only if that exact scope is still the current one. */
    private data class RefusalScope(val generation: Long, val userId: Long)

    /** Refusal signals arrive on transport threads; they're applied under the lock, fenced to runtime, account and generation. */
    private val signals = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    private fun watchRulesRefusals(owner: Runtime) {
        owner.api.requestScope = {
            mutable.value.let { state -> state.user?.takeIf { state.signedIn }?.let { RefusalScope(state.generation, it.id) } }
        }
        fun refused(started: Any?, apply: (SessionState) -> SessionState) {
            if (started is RefusalScope) signals.launch {
                lock.withLock {
                    val state = mutable.value
                    if (runtime === owner && state.signedIn && state.generation == started.generation &&
                        state.user?.id == started.userId) mutable.value = apply(state)
                }
            }
        }
        owner.api.onRulesRefused = { started -> refused(started) { it.copy(rulesRefused = true, rulesRefusal = it.rulesRefusal + 1) } }
        owner.api.onUsernameRefused = { started -> refused(started) { it.copy(usernameRefusal = it.usernameRefusal + 1) } }
        // The server's own answer to this account's upload: what a re-read of session.php would say, applied at once.
        owner.api.onUploadTrustRefused = { started -> refused(started) { it.copy(uploadsAllowed = false) } }
    }

    /** A deletion in flight: origin, account and attempt only, never a session secret (TL C1). */
    private class ClosureMarker(val origin: String, val userId: Long, val attempt: Long)

    /** An Unknown reset attempt: the username and the server's `Date` from its challenge GET. No string form. */
    private class UncertainReset(val username: String, val serverDate: String?)

    /** A [RateBudget]'s known server wait (#323): memory only, per runtime, for one generation and account. */
    private class BudgetWait(val generation: Long, val userId: Long, val untilElapsed: Long)

    private class Runtime(val server: ServerAddress, val api: SessionHttp) {
        var csrf: String? = null
        /**
         * #323: per-policy waits. They die with the runtime (sign-out, server forget, replacement). A plain map: every
         * read and write is under [lock] (authorized's pre-check and its failure path), which never spans the network
         * call itself, so call sites on different dispatchers can't race.
         */
        val budgets = HashMap<RateBudget, BudgetWait>()
        /**
         * The username of a registration whose result was ambiguous (O4a). Unlike `registrationMayHaveSucceeded`, it
         * survives switching to the sign-in form; a later sign-in to that same username consumes it and marks the key
         * undelivered. Memory only, per runtime.
         */
        var uncertainRegistration: String? = null
        /** A sign-in to [uncertainRegistration]'s username is in progress (it may finish through MFA). */
        var signInMayFollowUncertainRegistration = false
        /** An Unknown reset (O4b): its username and server time. Memory only; cleared by any completed authentication. */
        var uncertainReset: UncertainReset? = null
        /** A sign-in to [uncertainReset]'s username is in progress. */
        var signInMayFollowUncertainReset: UncertainReset? = null
        /** The attempt behind a pending reset, so an uncertain MFA or cancel can mark it. */
        var pendingReset: UncertainReset? = null
        var resetChallenge: SessionHttp.ResetChallenge? = null
        var resetChallengeAt = 0L
        var resetProof: RegistrationProof? = null
        var resetProofDate: String? = null
        var resetProofAt = 0L
        var signedInAt: Long? = null
        var lastValidatedAt: Long? = null
        /** What the vault holds for this runtime, or null when nothing usable is stored (#438: save only a change). */
        var stored: SavedSession? = null
        var expectedUserId: Long? = null
        /** A guest visit cleared the vault in this runtime already. */
        var visitCleared = false
        var bootstrapActive = false
        /** The one shared bootstrap (#426), on [scope], which only this runtime's retirement cancels. */
        var bootstrapJob: Deferred<Unit>? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var policyChanging = false
        /** [finishSignedIn] is waiting for the answer that brings a new session ID and token. */
        var replacingSession = false
        fun settled() { replacingSession = false; policyChanging = false }
        /** The browser attempt that is waiting; its secrets are used once. */
        var browser: BrowserAttempt? = null
        /** A browser sign-in may have left a sign-up that needs its username. Otherwise the server's is an old one. */
        var expectSignUp = false
        var preparation = 0L
        var proof: RegistrationProof? = null
        var proofIssuedAt = 0L
        fun withinLifetime(now: Long): Boolean {
            val start = signedInAt ?: return false
            val last = lastValidatedAt ?: return false
            return withinSessionLifetime(start, last, now)
        }
    }
}

// No generated string representation for the captured CSRF/runtime capability.
internal class SessionAccess(val generation: Long, val userId: Long, val sessionVersion: Int,
    val api: SessionHttp, csrf: String) {
    /** Changes only when this access's own step in the browser replaced the session's token. */
    @Volatile var csrf: String = csrf
        internal set
}
