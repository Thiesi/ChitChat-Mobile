package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.RequiredUsername
import io.github.thiesi.chitchat.core.account.UsernameChoice
import io.github.thiesi.chitchat.core.account.UsernameOperations
import io.github.thiesi.chitchat.core.account.isValidUsername
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The chooser's rules: opens once per requirement and per refused write, one POST per Save, Check only reads. */
@OptIn(ExperimentalCoroutinesApi::class)
class UsernameViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val required = RequiredUsername("2026-11-12T10:00:00+00:00", "It was reported.", true)
    private val fake = Usernames()
    private val session get() = fake.state.value
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun UsernameViewModel.open(session: SessionState) = usernameScope(session).let { it != null && it != state.value.dismissed }

    @Test fun notNowHoldsUntilARefusedWriteOrTheBanner() = runTest(dispatcher) {
        val model = UsernameViewModel(fake); advanceUntilIdle()
        assertTrue(model.open(session))
        model.notNow(session); assertFalse(model.open(session))
        fake.state.value = session.copy(bootstrapSequence = 9); advanceUntilIdle()
        assertFalse("A plain refresh doesn't bring it back", model.open(session))
        model.open(); assertTrue(model.open(session))
        model.notNow(session)
        fake.state.value = session.copy(usernameRefusal = 1); advanceUntilIdle()
        assertTrue("A refused write does", model.open(session))
        assertEquals("The session already knew, so nothing is read", 0, fake.refreshes)
    }

    @Test fun aRefusalTheSessionCannotExplainReadsItOnce() = runTest(dispatcher) {
        fake.state.value = session.copy(requiredUsername = null)
        val model = UsernameViewModel(fake); advanceUntilIdle()
        fake.afterRefresh = { it }
        fake.state.value = session.copy(usernameRefusal = 1, busy = true); advanceUntilIdle()
        assertEquals("Not while the session is busy", 0, fake.refreshes)
        fake.state.value = session.copy(busy = false); advanceUntilIdle()
        assertEquals(1, fake.refreshes); assertFalse(model.open(session))
        fake.afterRefresh = { it.copy(requiredUsername = required) }
        fake.state.value = session.copy(usernameRefusal = 2); advanceUntilIdle()
        assertEquals(2, fake.refreshes); assertTrue(model.open(session))
    }

    @Test fun aTypoCostsNoRequestAndASavedNameIsSaidOnce() = runTest(dispatcher) {
        val model = UsernameViewModel(fake); advanceUntilIdle()
        model.save("a b", session); advanceUntilIdle()
        assertEquals(UsernameProblem.Invalid, model.state.value.problem); assertEquals(0, fake.posts)
        model.edited(); assertNull(model.state.value.problem)
        fake.answer = { fake.state.value = session.copy(user = session.user!!.copy(username = "Rowan"), requiredUsername = null); UsernameChoice.Saved("Rowan") }
        model.save("Rowan", session); model.save("Rowan", session); advanceUntilIdle()
        assertEquals(1, fake.posts)
        assertEquals(UsernameUi(notice = UsernameNotice.Saved("Rowan")), model.state.value)
        assertFalse(model.open(session))
        model.dismissNotice(); assertNull(model.state.value.notice)
        model.open(); assertEquals("From an old notification", UsernameNotice.AlreadyChosen, model.state.value.notice)
    }

    @Test fun aLostAnswerIsSettledByReadingOnly() = runTest(dispatcher) {
        val model = UsernameViewModel(fake); advanceUntilIdle()
        fake.answer = { UsernameChoice.Unknown }
        model.save("Rowan", session); advanceUntilIdle()
        model.edited(); model.save("Rowan", session); advanceUntilIdle()
        assertEquals("Only Check follows", UsernameProblem.Unknown, model.state.value.problem); assertEquals(1, fake.posts)
        fake.afterRefresh = { it }
        model.check(); advanceUntilIdle()
        assertEquals("The read failed too", UsernameProblem.Unknown, model.state.value.problem)
        fake.afterRefresh = { it.copy(bootstrapSequence = it.bootstrapSequence + 1) }
        model.check(); advanceUntilIdle()
        assertEquals(UsernameProblem.NotChanged, model.state.value.problem)
        model.save("Rowan", session); advanceUntilIdle()
        fake.afterRefresh = { it.copy(bootstrapSequence = it.bootstrapSequence + 1, requiredUsername = null, user = it.user!!.copy(username = "Rowan")) }
        model.check(); advanceUntilIdle()
        assertEquals(UsernameNotice.Saved("Rowan"), model.state.value.notice)
        assertEquals(2, fake.posts)
    }

    @Test fun refusalsKeepTheChooserOpenAndAnotherAccountStartsClean() = runTest(dispatcher) {
        val model = UsernameViewModel(fake); advanceUntilIdle()
        fake.answer = { UsernameChoice.Failed(ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 60)) }
        model.save("Rowan", session); advanceUntilIdle()
        assertTrue((model.state.value.problem as UsernameProblem.Limited).notice.knownWait)
        fake.answer = { UsernameChoice.Taken }
        model.save("Rowan", session); advanceUntilIdle()
        assertEquals(UsernameProblem.Taken, model.state.value.problem); assertTrue(model.open(session))
        fake.state.value = session.copy(generation = 2); advanceUntilIdle()
        assertEquals(UsernameUi(), model.state.value)
    }

    @Test fun theDocumentedUsernameRules() {
        for (name in listOf("Rowan", "a.b", "9-_", "x".repeat(32))) assertTrue(name, isValidUsername(name))
        for (name in listOf("", "ab", ".abc", "-abc", "Röwan", "a b", "Rowan ", "Rowan\n", "x".repeat(33))) assertFalse(name, isValidUsername(name))
    }

    private inner class Usernames : UsernameOperations {
        override val state = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "member-k7q2xm", listOf("member"), 2, false), requiredUsername = required))
        var answer: () -> UsernameChoice = { UsernameChoice.Taken }
        var afterRefresh: (SessionState) -> SessionState = { it }
        var posts = 0; var refreshes = 0
        override suspend fun chooseUsername(name: String, expected: SessionState): UsernameChoice { posts++; return answer() }
        override suspend fun refresh() { refreshes++; state.value = afterRefresh(state.value) }
    }
}
