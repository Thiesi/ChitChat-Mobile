package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.SignInPlaces
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.placeLabel
import io.github.thiesi.chitchat.core.account.signInPlaces
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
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

/** Change password and Where you're signed in (docs/milestones/account-sign-in.md): one request per tap, never resent. */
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

    @Test fun signingOnePlaceOutReadsTheListAgainWhateverCameBack() = runTest(dispatcher) {
        val model = SignInPlacesViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        assertEquals(listOf("Firefox on Windows", "Pixel"), model.state.value.places!!.others.map { it.title })
        model.signOut(CURRENT); model.signOut("unknown"); advanceUntilIdle()
        assertEquals("Only another, listed place", 0, fake.signOuts)
        for ((answer, outcome) in listOf<Pair<ApiFailure?, PlacesOutcome>>(null to PlacesOutcome.SignedOut(null),
            ApiFailure(FailureKind.HTTP, 404, "session_not_found") to PlacesOutcome.SignedOut(null),
            ApiFailure(FailureKind.TIMEOUT) to PlacesOutcome.Unconfirmed)) {
            fake.signOutFailure = answer
            val reads = fake.reads; val posts = fake.signOuts
            model.signOut(PIXEL); advanceUntilIdle()
            assertEquals(outcome, model.state.value.outcome)
            assertEquals("Read once more", reads + 1, fake.reads)
            assertEquals("Posted once", posts + 1, fake.signOuts)
            assertNull(model.state.value.working)
        }
        fake.signOutFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        val reads = fake.reads
        model.signOut(PIXEL); advanceUntilIdle()
        assertTrue(model.state.value.outcome is PlacesOutcome.Failed)
        assertEquals("A definite refusal changed nothing, so nothing is read", reads, fake.reads)
        assertNotNull(model.state.value.places)
    }

    @Test fun signingEverywhereElseOutAsksWhoYouAreOnceAndCancelSendsNothingMore() = runTest(dispatcher) {
        val model = SignInPlacesViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        model.signOutOthers(); advanceUntilIdle()
        assertNotNull("Step-up shows", model.stepUp.value)
        model.cancelVerification(); advanceUntilIdle()
        assertNull(model.stepUp.value); assertNull(model.state.value.working)
        assertEquals("The refused request only", 1, fake.others)
        model.signOutOthers(); advanceUntilIdle()
        fake.wrongPassword = true
        model.verify("nope", StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals("step_up_invalid_credentials", model.stepUp.value!!.error!!.code)
        fake.wrongPassword = false
        // Over to an authenticator app and back: the prompt still waits, and nothing is sent or read meanwhile.
        val reads = fake.reads
        model.background(); advanceUntilIdle(); model.load(); advanceUntilIdle()
        assertNotNull(model.stepUp.value)
        assertEquals(2, fake.others); assertEquals(reads, fake.reads)
        model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        assertNull(model.stepUp.value)
        assertEquals(PlacesOutcome.SignedOut(2), model.state.value.outcome)
        assertEquals(3, fake.others)
    }

    @Test fun aFailedReadNeverLeavesAnOldListUp() = runTest(dispatcher) {
        val model = SignInPlacesViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        fake.readFailure = ApiFailure(FailureKind.NETWORK); fake.signOutFailure = ApiFailure(FailureKind.NETWORK)
        model.signOut(PIXEL); advanceUntilIdle()
        assertNull(model.state.value.places); assertNotNull(model.state.value.loadError)
        fake.readFailure = null
        model.load(); advanceUntilIdle()
        assertNotNull(model.state.value.places)
        fake.session.value = fake.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals("Another sign-in starts empty", SignInPlacesUiState(), model.state.value)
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

    @Test fun activityIsCoarseAndInThePhonesOwnDays() {
        val now = ZonedDateTime.of(2026, 12, 11, 8, 30, 0, 0, ZoneId.of("Europe/Berlin"))
        fun at(text: String) = placeActivity(OffsetDateTime.parse(text), now)
        assertEquals(PlaceActivity.LastHour, at("2026-12-11T07:00:00+00:00"))
        assertEquals("A phone clock a little behind", PlaceActivity.LastHour, at("2026-12-11T07:32:00+00:00"))
        assertEquals("23:30 UTC is 00:30 here", PlaceActivity.Today, at("2026-12-10T23:30:00+00:00"))
        assertEquals(PlaceActivity.Yesterday, at("2026-12-10T22:30:00+00:00"))
        assertTrue(at("2026-12-01T10:00:00+00:00") is PlaceActivity.On)
    }

    private class Accounts : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 2, false), signInPlacesOffered = true))
        var change: () -> PasswordChange = { PasswordChange.Changed }
        var hold: CompletableDeferred<Unit>? = null
        var changes = 0; var reads = 0; var signOuts = 0; var others = 0
        var signOutFailure: ApiFailure? = null
        var readFailure: ApiFailure? = null
        var wrongPassword = false
        private var verified = false
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, true, 0)
            override suspend fun verifyPassword(password: String) {
                if (wrongPassword) throw ApiFailure(FailureKind.HTTP, 403, "step_up_invalid_credentials")
                verified = true
            }
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun changePassword(current: String, next: String): PasswordChange { changes++; hold?.await(); return change() }
            override suspend fun signInPlaces(): SignInPlaces { reads++; readFailure?.let { throw it }; return signInPlaces(LIST) }
            override suspend fun signOutPlace(id: String) { signOuts++; signOutFailure?.let { throw it } }
            override suspend fun signOutOtherPlaces(): Int {
                others++
                if (!verified) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required")
                return 2
            }
        }
    }

    private companion object {
        val CURRENT = "c".repeat(43); val FIREFOX = "f".repeat(43); val PIXEL = "p".repeat(43)
        private fun row(id: String, current: Boolean, hint: String, label: String) =
            """{"id":"$id","current":$current,"created_at":"2026-11-09T12:00:00+00:00","last_active_at":"2026-11-09T12:05:00+00:00","client_hint":"$hint","device_label":$label}"""
        val LIST = """{"sessions":[${row(CURRENT, true, "ChitChat app on Android", "null")},${row(FIREFOX, false, "Firefox on Windows", "null")},${row(PIXEL, false, "ChitChat app on Android", "\"Pixel\"")}],"maximum_sessions":50}"""
    }
}
