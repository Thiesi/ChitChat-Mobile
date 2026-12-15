package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.ResetState
import io.github.thiesi.chitchat.core.session.ResetSupport
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CompletableDeferred

/** UI-only fixture; no production fake or credential persistence. HTTP is tested separately. */
class TestSessions : SessionController {
    override val state = MutableStateFlow(SessionState())
    var failNextLogin = false
    var requireMfa = false
    /** #436: the pending sign-in's methods (names only, as SessionRepository keeps them); null keeps today's fixture. */
    var mfaMethods: Set<String>? = null
    /** #436: authenticator codes that reached this fake (a count only, never the code). */
    @Volatile var totps = 0
    /** #436: shapes the next authenticator answer (a refusal); by default it signs in. */
    var nextTotp: ((SessionState) -> SessionState)? = null
    /** The pending sign-in can use a passkey on this phone; how often one was asked for, and what it came to. */
    var passkeyOffered = false
    @Volatile var passkeys = 0
    var nextPasskey: ((SessionState) -> SessionState)? = null
    @Volatile var logins = 0
    var nextLoginCompletion: CompletableDeferred<Unit>? = null
    var recoveries = 0
    var registrationEnabled = false
    var failNextRegistration = false
    /** #426 B: the next register refuses with this failure, then a fresh check follows (READY), as SessionRepository does. */
    @Volatile var nextRegistrationFailure: ApiFailure? = null
    /** #426 B: the next prepare fails with this (FAILED, a new error object, as SessionRepository's failLocked). */
    @Volatile var nextPrepareFailure: ApiFailure? = null
    /** #445: prepares that ran (the fake's challenge GET); one refused inside the server's wait doesn't count. */
    @Volatile var prepares = 0
    /** #445: when set, a prepare stays PREPARING until completed (for the ended capture). */
    @Volatile var prepareHold: CompletableDeferred<Unit>? = null
    @Volatile var registrations = 0
    var restores = 0
    /** What the step-4a discovery GET finds (O4b2); [discoveryHold] keeps it CHECKING until completed. */
    var resetSupport = ResetSupport.UNSUPPORTED
    var discoveryHold: CompletableDeferred<Unit>? = null
    @Volatile var discoveries = 0
    @Volatile var resets = 0
    /** The last reset submission, for assertions only (a fixture key, never a real secret). */
    var lastReset: Triple<String, String, String>? = null
    /** Shapes the next reset reply; by default the reset completes with a replacement key. */
    var nextReset: ((SessionState) -> SessionState)? = null
    var nextResetCode: ((SessionState) -> SessionState)? = null
    var nextCancel: ((SessionState) -> SessionState)? = null
    @Volatile var cancels = 0
    /** One-shot: shapes the next connect to a server (a failed bootstrap, an outdated server, lockdown, a public field).
     *  The app's start-up connect(null) never consumes it. */
    @Volatile var nextConnect: ((SessionState) -> SessionState)? = null
    override suspend fun connect(server: ServerAddress?) {
        val connected = SessionState(server, state.value.generation + 1,
            if (server == null) SessionPhase.NO_SERVER else SessionPhase.ANONYMOUS,
            public = PublicSession(registrationEnabled, emptyList(), Lockdown(false)))
        val shape = if (server != null) nextConnect?.also { nextConnect = null } else null
        state.value = shape?.invoke(connected) ?: connected
    }
    override suspend fun signIn(username: String, password: String, restore: Boolean) {
        check(password.isNotEmpty()) { "The fixture must receive the submitted password before field clearing" }
        logins++
        if (restore) restores++
        state.value = state.value.copy(reset = state.value.reset.copy(outcome = null))
        val completion = nextLoginCompletion
        nextLoginCompletion = null
        completion?.await()
        if (failNextLogin) {
            failNextLogin = false
            state.value = state.value.copy(error = ApiFailure(FailureKind.HTTP, 401, "invalid_credentials"))
        } else if (requireMfa) state.value = state.value.copy(phase = SessionPhase.PENDING_MFA, error = null,
            authFlow = if (restore) AuthFlow.RESTORE else AuthFlow.SIGN_IN,
            pendingMfa = mfaMethods?.let { io.github.thiesi.chitchat.core.session.PendingMfa(it, passkeyOffered = passkeyOffered) })
        else { success(username); state.value = state.value.copy(accountRestored = restore) }
    }
    override suspend fun completeRecovery(code: String) {
        recoveries++
        val restored = state.value.authFlow == AuthFlow.RESTORE
        success("Alice")
        state.value = state.value.copy(accountRestored = restored)
    }
    override suspend fun completeTotp(code: String) {
        totps++
        val shape = nextTotp?.also { nextTotp = null }
        if (shape != null) { state.value = shape(state.value); return }
        val restored = state.value.authFlow == AuthFlow.RESTORE
        success("Alice")
        state.value = state.value.copy(accountRestored = restored, pendingMfa = null)
    }
    override suspend fun completePasskey() {
        passkeys++
        val shape = nextPasskey?.also { nextPasskey = null }
        if (shape != null) { state.value = shape(state.value); return }
        success("Alice"); state.value = state.value.copy(pendingMfa = null)
    }
    override suspend fun completeResetPasskey() {
        passkeys++
        state.value = (nextPasskey?.also { nextPasskey = null } ?: ::resetCompleted)(state.value)
    }
    override suspend fun completeResetTotp(code: String) {
        totps++
        state.value = (nextResetCode?.also { nextResetCode = null } ?: ::resetCompleted)(state.value)
    }
    private fun success(username: String) {
        state.value = state.value.copy(phase = SessionPhase.AUTHENTICATED, error = null,
            user = SessionUser(7, username, listOf("member"), 1, false))
    }
    /** #448: how many session refreshes reached this fake (a count only). */
    @Volatile var refreshes = 0
    override suspend fun refresh() { refreshes++; state.value = state.value.copy(error = null, refreshRequired = false) }
    /** #298: reset-flow requests and how this fake's guards handled each (counts only). */
    @Volatile var resetFlowRequests = 0
    @Volatile var resetRefusedPending = 0
    @Volatile var resetRefusedSupport = 0
    @Volatile var resetAccepted = 0
    override suspend fun selectAuthFlow(flow: AuthFlow) {
        val reset = flow == AuthFlow.RESET
        if (reset) resetFlowRequests++
        if (state.value.reset.pending != null) { if (reset) resetRefusedPending++; return }
        if (reset && state.value.reset.support != ResetSupport.SUPPORTED) { resetRefusedSupport++; return }
        if (reset) resetAccepted++
        state.value = state.value.copy(authFlow = flow, error = null,
            reset = state.value.reset.copy(preparation = RegistrationPreparation.IDLE, outcome = null))
    }
    override suspend fun discoverPasswordReset() {
        // The real repository's guards (#298): a busy, non-anonymous or already-checking session drops the ask silently.
        val current = state.value
        if (current.phase != SessionPhase.ANONYMOUS || current.busy || current.reset.support == ResetSupport.CHECKING ||
            current.reset.pending != null) return
        discoveries++
        state.value = state.value.copy(reset = state.value.reset.copy(support = ResetSupport.CHECKING))
        discoveryHold?.await()
        state.value = state.value.copy(reset = state.value.reset.copy(support = resetSupport))
    }
    override suspend fun prepareReset() {
        state.value = state.value.copy(reset = state.value.reset.copy(preparation = RegistrationPreparation.READY))
    }
    override suspend fun resetPassword(username: String, recoveryKey: String, newPassword: String) {
        resets++
        lastReset = Triple(username, recoveryKey, newPassword)
        // The prepared challenge is consumed by every attempt, as in SessionRepository.
        state.value = state.value.copy(error = null, reset = state.value.reset.copy(preparation = RegistrationPreparation.IDLE))
        state.value = (nextReset?.also { nextReset = null } ?: ::resetCompleted)(state.value)
    }
    override suspend fun completeResetRecovery(code: String) {
        recoveries++
        state.value = (nextResetCode?.also { nextResetCode = null } ?: ::resetCompleted)(state.value)
    }
    override suspend fun cancelReset() {
        cancels++
        state.value = (nextCancel?.also { nextCancel = null } ?: { it.copy(authFlow = AuthFlow.SIGN_IN,
            reset = it.reset.copy(pending = null, preparation = RegistrationPreparation.IDLE,
                outcome = io.github.thiesi.chitchat.core.session.ResetOutcome.CANCELLED)) })(state.value)
    }
    /** A completed reset: signed in, with the replacement key in the one-shot slot (origin RESET). */
    fun resetCompleted(current: SessionState): SessionState = current.copy(phase = SessionPhase.AUTHENTICATED, error = null,
        user = SessionUser(7, lastReset?.first ?: "Alice", listOf("member"), 1, false),
        registrationRecoveryKey = io.github.thiesi.chitchat.core.account.RecoveryKey("A7K2-B9QX-C4MZ-D8RT-E2WN-F6HP"),
        recoveryKeyOrigin = io.github.thiesi.chitchat.core.account.KeyOrigin.RESET,
        recoveryKey = io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known(true, "2026-11-18T10:00:00+00:00"),
        reset = ResetState(support = current.reset.support))
    override suspend fun prepareRegistration() {
        // Like SessionRepository: refused inside the server's wait (#445), and a fresh check clears the old error.
        if (System.currentTimeMillis() < state.value.retryAtMillis) return
        prepares++
        val failure = nextPrepareFailure?.also { nextPrepareFailure = null }
        prepareHold?.let { hold ->
            state.value = state.value.copy(registration = RegistrationPreparation.PREPARING, error = null)
            hold.await()
        }
        state.value = if (failure == null) state.value.copy(registration = RegistrationPreparation.READY, error = null)
            else state.value.copy(registration = RegistrationPreparation.FAILED, error = failure)
    }
    override suspend fun register(username: String, password: String, birthDate: String?) {
        // Someone another service confirmed has no password to send.
        check(password == if (state.value.pendingSignUp == null) "fixture-password" else "") { "The fixture must receive the captured registration password" }
        registrations++
        // Like SessionRepository: the submission stays ANONYMOUS and busy until the reply (register never needs MFA).
        state.value = state.value.copy(busy = true, error = null, registrationAttempt = state.value.registrationAttempt + 1)
        kotlinx.coroutines.delay(50)
        state.value = state.value.copy(busy = false)
        val refusal = nextRegistrationFailure
        if (refusal != null && refusal.status == 429) {
            // #445, like SessionRepository: definite, IDLE, the server's wait (or the app's 30 s) stored; nothing prepared now.
            nextRegistrationFailure = null
            state.value = state.value.copy(registration = RegistrationPreparation.IDLE, error = refusal, registrationRefusal = refusal,
                retryAtMillis = System.currentTimeMillis() + (refusal.retryAfterSeconds ?: 30) * 1000L)
        } else if (refusal != null) {
            nextRegistrationFailure = null
            state.value = state.value.copy(registration = RegistrationPreparation.READY, error = refusal, registrationRefusal = refusal)
        } else if (failNextRegistration) {
            failNextRegistration = false
            val taken = ApiFailure(FailureKind.HTTP, 409, "username_taken")
            state.value = state.value.copy(registration = RegistrationPreparation.FAILED, error = taken, registrationRefusal = taken)
        } else success(username)
    }
    override suspend fun dropRegistrationRecoveryKey(expected: SessionState) {
        if (state.value.generation == expected.generation) state.value = state.value.copy(registrationRecoveryKey = null)
    }
    /** Guest visits: the rules version each start carried, and what the next start does instead of beginning the visit. */
    val visits = mutableListOf<Int?>()
    var nextVisit: ((SessionState) -> SessionState)? = null
    override suspend fun startVisit(acceptedRulesVersion: Int?) {
        visits += acceptedRulesVersion
        state.value = nextVisit?.also { nextVisit = null }?.invoke(state.value) ?: state.value.copy(phase = SessionPhase.GUEST, error = null,
            guestStart = io.github.thiesi.chitchat.core.session.GuestStart.IDLE,
            user = SessionUser(4821, "Guest 4821", listOf("guest"), 1, true), visitEnds = java.time.Instant.now().plusSeconds(20 * 3600))
    }

