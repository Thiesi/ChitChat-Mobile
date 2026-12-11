package io.github.thiesi.chitchat.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.SessionPhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

class AuthViewModel(
    private val sessions: SessionController,
    private val configurationReturn: ConfigurationReturn = ConfigurationReturn(),
    networkReturns: Flow<Unit> = emptyFlow(),
) : ViewModel() {
    val state = sessions.state
    private var selected: ServerAddress? = null
    private var initialized = false
    private var operation: Job? = null
    private var preparation: Job? = null
    private var discovery: Job? = null
    /**
     * #298's failure-only test scalars: how many Forgot password? taps reached this model and which branch each took.
     * Counts only, read by tests; never shown, logged or saved.
     */
    internal class ResetEntryCounts {
        @Volatile var taps = 0
        @Volatile var forwarded = 0
        @Volatile var droppedActiveOperation = 0
    }
    internal val resetEntry = ResetEntryCounts()

    /** The username typed on step 4a, carried into the reset form (O4b2). A username, not a secret; never saved. */
    var resetPrefill: String = ""
        private set

    init { viewModelScope.launch { networkReturns.collect { retryAutomatically() } } }

    /**
     * #430: one connect for a start that failed in transit, on the phone reconnecting or a genuine foreground return.
     * The same connect as Reconnect, and never beside another: while any operation runs (a Reconnect tap, an earlier
     * automatic attempt) the trigger is dropped, as a tap during this one is (reconnect()'s own guard). Nor before the
     * first composition selected the server: the repository outlives this model, so a reopened Activity's ON_START or a
     * network edge can find it INVALIDATED while [selected] is still null, and connect(null) would forget the server and
     * clear the saved session. The composition's own selectServer() connects then anyway.
     */
    private fun retryAutomatically() {
        if (!initialized || !state.value.retriesAutomatically() || operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.connect(selected) }
    }

    fun selectServer(server: ServerAddress?) {
        if (initialized && selected == server) return
        // A reopened Activity (Android may close it while the browser is in front) keeps the sign-in that is waiting.
        if (!initialized && server != null && state.value.browser != null && state.value.server == server) {
            initialized = true
            selected = server
            return
        }
        initialized = true
        selected = server
        preparation?.cancel()
        operation?.cancel()
        operation = viewModelScope.launch { sessions.connect(server) }
    }

    fun reconnect() {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.connect(selected) }
    }

    fun signIn(username: String, password: String, restore: Boolean = false) {
        if (operation?.isActive == true) return
        preparation?.cancel()
        operation = viewModelScope.launch { sessions.signIn(username, password, restore) }
    }

    fun selectForm(flow: AuthFlow) {
        if (operation?.isActive == true) {
            if (flow == AuthFlow.RESET) resetEntry.droppedActiveOperation++
            return
        }
        if (flow == AuthFlow.RESET) resetEntry.forwarded++
        preparation?.cancel()
        operation = viewModelScope.launch {
            sessions.selectAuthFlow(flow)
            if (state.value.authFlow == AuthFlow.REGISTER) prepareRegistration()
            if (state.value.authFlow == AuthFlow.RESET) prepareReset()
        }
    }

    fun prepareRegistration() {
        preparation?.cancel()
        preparation = viewModelScope.launch { sessions.prepareRegistration() }
    }

    fun pauseRegistration() { preparation?.cancel() }

    /**
     * Step 4a opened: the documented discovery GET, once per visit (the screen keeps a per-visit flag); or a tap on
     * Forgot password? after that check failed (#438). Returns the check that is running.
     */
    fun discoverPasswordReset(): Job {
        discovery?.takeIf { it.isActive }?.let { return it }
        return viewModelScope.launch { sessions.discoverPasswordReset() }.also { discovery = it }
    }

    /** Forgot password?: the reset form, prefilled with what step 4a's username field held. */
    fun startReset(username: String) {
        resetEntry.taps++
        resetPrefill = username.trim()
        selectForm(AuthFlow.RESET)
    }

    /** A fresh challenge for the next attempt; every attempt needs its own. */
    fun prepareReset() {
        preparation?.cancel()
        preparation = viewModelScope.launch { sessions.prepareReset() }
    }

    /** One reset POST; the screen clears the key and passwords as it calls this. Never resent. */
    fun resetPassword(username: String, recoveryKey: String, newPassword: String) {
        if (operation?.isActive == true) return
        preparation?.cancel()
        operation = viewModelScope.launch { sessions.resetPassword(username, recoveryKey, newPassword) }
    }

    fun completeResetRecovery(code: String) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.completeResetRecovery(code) }
    }

    /** #436: the pending reset's authenticator code, one POST, never resent. */
    fun completeResetTotp(code: String) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.completeResetTotp(code) }
    }

    /** Stop on "Stop resetting your password?": `cancel.php` once. */
    fun cancelReset() {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.cancelReset() }
    }

    fun register(username: String, password: String, birthDate: String?) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.register(username, password, birthDate) }
    }

    private val opening = kotlinx.coroutines.flow.MutableStateFlow<io.github.thiesi.chitchat.core.session.BrowserPage?>(null)
    /** The page to open in the browser now, taken once. */
    val browserPage: StateFlow<io.github.thiesi.chitchat.core.session.BrowserPage?> = opening
    fun takeBrowserPage(page: io.github.thiesi.chitchat.core.session.BrowserPage) = opening.compareAndSet(page, null)

    /** Signs in, signs up or restores an account with another service, in the browser. */
    fun continueWith(provider: String, restore: Boolean = false) {
        if (operation?.isActive == true) return
        preparation?.cancel()
        operation = viewModelScope.launch {
            sessions.startBrowser(provider, restore)?.let { opening.value = it }
            prepareIdleRegistration()
        }
    }

    fun openBrowserAgain() { state.value.browser?.page?.let { opening.value = it } }

    /** The browser came back with [back]. It waits for what is running, so nothing it brought is lost. */
    fun browserReturned(back: io.github.thiesi.chitchat.core.session.BrowserReturn) {
        val before = operation
        operation = viewModelScope.launch {
            before?.join()
            sessions.finishBrowser(back)
            prepareIdleRegistration()
        }
    }

    // Neither cancel holds [operation]: the screen moves on at once, and telling the server may take a moment.
    fun cancelBrowser() {
        if (operation?.isActive == true) return
        viewModelScope.launch { sessions.cancelBrowser(); prepareIdleRegistration() }
    }

    fun cancelSignUp() {
        if (operation?.isActive == true) return
        preparation?.cancel()
        viewModelScope.launch { sessions.cancelSignUp() }
    }

    private fun prepareIdleRegistration() {
        if (state.value.let { it.phase == SessionPhase.ANONYMOUS && it.browser == null && it.authFlow == AuthFlow.REGISTER &&
                it.registration == RegistrationPreparation.IDLE }) prepareRegistration()
    }

    fun recovery(code: String) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.completeRecovery(code) }
    }

    /** #436: the pending sign-in's authenticator code, one POST, never resent. */
    fun totp(code: String) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.completeTotp(code) }
    }

    fun refresh() {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch { sessions.refresh() }
    }

    /** Every Activity ON_STOP (#448): a configuration change arms one skipped foreground refresh. */
    fun stopped(changingConfigurations: Boolean) = configurationReturn.stopped(changingConfigurations)

    /**
     * Every Activity ON_START. A genuine foreground return revalidates the session once (#447), or retries a start that
     * failed in transit (#430); a configuration recreation isn't a return, so it skips only that (#448). Registration and reset preparation are unchanged.
     */
    fun foreground() {
        val recreated = configurationReturn.consume()
        if (state.value.signedIn) { if (!recreated) refresh() }
        else if (state.value.retriesAutomatically()) { if (!recreated) retryAutomatically() } // #430
        else if (state.value.authFlow == AuthFlow.REGISTER && state.value.registration == RegistrationPreparation.IDLE) prepareRegistration()
        else if (state.value.authFlow == AuthFlow.RESET && state.value.reset.pending == null &&
            state.value.reset.preparation == RegistrationPreparation.IDLE) prepareReset()
    }

    /** "I've saved it" on the key display: the key is discarded; nothing records whether it was saved. */
    fun recoveryKeySaved(expected: io.github.thiesi.chitchat.core.session.SessionState) {
        viewModelScope.launch { sessions.dropRegistrationRecoveryKey(expected) }
    }

    /** Starts a guest visit with the server's rules as they were shown, if it has any. One start, never resent. */
    fun startVisit() {
        if (operation?.isActive == true) return
        val rules = state.value.public?.policies?.rules?.version
        preparation?.cancel()
        operation = viewModelScope.launch { sessions.startVisit(rules) }
    }

    private val leaving = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** A visit is being left on purpose, until the server's own page or a form shows. */
    val leavingVisit: StateFlow<Boolean> = leaving
    private val formReady = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The form [leaveVisit] was asked for is selected and can be shown, once. */
    val visitForm: StateFlow<Boolean> = formReady
    fun visitFormShown() { formReady.value = false }

    /**
     * Ends the visit, then opens the server again and, for someone who wants an account, its form. If the server couldn't
     * be told, this stops at the ordinary signed-out page, which says so.
     */
    fun leaveVisit(next: AuthFlow? = null) {
        preparation?.cancel()
        operation?.cancel()
        leaving.value = true
        operation = viewModelScope.launch {
            try {
                sessions.signOut()
                if (state.value.logoutUnconfirmed || state.value.storageWarning) return@launch
                sessions.connect(selected)
                if (next != null && state.value.phase == SessionPhase.ANONYMOUS) {
                    sessions.selectAuthFlow(next)
                    formReady.value = true
                    if (state.value.authFlow == AuthFlow.REGISTER) prepareRegistration()
                }
            } finally { leaving.value = false }
        }
    }

    fun signOut() {
        preparation?.cancel()
        operation?.cancel()
        operation = viewModelScope.launch { sessions.signOut() }
    }

    companion object {
        fun factory(
            sessions: SessionController,
            configurationReturn: ConfigurationReturn = ConfigurationReturn(),
            networkReturns: Flow<Unit> = emptyFlow(),
        ): ViewModelProvider.Factory =
            viewModelFactory { initializer { AuthViewModel(sessions, configurationReturn, networkReturns) }
        }
    }
}
