package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.DATE_LOCALES
import io.github.thiesi.chitchat.core.account.DisplayPreferenceOperations
import io.github.thiesi.chitchat.core.conversation.ChatPolicy
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DateFormatViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = Server()
    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun eachChoiceIsOneRequestThatKeepsTheOtherSetting() = runTest(dispatcher) {
        val model = DateFormatViewModel(server); runCurrent()
        model.chooseFormat("de-DE"); runCurrent()
        model.chooseClock("h12"); runCurrent()
        assertEquals(listOf(DisplayPreferences("de-DE", "h23"), DisplayPreferences("de-DE", "h12")), server.sent)
        model.chooseFormat("de-DE"); runCurrent()
        assertEquals("What's already chosen sends nothing", 2, server.sent.size)
        model.chooseFormat(null); runCurrent()
        assertEquals("Automatic is a choice too", DisplayPreferences(null, "h12"), server.sent.last())
        assertEquals(DateFormatState(), model.state.value)
    }

    @Test fun aSecondChoiceWaitsForTheFirst() = runTest(dispatcher) {
        val model = DateFormatViewModel(server); runCurrent()
        server.gate = CompletableDeferred()
        model.chooseClock("h12"); runCurrent(); model.chooseClock(null); runCurrent()
        assertEquals(1, server.sent.size); assertTrue(model.state.value.saving)
        server.gate!!.complete(Unit); runCurrent()
        assertFalse(model.state.value.saving); assertEquals("h12", server.session.value.chatPolicy!!.display.hourCycle)
    }

    @Test fun aRefusalSaysSoAndALostAnswerOnlyOffersChoosingAgain() = runTest(dispatcher) {
        val model = DateFormatViewModel(server); runCurrent()
        server.failure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        model.chooseClock("h12"); runCurrent()
        assertEquals(429, model.state.value.failure?.status); assertFalse(model.state.value.unconfirmed)
        server.failure = ApiFailure(FailureKind.TIMEOUT)
        model.chooseClock("h12"); runCurrent()
        assertTrue(model.state.value.unconfirmed); assertNull(model.state.value.failure)
        assertEquals("Nothing goes out again by itself", 2, server.sent.size)
        server.failure = null
        model.chooseClock("h23"); runCurrent() // Still shown as chosen, but the server may have the other one.
        assertEquals(3, server.sent.size); assertEquals(DateFormatState(), model.state.value)
    }

    @Test fun guestsAndAnUnknownPolicySendNothingAndAnotherAccountStartsClean() = runTest(dispatcher) {
        val model = DateFormatViewModel(server); runCurrent()
        val member = server.session.value
        server.session.value = member.copy(chatPolicy = null); model.chooseClock("h12"); runCurrent()
        server.session.value = member.copy(user = member.user!!.copy(guest = true)); model.chooseClock("h12"); runCurrent()
        assertTrue(server.sent.isEmpty())
        server.session.value = member; runCurrent()
        server.gate = CompletableDeferred(); model.chooseClock("h12"); runCurrent()
        server.session.value = member.copy(generation = 2, user = member.user.copy(id = 8)); runCurrent()
        assertEquals(DateFormatState(), model.state.value)
        server.gate!!.complete(Unit); runCurrent()
        assertEquals("Not applied to the next account", "h23", server.session.value.chatPolicy!!.display.hourCycle)
    }

    @Test fun formatsAreNamedInTheirOwnLanguage() {
        assertEquals("Deutsch (Deutschland)", formatName("de-DE"))
        assertEquals("Français (France)", formatName("fr-FR"))
        assertEquals("Every format has its own name", DATE_LOCALES.size, DATE_LOCALES.map(::formatName).distinct().size)
    }

    private class Server : DisplayPreferenceOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), chatPolicy = ChatPolicy(setOf(9), null, DisplayPreferences(null, "h23"))))
        val sent = mutableListOf<DisplayPreferences>()
        var failure: ApiFailure? = null
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun change(expected: SessionState, value: DisplayPreferences) {
            sent += value; gate?.await(); failure?.let { throw it }
            session.value = session.value.copy(chatPolicy = ChatPolicy(setOf(9), null, value))
        }
    }
}
