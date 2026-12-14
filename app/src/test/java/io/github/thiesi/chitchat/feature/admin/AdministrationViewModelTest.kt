package io.github.thiesi.chitchat.feature.admin

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.admin.AdminOperations
import io.github.thiesi.chitchat.core.admin.DirectoryPerson
import io.github.thiesi.chitchat.core.admin.Lockdown
import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeoplePage
import io.github.thiesi.chitchat.core.admin.PeopleQuery
import io.github.thiesi.chitchat.core.admin.PeopleSort
import io.github.thiesi.chitchat.core.admin.ServerStatus
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Looking after a server: explicit reads, and one request per change whose lost answer is settled by reading. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdministrationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = Server()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun everyChoiceStartsTheListOverAndTypingAsksNothing() = runTest(dispatcher) {
        val model = PeopleViewModel(server, server); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        assertEquals(listOf(8L, 9L), model.state.value.people!!.map { it.id })
        model.more(); model.more(); advanceUntilIdle()
        assertEquals("Nobody twice", listOf(8L, 9L, 10L), model.state.value.people!!.map { it.id }); assertNull(model.state.value.next)
        model.type("ot"); advanceUntilIdle(); assertEquals(2, server.calls.size)
        model.show(PeopleFilter.BANNED); assertNull("Another list's rows never stand in", model.state.value.people); assertNotNull(model.state.value.counts); advanceUntilIdle()
        model.search(); assertNull("Counts follow the search", model.state.value.counts); advanceUntilIdle()
        model.order(PeopleSort.RECENT); model.order(PeopleSort.RECENT); advanceUntilIdle()
        assertEquals(listOf("people '' EVERYONE ACCOUNT", "people '' EVERYONE ACCOUNT after next", "people '' BANNED ACCOUNT", "people 'ot' BANNED ACCOUNT",
            "people 'ot' BANNED RECENT"), server.calls)
        model.type("o t"); model.search(); advanceUntilIdle()
        assertTrue(model.state.value.invalid); assertEquals(5, server.calls.size); assertEquals("ot", model.state.value.query.search)
        assertFalse(model.state.value.toString().contains("ot,"))
        model.leave(); assertEquals(PeopleUi(), model.state.value)
    }

    @Test fun aWaitKeepsTheListAndARefusalClearsIt() = runTest(dispatcher) {
        val model = PeopleViewModel(server, server); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        server.readFailure = ApiFailure(FailureKind.NETWORK); model.load(); advanceUntilIdle()
        assertNotNull(model.state.value.error); assertNotNull(model.state.value.people)
        server.readFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden"); model.load(); advanceUntilIdle()
        assertEquals(PeopleUi(refused = true), model.state.value)
        server.session.value = server.session.value.copy(generation = 2); advanceUntilIdle(); assertEquals(PeopleUi(), model.state.value)
    }

    @Test fun someoneIsTheirProfileAndTheirEntryAndAClosingAccountOnlyHasTheEntry() = runTest(dispatcher) {
        val model = PeopleViewModel(server, server); advanceUntilIdle()
        model.open(8); advanceUntilIdle()
        assertEquals(listOf("profile 8", "people 'Person8' EVERYONE ACCOUNT"), server.calls)
        assertEquals(8L, model.state.value.open!!.person!!.id); assertNotNull(model.state.value.open!!.profile)
        // Without a profile only someone from the list is known by name.
        server.profileFailure = ApiFailure(FailureKind.HTTP, 404, "user_not_found")
        model.load(); advanceUntilIdle(); model.open(9); advanceUntilIdle()
        assertNull(model.state.value.open!!.profile); assertEquals("Person9", model.state.value.open!!.person!!.username); assertFalse(model.state.value.open!!.gone)
        model.open(77); advanceUntilIdle(); assertTrue(model.state.value.open!!.gone)
        server.profileFailure = ApiFailure(FailureKind.TIMEOUT); model.open(9); advanceUntilIdle()
        assertNotNull(model.state.value.open!!.error); assertFalse(model.state.value.open!!.gone); assertEquals("Still shown", 9L, model.state.value.open!!.person!!.id)
    }

    /** Older accounts whose names start the same way can fill whole pages first (#532 review). */
    @Test fun someoneIsFoundPastTheFirstPageAndOnlyADefiniteMissIsGone() = runTest(dispatcher) {
        val model = PeopleViewModel(server, server); advanceUntilIdle()
        server.pages = listOf(listOf(2L, 3L), listOf(4L, 5L), listOf(6L, 8L))
        model.open(8); advanceUntilIdle()
        assertEquals(8L, model.state.value.open!!.person!!.id)
        assertEquals(listOf("profile 8", "people 'Person8' EVERYONE ACCOUNT", "people 'Person8' EVERYONE ACCOUNT after p1",
            "people 'Person8' EVERYONE ACCOUNT after p2"), server.calls)
        // A page past their ID ends it: they aren't there.
        server.profileFailure = ApiFailure(FailureKind.HTTP, 404, "user_not_found")
        server.pages = listOf(listOf(2L, 3L), listOf(9L, 10L), listOf(11L))
        server.calls.clear(); model.open(8); advanceUntilIdle()
        assertTrue(model.state.value.open!!.gone); assertEquals(3, server.calls.size)
        // Pages that never reach them: after the bound nobody can say, and the account isn't called gone.
        server.pages = (1L..8L).map { listOf(it) }
        model.load(); advanceUntilIdle()
        server.calls.clear(); model.open(9); advanceUntilIdle()
        assertNull(model.state.value.open!!.profile)
        assertFalse(model.state.value.open!!.gone); assertEquals(1 + PeopleViewModel.LOOKUP_PAGES, server.calls.size)
    }

    private fun TestScope.lockdown(): LockdownViewModel {
        val model = LockdownViewModel(server, server.accounts); advanceUntilIdle()
        model.load(); advanceUntilIdle(); assertNotNull(model.state.value.lockdown); server.calls.clear()
        return model
    }
    private val LockdownViewModel.result get() = state.value.outcome?.result

    @Test fun turningItOnAsksWhoYouAreAndIsSentAgainOnlyForThat() = runTest(dispatcher) {
        val model = lockdown(); server.stepUp = true
        model.start(); assertFalse("Nobody is signed out by default", model.state.value.form!!.signOutOthers)
        model.edit { it.copy(message = "x".repeat(501)) }; model.confirm(); advanceUntilIdle(); assertEquals(emptyList<String>(), server.calls)
        model.edit { it.copy(message = "Back at ten", signOutOthers = true) }; model.confirm(); model.confirm(); advanceUntilIdle()
        assertNotNull(model.stepUp.value); assertEquals(1, server.calls.size)
        model.cancelVerification(); advanceUntilIdle()
        assertNull(model.state.value.working); assertEquals("What was typed stays", "Back at ten", model.state.value.form!!.message); assertFalse(server.on)
        model.confirm(); advanceUntilIdle(); model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(LockdownResult.DONE, model.result); assertEquals(3, model.state.value.outcome!!.signedOut); assertNull(model.state.value.form)
        assertEquals(listOf("set true Back at ten true", "set true Back at ten true", "set true Back at ten true"), server.calls)
        // Turning it off keeps the message, and says nothing about signing anyone out.
        model.askToEnd(); model.keep(); model.end(); advanceUntilIdle(); assertTrue(server.on)
        model.askToEnd(); model.end(); advanceUntilIdle()
        assertEquals("set false Back at ten false", server.calls.last()); assertFalse(model.state.value.lockdown!!.on); assertNull(model.state.value.outcome!!.signedOut)
    }

    @Test fun aLostAnswerIsReadOnceAndAnUnclearOneWaitsForCheck() = runTest(dispatcher) {
        val model = lockdown()
        server.after = { throw ApiFailure(FailureKind.TIMEOUT) }
        model.start(); model.confirm(); advanceUntilIdle()
        assertEquals(LockdownResult.DONE, model.result); assertEquals(listOf("set true null false", "lockdown"), server.calls)
        server.works = false; model.askToEnd(); model.end(); advanceUntilIdle(); assertEquals(LockdownResult.NOT_THERE, model.result); assertTrue(model.state.value.lockdown!!.on)
        server.after = { server.readFailure = ApiFailure(FailureKind.NETWORK); throw ApiFailure(FailureKind.NETWORK) }
        model.askToEnd(); model.end(); advanceUntilIdle(); assertEquals(LockdownResult.UNSURE, model.result)
        val sent = server.calls.count { it.startsWith("set") }
        model.start(); model.askToEnd(); model.end(); advanceUntilIdle()
        assertNull(model.state.value.form); assertEquals(sent, server.calls.count { it.startsWith("set") })
        server.readFailure = null; model.load(); advanceUntilIdle()
        assertEquals(LockdownResult.NOT_THERE, model.result); assertTrue(model.state.value.canChange); assertEquals(sent, server.calls.count { it.startsWith("set") })
    }

    @Test fun leavingNeverStopsAChangeThatWasSentButDropsOneThatWaitsForTheProof() = runTest(dispatcher) {
        val model = lockdown(); server.hold = CompletableDeferred()
        model.start(); model.confirm(); advanceUntilIdle()
        model.leave(); server.hold!!.complete(Unit); advanceUntilIdle()
        assertTrue(server.on); assertEquals("Its answer reaches nobody", LockdownUi(), model.state.value)
        server.hold = null; server.stepUp = true
        model.load(); advanceUntilIdle(); model.askToEnd(); model.end(); advanceUntilIdle(); assertNotNull(model.stepUp.value)
        model.leave(); advanceUntilIdle(); assertNull(model.stepUp.value); assertTrue(server.on)
    }

    @Test fun theStatusIsReadOncePerAsking() = runTest(dispatcher) {
        val model = ServerStatusViewModel(server); advanceUntilIdle(); assertTrue(server.calls.isEmpty())
        model.load(); model.load(); advanceUntilIdle(); assertEquals(listOf("status"), server.calls); assertNotNull(model.state.value.status)
        server.readFailure = ApiFailure(FailureKind.NETWORK); model.load(); advanceUntilIdle(); assertNotNull(model.state.value.status); assertNotNull(model.state.value.error)
        server.readFailure = ApiFailure(FailureKind.HTTP, 403, "forbidden"); model.load(); advanceUntilIdle(); assertEquals(ServerStatusUi(refused = true), model.state.value)
    }

    private class Server : AdminOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("super_admin"), 1, false)))
        val calls = mutableListOf<String>()
        var readFailure: ApiFailure? = null; var profileFailure: ApiFailure? = null
        var on = false; var message: String? = null
        var works = true; var stepUp = false; var after: (() -> Unit)? = null; var hold: CompletableDeferred<Unit>? = null

        /** When set, a search finds these pages of IDs, in ascending order as the server sends them; the list stays as it is. */
        var pages: List<List<Long>>? = null
        private fun person(id: Long) = DirectoryPerson(id, "Person$id", listOf("member"), AT, null, null, null, null)
        override suspend fun people(expected: SessionState, query: PeopleQuery, after: String?): PeoplePage {
            calls += "people '${query.search}' ${query.filter} ${query.sort}" + (after?.let { " after $it" } ?: "")
            readFailure?.let { throw it }
            val everyone = PeopleFilter.entries.associateWith { 1 }
            pages?.takeIf { query.search.isNotEmpty() }?.let { all -> val at = after?.removePrefix("p")?.toInt() ?: 0
                return PeoplePage(all[at].map(::person), everyone, "p${at + 1}".takeIf { at + 1 < all.size }) }
            return if (after == null) PeoplePage(listOf(person(8), person(9)), everyone, "next") else PeoplePage(listOf(person(9), person(10)), everyone, null)
        }
        override suspend fun status(expected: SessionState): ServerStatus {
            calls += "status"; readFailure?.let { throw it }
            return ServerStatus("3.10.0", "production", 1, 0.1, 1, 1, null, null, 1, 1, 1, 0, null, false, null, null, null)
        }
        private fun now(signedOut: Int? = null) = Lockdown(on, message ?: "Default", message, AT.takeIf { on }, signedOut)
        override suspend fun lockdown(expected: SessionState): Lockdown { calls += "lockdown"; readFailure?.let { throw it }; return now() }
        override suspend fun setLockdown(expected: SessionState, on: Boolean, message: String?, signOutOthers: Boolean): Lockdown {
            calls += "set $on $message $signOutOthers"
            if (stepUp) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required")
            hold?.await()
            if (works) { this.on = on; this.message = message }
            after?.invoke()
            return now(if (signOutOthers) 3 else 0)
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot {
            calls += "profile ${request.userId}"; profileFailure?.let { throw it }
            return ProfileSnapshot(BasicProfile(request.userId, "Person${request.userId}", "2026-10-19 10:00:00+00", null, false, false, null, false), null, true)
        }

        val accounts = object : AccountOperations {
            override val session = this@Server.session
            override suspend fun open() = object : AccountAccess {
                override fun ensureCurrent() = Unit
                override suspend fun export(): PersonalExport = error("Not asked for")
                override suspend fun verificationMethods() = VerificationMethods(mfaEnabled = false, hasPassword = true, recoveryCodesRemaining = 0)
                override suspend fun verifyPassword(password: String) { stepUp = false }
                override suspend fun verifyRecovery(code: String): Int = error("Not asked for")
                override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("Not asked for")
            }
        }
    }
    private companion object { val AT: Instant = Instant.parse("2026-12-01T10:00:00Z") }
}