    /** A browser sign-in without a browser: it waits at once, and whatever comes back is someone new. */
    @Volatile var browserReturns = 0
    override suspend fun startBrowser(provider: String, restore: Boolean): io.github.thiesi.chitchat.core.session.BrowserPage? {
        state.value = state.value.copy(error = null, browser = io.github.thiesi.chitchat.core.session.BrowserSignIn(
            state.value.public!!.providers.first { it.id == provider },
            if (restore) io.github.thiesi.chitchat.core.session.BrowserPurpose.RESTORE else io.github.thiesi.chitchat.core.session.BrowserPurpose.SIGN_IN,
            io.github.thiesi.chitchat.core.session.BrowserPage("https://chat.example.test/native-auth.php?entry=fixture")
                .also { it.openOnce() })) // Already opened, so no real browser starts.
        return null
    }
    override suspend fun finishBrowser(back: io.github.thiesi.chitchat.core.session.BrowserReturn) {
        browserReturns++
        state.value = state.value.copy(pendingSignUp = state.value.browser?.provider, browser = null, authFlow = AuthFlow.REGISTER,
            registration = RegistrationPreparation.IDLE)
    }
    override suspend fun cancelBrowser() { state.value = state.value.copy(browser = null) }
    override suspend fun cancelSignUp() { state.value = state.value.copy(pendingSignUp = null, authFlow = AuthFlow.SIGN_IN) }
    override suspend fun signOut() {
        state.value = SessionState(state.value.server, state.value.generation + 1, SessionPhase.SIGNED_OUT)
    }
}
