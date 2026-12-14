package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.app.guestAccountFlow
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Starting and leaving a guest visit (guests.md): the rules version goes along, and leaving ends it before anything else. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuestVisitTest {
    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val public = PublicSession(true, emptyList(), Lockdown(false), guestVisits = true,
        policies = PolicyDiscovery(PolicyLink("https://chat.example.test/rules", 4, null), null, null))

    private inner class Sessions : SessionController {
        override val state = MutableStateFlow(SessionState(server, 1, SessionPhase.ANONYMOUS, public = public))
        val calls = mutableListOf<String>()
        var unconfirmed = false
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun connect(server: ServerAddress?) {
            calls += "connect"
            state.value = SessionState(server, state.value.generation + 1, SessionPhase.ANONYMOUS, public = public)
        }
        override suspend fun startVisit(acceptedRulesVersion: Int?) {
            calls += "start $acceptedRulesVersion"
            state.value = state.value.copy(phase = SessionPhase.GUEST, user = SessionUser(4821, "Guest 4821", listOf("guest"), 1, true))
        }
        override suspend fun signOut() {
            calls += "sign out"; hold?.await()
            state.value = SessionState(server, state.value.generation + 1, SessionPhase.SIGNED_OUT, logoutUnconfirmed = unconfirmed)
        }
        override suspend fun selectAuthFlow(flow: AuthFlow) { calls += "form $flow"; state.value = state.value.copy(authFlow = flow) }
        override suspend fun prepareRegistration() { calls += "prepare" }
        override suspend fun signIn(username: String, password: String, restore: Boolean) = Unit
        override suspend fun completeRecovery(code: String) = Unit
        override suspend fun refresh() = Unit
        override suspend fun register(username: String, password: String, birthDate: String?) = Unit
    }

    @Before fun start() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun finish() { Dispatchers.resetMain() }

    private fun visiting(): Pair<Sessions, AuthViewModel> {
        val sessions = Sessions(); val model = AuthViewModel(sessions, ConfigurationReturn())
        model.selectServer(server); model.startVisit(); sessions.calls.clear()
        return sessions to model
    }

    @Test fun theShownRulesVersionGoesWithTheStart() {
        val sessions = Sessions(); val model = AuthViewModel(sessions, ConfigurationReturn())
        model.startVisit()
        assertEquals("start 4", sessions.calls.last())
    }

    @Test fun leavingEndsTheVisitAndOpensTheServerAgain() {
        val (sessions, model) = visiting()
        model.leaveVisit()
        assertEquals(listOf("sign out", "connect"), sessions.calls)
        assertFalse(model.leavingVisit.value); assertFalse(model.visitForm.value)
    }

    @Test fun anAccountNeedsTheVisitToEndFirstAndOpensItsForm() {
        val (sessions, model) = visiting()
        val hold = CompletableDeferred<Unit>(); sessions.hold = hold
        assertEquals(AuthFlow.REGISTER, guestAccountFlow(sessions.state.value))
        model.leaveVisit(AuthFlow.REGISTER)
        assertEquals(listOf("sign out"), sessions.calls); assertTrue(model.leavingVisit.value); assertFalse(model.visitForm.value)
        hold.complete(Unit)
        assertEquals(listOf("sign out", "connect", "form REGISTER", "prepare"), sessions.calls)
        assertFalse(model.leavingVisit.value)
        assertTrue(model.visitForm.value); model.visitFormShown(); assertFalse(model.visitForm.value)
    }

    /** The server couldn't be told: the ordinary signed-out page says so, and nothing is opened over it. */
    @Test fun anUnconfirmedEndStopsThere() {
        val (sessions, model) = visiting()
        sessions.unconfirmed = true
        model.leaveVisit(AuthFlow.SIGN_IN)
        assertEquals(listOf("sign out"), sessions.calls)
        assertTrue(sessions.state.value.logoutUnconfirmed); assertFalse(model.leavingVisit.value)
        assertFalse("No form waits for the next connection", model.visitForm.value)
    }

    @Test fun signInIsOfferedWhileSignUpIsClosed() {
        val state = SessionState(server, 1, SessionPhase.GUEST, public = public)
        assertEquals(AuthFlow.REGISTER, guestAccountFlow(state))
        assertEquals(AuthFlow.SIGN_IN, guestAccountFlow(state.copy(public = public.copy(registrationEnabled = false))))
        assertEquals(AuthFlow.SIGN_IN, guestAccountFlow(state.copy(public = public.copy(lockdown = Lockdown(true)))))
    }
}
