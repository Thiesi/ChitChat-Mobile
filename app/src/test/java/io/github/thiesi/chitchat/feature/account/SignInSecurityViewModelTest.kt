package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.placeLabel
import io.github.thiesi.chitchat.core.account.signInPlaces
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Change password (docs/milestones/account-sign-in.md): one request per tap, never resent; and decoding the signed-in places. */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInSecurityViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Accounts()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun oneTapIsOneChangeAndARefusalStaysUntilTheNextEdit() = runTest(dispatcher) {
        val model = PasswordViewModel(fake); advanceUntilIdle()
        fake.change = { PasswordChange.WrongCurrentPassword }
        fake.hold = CompletableDeferred()
        model.change("old", "new"); model.change("old", "new"); advanceUntilIdle()
        assertTrue(model.state.value.sending)
        model.edited()
        assertTrue("An edit never hides a running change", model.state.value.sending)
        fake.hold!!.complete(Unit); advanceUntilIdle()
        assertEquals(1, fake.changes)
        assertEquals(PasswordUiState(outcome = PasswordChange.WrongCurrentPassword), model.state.value)
        model.edited()
        assertEquals(PasswordUiState(), model.state.value)
        assertFalse("No password in any string", model.state.value.toString().contains("new"))
    }

    @Test fun anUnknownChangeStaysSaidUntilASessionReadSettlesIt() = runTest(dispatcher) {
        val model = PasswordViewModel(fake); advanceUntilIdle()
        fake.change = { fake.session.value = fake.session.value.copy(passwordUnconfirmed = true); PasswordChange.Unknown }
        model.change("old", "new"); advanceUntilIdle()
        model.edited()
        assertEquals("Editing doesn't settle it", PasswordChange.Unknown, model.state.value.outcome)
        fake.session.value = fake.session.value.copy(busy = true); advanceUntilIdle()
        assertEquals(PasswordChange.Unknown, model.state.value.outcome)
        fake.session.value = fake.session.value.copy(busy = false, passwordUnconfirmed = false); advanceUntilIdle()
        assertEquals(PasswordChange.NotChanged, model.state.value.outcome)
        assertEquals(1, fake.changes)
    }

    @Test fun theListIsAllOrNothingAndItsLabelsAreOneSafeLine() {
        val places = signInPlaces(LIST)
        assertEquals(50, places.maximum)
        assertEquals("ChitChat app on Android", places.places.first { it.current }.title)
        assertFalse(places.places.first().toString().contains("Android"))
        assertEquals("Pixel evil", placeLabel("‮Pixel\n evil\u0007 "))
        assertNull(placeLabel(" ​ "))
        for (broken in listOf(LIST.replace("\"current\":true", "\"current\":\"true\""), LIST.replace(PIXEL, "short"),
            LIST.replace("\"current\":false", "\"current\":true"), LIST.replace("\"maximum_sessions\":50", "\"maximum_sessions\":0"),
            LIST.replace(PIXEL, CURRENT), LIST.replace("2026-11-09T12:05:00+00:00", "yesterday"), "[]", "{}"))
            assertEquals(FailureKind.INCOMPATIBLE, (runCatching { signInPlaces(broken) }.exceptionOrNull() as ApiFailure).kind)
    }

    private class Accounts : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 2, false)))
        var change: () -> PasswordChange = { PasswordChange.Changed }
        var hold: CompletableDeferred<Unit>? = null
        var changes = 0
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, true, 0)
            override suspend fun verifyPassword(password: String) = error("unused")
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun changePassword(current: String, next: String): PasswordChange { changes++; hold?.await(); return change() }
        }
    }

    private companion object {
        val CURRENT = "c".repeat(43); val FIREFOX = "f".repeat(43); val PIXEL = "p".repeat(43)
        private fun row(id: String, current: Boolean, hint: String, label: String) =
            """{"id":"$id","current":$current,"created_at":"2026-11-09T12:00:00+00:00","last_active_at":"2026-11-09T12:05:00+00:00","client_hint":"$hint","device_label":$label}"""
        val LIST = """{"sessions":[${row(CURRENT, true, "ChitChat app on Android", "null")},${row(FIREFOX, false, "Firefox on Windows", "null")},${row(PIXEL, false, "ChitChat app on Android", "\"Pixel\"")}],"maximum_sessions":50}"""
    }
}
