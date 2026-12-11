package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.SignInMethods
import io.github.thiesi.chitchat.core.account.SignInPlaces
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.placeLabel
import io.github.thiesi.chitchat.core.account.signInMethods
import io.github.thiesi.chitchat.core.account.signInPlaces
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.BrowserSignIn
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

    // Sign-in methods (docs/milestones/sign-in-methods.md).
    @Test fun connectingWaitsInTheBrowserAcrossASwitchAndReadsTheListAgain() = runTest(dispatcher) {
        val model = SignInMethodsViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        assertEquals(listOf("Google"), model.state.value.methods!!.connected.map { it.provider.label })
        model.connect(GOOGLE); advanceUntilIdle()
        assertEquals("Already connected", 0, fake.connects)
        fake.verified = true; fake.hold = CompletableDeferred()
        model.connect(DISCORD); model.connect(DISCORD); advanceUntilIdle()
        assertEquals("discord", model.state.value.working)
        val reads = fake.methodReads
        fake.session.value = fake.session.value.copy(browser = BrowserSignIn(DISCORD, BrowserPurpose.CONNECT)); advanceUntilIdle()
        model.background(); advanceUntilIdle(); model.load(); advanceUntilIdle()
        assertEquals("Still waiting for the person", "discord", model.state.value.working); assertEquals(reads, fake.methodReads)
        fake.session.value = fake.session.value.copy(browser = null)
        fake.hold!!.complete(Unit); advanceUntilIdle()
        assertEquals(MethodsOutcome.Connected("Discord"), model.state.value.outcome)
        assertEquals(1, fake.connects); assertEquals(reads + 1, fake.methodReads)
        fake.hold = CompletableDeferred(); model.connect(DISCORD); advanceUntilIdle()
        model.background(); advanceUntilIdle()
        assertNull("Nothing waits for the person, so it ends", model.state.value.working)
        model.connect(DISCORD); advanceUntilIdle(); model.cancel(); advanceUntilIdle()
        assertNull(model.state.value.working); assertNull(model.state.value.outcome)
    }

    @Test fun disconnectingNeverSendsTheLastWayInAndSaysWhatTheServerKept() = runTest(dispatcher) {
        val model = SignInMethodsViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle()
        model.disconnect(GOOGLE); advanceUntilIdle()
        assertEquals("Known to be the last one", 0, fake.disconnects)
        fake.hasPassword = true; model.load(); advanceUntilIdle()
        model.disconnect(GOOGLE); advanceUntilIdle()
        assertNotNull(model.stepUp.value)
        model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(MethodsOutcome.Disconnected("Google"), model.state.value.outcome); assertEquals(2, fake.disconnects)
        for ((answer, outcome) in listOf(ApiFailure(FailureKind.HTTP, 409, "last_sign_in_method") to MethodsOutcome.LastWayIn,
            ApiFailure(FailureKind.HTTP, 404, "identity_not_found") to MethodsOutcome.Disconnected("Google"),
            ApiFailure(FailureKind.TIMEOUT) to MethodsOutcome.Unconfirmed)) {
            fake.disconnectFailure = answer
            val reads = fake.methodReads; val posts = fake.disconnects
            model.disconnect(GOOGLE); advanceUntilIdle()
            assertEquals(outcome, model.state.value.outcome)
            assertEquals(reads + 1, fake.methodReads); assertEquals("Posted once", posts + 1, fake.disconnects)
        }
    }

    /** Leaving never cuts off a change that was sent: it settles, and the list is read again. */
    @Test fun aSentDisconnectSettlesAfterTheScreenIsLeft() = runTest(dispatcher) {
        val model = SignInMethodsViewModel(fake); advanceUntilIdle()
        fake.hasPassword = true; fake.verified = true; model.load(); advanceUntilIdle()
        for (leave in listOf(model::leave, model::background)) {
            fake.disconnectHold = CompletableDeferred()
            val reads = fake.methodReads; val posts = fake.disconnects
            model.disconnect(GOOGLE); advanceUntilIdle()
            leave(); model.cancel(); advanceUntilIdle()
            assertEquals("Still on its way", "google", model.state.value.working)
            fake.disconnectHold!!.complete(Unit); advanceUntilIdle()
            assertEquals(MethodsOutcome.Disconnected("Google"), model.state.value.outcome); assertNull(model.state.value.working)
            assertEquals("Sent once", posts + 1, fake.disconnects); assertEquals("Read again", reads + 1, fake.methodReads)
        }
        // Refused for want of a proof with nobody there to give one: nothing changed, and no question waits.
        fake.verified = false; fake.disconnectHold = CompletableDeferred()
        val posts = fake.disconnects
        model.disconnect(GOOGLE); advanceUntilIdle(); model.leave()
        fake.disconnectHold!!.complete(Unit); advanceUntilIdle()
        assertNull(model.stepUp.value); assertNull(model.state.value.working); assertNull(model.state.value.outcome)
        assertEquals(posts + 1, fake.disconnects)
        fake.disconnectHold = null
        model.load(); advanceUntilIdle(); model.disconnect(GOOGLE); advanceUntilIdle()
        assertNotNull("Back on the screen, it asks again", model.stepUp.value)
    }

    /** The browser takes as long as the person does: the dialog stays usable, a refusal stays in it, and one at a time. */
    @Test fun confirmingInTheBrowserKeepsTheDialogOpen() = runTest(dispatcher) {
        fake.providers = listOf(GOOGLE); fake.password = false
        val model = SignInPlacesViewModel(fake); advanceUntilIdle()
        model.load(); advanceUntilIdle(); model.signOutOthers(); advanceUntilIdle()
        model.verify("nope", StepUpProof.PASSWORD); advanceUntilIdle()
        assertFalse("No password to ask for", fake.verified)
        fake.confirmHold = CompletableDeferred()
        model.verify("google", StepUpProof.PROVIDER); model.verify("google", StepUpProof.PROVIDER); advanceUntilIdle()
        assertEquals(1, fake.confirms); assertFalse(model.stepUp.value!!.busy)
        model.background(); advanceUntilIdle()
        assertNotNull("Over to the browser and back", model.stepUp.value)
        fake.confirmHold!!.completeExceptionally(ApiFailure(FailureKind.HTTP, 410, "code_expired")); advanceUntilIdle()
        assertEquals("code_expired", model.stepUp.value!!.error!!.code)
        fake.confirmHold = null
        model.verify("google", StepUpProof.PROVIDER); advanceUntilIdle()
        assertNull(model.stepUp.value); assertEquals(PlacesOutcome.SignedOut(2), model.state.value.outcome)
    }

    @Test fun aFirstPasswordAsksWhoYouAreAndCancelKeepsTheForm() = runTest(dispatcher) {
        val model = PasswordViewModel(fake); advanceUntilIdle()
        model.set("new"); advanceUntilIdle()
        assertNotNull(model.stepUp.value); assertTrue(model.state.value.sending)
        model.cancelVerification(); advanceUntilIdle()
        assertNull(model.stepUp.value); assertEquals(PasswordUiState(), model.state.value)
        model.set("new"); advanceUntilIdle(); model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(PasswordUiState(), model.state.value); assertEquals(3, fake.sets)
    }

    @Test fun theMethodsListIsAllOrNothing() {
        val list = signInMethods(methods(false))
        assertEquals("Google", list.connected.single().provider.label); assertNull(list.connected.single().lastUsedAt)
        assertTrue(list.isLast("google")); assertFalse(signInMethods(methods(true)).isLast("google"))
        for (broken in listOf(methods(false).replace("\"has_password\":false", "\"has_password\":\"false\""), methods(false).replace("2026-10-04T12:00:00+00:00", "once"),
            methods(false).replace("\"provider\":\"google\",", ""), "[]", "{}"))
            assertEquals(FailureKind.INCOMPATIBLE, (runCatching { signInMethods(broken) }.exceptionOrNull() as ApiFailure).kind)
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
        var verified = false
        var providers = emptyList<SignInProvider>()
        var password = true
        var hasPassword = false
        var connects = 0; var disconnects = 0; var methodReads = 0; var confirms = 0; var sets = 0
        var disconnectFailure: ApiFailure? = null
        var disconnectHold: CompletableDeferred<Unit>? = null
        var confirmHold: CompletableDeferred<Unit>? = null
        private fun proven() { if (!verified) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required") }
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, password, 0, providers = providers)
            override suspend fun confirmInBrowser(provider: String) { confirms++; confirmHold?.await(); verified = true }
            override suspend fun connect(provider: String) { proven(); connects++; hold?.await() }
            override suspend fun disconnect(provider: String) { disconnects++; disconnectHold?.await(); proven(); disconnectFailure?.let { throw it } }
            override suspend fun signInMethods(): SignInMethods { methodReads++; return signInMethods(methods(hasPassword)) }
            override suspend fun setPassword(next: String): PasswordChange { sets++; proven(); return PasswordChange.Changed }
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
        val GOOGLE = SignInProvider("google", "Google"); val DISCORD = SignInProvider("discord", "Discord")
        fun methods(password: Boolean) =
            """{"providers":[],"identities":[{"provider":"google","label":"Google","linked_at":"2026-10-04T12:00:00+00:00","last_used_at":null}],"has_password":$password}"""
        val CURRENT = "c".repeat(43); val FIREFOX = "f".repeat(43); val PIXEL = "p".repeat(43)
        private fun row(id: String, current: Boolean, hint: String, label: String) =
            """{"id":"$id","current":$current,"created_at":"2026-11-09T12:00:00+00:00","last_active_at":"2026-11-09T12:05:00+00:00","client_hint":"$hint","device_label":$label}"""
        val LIST = """{"sessions":[${row(CURRENT, true, "ChitChat app on Android", "null")},${row(FIREFOX, false, "Firefox on Windows", "null")},${row(PIXEL, false, "ChitChat app on Android", "\"Pixel\"")}],"maximum_sessions":50}"""
    }
}
