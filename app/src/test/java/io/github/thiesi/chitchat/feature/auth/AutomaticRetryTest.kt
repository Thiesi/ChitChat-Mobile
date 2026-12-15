package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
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

/**
 * #430 B: a start that failed in transit is retried once per trigger (the phone reconnecting, a genuine foreground
 * return), never beside another connect, and never for any other failure. Each counted connect is one session.php GET.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticRetryTest {
    /** connect() goes CONNECTING, waits for [gate] if set, then lands on [outcome] (by default: offline again). */
    private class Sessions(initial: SessionState) : SessionController {
        override val state = MutableStateFlow(initial)
        var connects = 0
        val servers = mutableListOf<ServerAddress?>()
        var gate: CompletableDeferred<Unit>? = null
        var outcome: SessionState = offline
        override suspend fun connect(server: ServerAddress?) {
            connects++
            servers += server
            state.value = SessionState(server, phase = SessionPhase.CONNECTING)
            gate?.await()
            state.value = outcome
        }
        override suspend fun signIn(username: String, password: String, restore: Boolean) = Unit
        override suspend fun completeRecovery(code: String) = Unit
        override suspend fun refresh() = Unit
        override suspend fun signOut() = Unit
        override suspend fun selectAuthFlow(flow: AuthFlow) = Unit
        override suspend fun prepareRegistration() = Unit
        override suspend fun prepareReset() = Unit
        override suspend fun register(username: String, password: String, birthDate: String?) = Unit
    }

    private companion object {
        val offline = SessionState(phase = SessionPhase.INVALIDATED, error = ApiFailure(FailureKind.NETWORK))
        val server = (ServerAddress.parse("https://chat.example.test") as AddressResult.Valid).address
    }
    private val network = NetworkReturns()
    private fun model(sessions: Sessions, configuration: ConfigurationReturn = ConfigurationReturn()) =
        AuthViewModel(sessions, configuration, network.returns)

    /** A model whose composition already selected the server (its own start lands offline again), counts reset. */
    private fun started(sessions: Sessions): AuthViewModel {
        val gate = sessions.gate
        sessions.gate = null
        val model = model(sessions)
        model.selectServer(server)
        sessions.gate = gate; sessions.connects = 0; sessions.servers.clear()
        return model
    }

    @Before fun start() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun finish() { Dispatchers.resetMain() }

    // The shared predicate: the line and the trigger.
    @Test fun theLineAndTheTriggerAreForATransportFailureAtStartOnly() {
        for (kind in listOf(FailureKind.NETWORK, FailureKind.TIMEOUT))
            assertTrue("$kind", SessionState(phase = SessionPhase.INVALIDATED, error = ApiFailure(kind)).retriesAutomatically())
        val none = mapOf(
            "503" to ApiFailure(FailureKind.HTTP, 503, "service_unavailable", 30),
            "429" to ApiFailure(FailureKind.HTTP, 429, "rate_limited", 30),
            "TLS" to ApiFailure(FailureKind.TLS),
            "STORAGE" to ApiFailure(FailureKind.STORAGE),
            "EXPIRED" to ApiFailure(FailureKind.EXPIRED),
            "401" to ApiFailure(FailureKind.HTTP, 401, "authentication_required"),
        )
        for ((case, failure) in none)
            assertFalse(case, SessionState(phase = SessionPhase.INVALIDATED, error = failure).retriesAutomatically())
        assertFalse("A storage warning", offline.copy(storageWarning = true).retriesAutomatically())
        assertFalse("Not INVALIDATED", offline.copy(phase = SessionPhase.CONNECTING).retriesAutomatically())
        assertFalse("Signed in", SessionState(phase = SessionPhase.AUTHENTICATED, error = ApiFailure(FailureKind.NETWORK),
            user = SessionUser(7, "Viewer", listOf("member"), 1, false)).retriesAutomatically())
    }

    /** The title: "Can't reach your server" wherever the sign-in is only unasked, "not signed in" where it ended. */
    @Test fun onlyAnEndedSignInIsCalledEnded() {
        fun page(failure: ApiFailure?) = SessionState(phase = SessionPhase.INVALIDATED, error = failure)
        for (kind in listOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.TLS)) assertTrue("$kind", page(ApiFailure(kind)).serverUnreachable())
        for (status in listOf(429, 500, 503)) assertTrue("$status", page(ApiFailure(FailureKind.HTTP, status)).serverUnreachable())
        for (failure in listOf(null, ApiFailure(FailureKind.EXPIRED), ApiFailure(FailureKind.HTTP, 401), ApiFailure(FailureKind.STORAGE)))
            assertFalse("$failure", page(failure).serverUnreachable())
        assertFalse("A storage warning", offline.copy(storageWarning = true).serverUnreachable())
    }

    // TL condition 1: the network edge.
    @Test fun aColdStartMakesOneRequest() {
        val sessions = Sessions(SessionState())
        val model = model(sessions)
        model.foreground() // ON_START comes before the first composition selects the server.
        network.available(true) // The baseline at registration.
        model.selectServer(server) // The start itself, which fails in transit.
        network.available(true) // The callback's own first onAvailable: on→on.
        assertEquals(1, sessions.connects)
    }

    @Test fun aReopenedActivityNeverRetriesBeforeItsServerIsSelected() {
        // The repository outlives the Activity: still offline from the last start when a new model is made.
        val sessions = Sessions(offline)
        val model = model(sessions)
        model.stopped(changingConfigurations = false); model.foreground() // ON_START, before the first composition.
        network.available(false); network.available(true) // An edge before it too.
        assertEquals("No connect(null): it would forget the server and clear the saved session", 0, sessions.connects)
        model.selectServer(server) // The composition's start.
        assertEquals(listOf<ServerAddress?>(server), sessions.servers)
        network.available(false); network.available(true)
        assertEquals("Retried once selected, with the server", listOf<ServerAddress?>(server, server), sessions.servers)
    }

    @Test fun offThenOnRetriesOnceAndOnThenOnNever() {
        val sessions = Sessions(offline); started(sessions)
        network.available(true); network.available(true)
        assertEquals("The baseline and a repeat are no edge", 0, sessions.connects)
        network.available(false); network.available(true)
        assertEquals("off→on", 1, sessions.connects)
        network.available(true)
        assertEquals("on→on", 1, sessions.connects)
    }

    @Test fun anOfflineBaselineThenAvailableIsAnEdge() {
        val sessions = Sessions(offline); started(sessions)
        network.available(false); network.available(true)
        assertEquals(1, sessions.connects)
    }

    @Test fun aStopResetsTheBaseline() {
        val sessions = Sessions(offline); started(sessions)
        network.available(false)
        network.stopped() // The app left the foreground.
        network.available(true) // The next start's baseline, not an edge.
        assertEquals(0, sessions.connects)
    }

    @Test fun aGenuineReturnRetriesOnceAndARecreationDoesNot() {
        val sessions = Sessions(offline)
        val model = started(sessions)
        model.stopped(changingConfigurations = false); model.foreground()
        assertEquals("A foreground return", 1, sessions.connects)
        model.stopped(changingConfigurations = true); model.foreground()
        assertEquals("A configuration recreation isn't a return", 1, sessions.connects)
    }

    @Test fun noOtherFailureIsRetried() {
        for (failure in listOf(ApiFailure(FailureKind.HTTP, 503, "service_unavailable", 30), ApiFailure(FailureKind.HTTP, 429, "rate_limited", 30),
            ApiFailure(FailureKind.TLS), ApiFailure(FailureKind.STORAGE), ApiFailure(FailureKind.EXPIRED), ApiFailure(FailureKind.HTTP, 401))) {
            val sessions = Sessions(SessionState(phase = SessionPhase.INVALIDATED, error = failure))
            sessions.outcome = sessions.state.value
            val model = started(sessions)
            network.available(false); network.available(true)
            model.stopped(changingConfigurations = false); model.foreground()
            assertEquals("${failure.kind} ${failure.status}", 0, sessions.connects)
            network.stopped()
        }
    }

    // TL condition 2: never two connects at once.
    @Test fun anAutomaticTriggerDuringATappedConnectIsDropped() {
        val sessions = Sessions(offline).apply { gate = CompletableDeferred() }
        val model = started(sessions)
        model.reconnect() // The person's tap: CONNECTING, still in flight.
        network.available(false); network.available(true)
        model.stopped(changingConfigurations = false); model.foreground()
        assertEquals(1, sessions.connects)
        sessions.gate!!.complete(Unit)
        assertEquals(1, sessions.connects)
    }

    @Test fun aTapDuringAnAutomaticConnectIsIgnored() {
        val sessions = Sessions(offline).apply { gate = CompletableDeferred() }
        val model = started(sessions)
        network.available(false); network.available(true) // The automatic connect, still in flight.
        model.reconnect()
        assertEquals(1, sessions.connects)
        sessions.gate!!.complete(Unit)
        assertEquals(1, sessions.connects)
    }
}
