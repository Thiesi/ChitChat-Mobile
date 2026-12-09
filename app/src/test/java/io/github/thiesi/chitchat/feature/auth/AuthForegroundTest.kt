package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.SessionUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** #448: a configuration recreation isn't a foreground return; only a genuine return revalidates the session (#447). */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthForegroundTest {
    private class Sessions(initial: SessionState) : SessionController {
        override val state = MutableStateFlow(initial)
        var refreshes = 0; var registrations = 0; var resets = 0
        override suspend fun connect(server: ServerAddress?) = Unit
        override suspend fun signIn(username: String, password: String, restore: Boolean) = Unit
        override suspend fun completeRecovery(code: String) = Unit
        override suspend fun refresh() { refreshes++ }
        override suspend fun signOut() = Unit
        override suspend fun selectAuthFlow(flow: AuthFlow) = Unit
        override suspend fun prepareRegistration() { registrations++ }
        override suspend fun prepareReset() { resets++ }
        override suspend fun register(username: String, password: String, birthDate: String?) = Unit
    }
    private val signedIn = SessionState(phase = SessionPhase.AUTHENTICATED, user = SessionUser(7, "Viewer", listOf("member"), 1, false))
    private val returns = ConfigurationReturn()

    @Before fun start() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun finish() { Dispatchers.resetMain() }

    @Test fun aRotationSkipsTheRefreshAndAGenuineReturnStillRevalidatesOnce() {
        val sessions = Sessions(signedIn); val model = AuthViewModel(sessions, returns)
        model.foreground(); assertEquals("First start", 1, sessions.refreshes)
        model.stopped(changingConfigurations = true); model.foreground()
        assertEquals("A configuration recreation isn't a return", 1, sessions.refreshes)
        model.stopped(changingConfigurations = false); model.foreground()
        assertEquals("A genuine return revalidates once", 2, sessions.refreshes)
    }

    @Test fun theSkipIsConsumedOnceAndAnyOtherStopDisarmsIt() {
        val sessions = Sessions(signedIn); val model = AuthViewModel(sessions, returns)
        model.stopped(changingConfigurations = true); model.foreground(); model.foreground()
        assertEquals("Only the recreation's own start is skipped", 1, sessions.refreshes)
        model.stopped(changingConfigurations = true); model.stopped(changingConfigurations = false); model.foreground()
        assertEquals("The later genuine stop disarms it", 2, sessions.refreshes)
    }

    /** TL condition: a configuration stop whose recreation never starts can't make the next genuine return skip. */
    @Test fun aGenuineBackgroundBeforeTheRecreationStartsDisarmsTheSkip() {
        val sessions = Sessions(signedIn); val model = AuthViewModel(sessions, returns)
        model.stopped(changingConfigurations = true)
        returns.backgrounded() // The process lifecycle's ON_STOP, with no Activity ON_START in between.
        model.foreground()
        assertEquals("Exactly one refresh on the return", 1, sessions.refreshes)
    }

    @Test fun registrationAndResetPreparationStillRunAfterARecreation() {
        val registering = Sessions(SessionState(phase = SessionPhase.ANONYMOUS, authFlow = AuthFlow.REGISTER))
        val model = AuthViewModel(registering, returns)
        model.stopped(changingConfigurations = true); model.foreground()
        assertEquals(1, registering.registrations); assertEquals(0, registering.refreshes)

        val resetting = Sessions(SessionState(phase = SessionPhase.ANONYMOUS, authFlow = AuthFlow.RESET))
        val reset = AuthViewModel(resetting, ConfigurationReturn())
        reset.stopped(changingConfigurations = true); reset.foreground()
        assertEquals(1, resetting.resets); assertEquals(0, resetting.refreshes)
    }
}
