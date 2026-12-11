package io.github.thiesi.chitchat.feature.account

import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.AuthenticatorSetup
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasskeyProblem
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.RecoveryCodes
import io.github.thiesi.chitchat.core.account.SignInRenewal
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.account.authenticatorCode
import io.github.thiesi.chitchat.core.account.authenticatorSetup
import io.github.thiesi.chitchat.core.account.recoveryCodes
import io.github.thiesi.chitchat.core.account.twoStepStatus
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.ui.qrSquares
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
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Two-step sign-in (docs/milestones/two-step-sign-in.md): every write once, and codes that arrive are always shown. */
@OptIn(ExperimentalCoroutinesApi::class)
class TwoStepViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Accounts()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.loaded() = TwoStepViewModel(fake).also { advanceUntilIdle(); it.load(); advanceUntilIdle() }
    private fun TestScope.inSetup() = loaded().also { it.beginSetup(); advanceUntilIdle(); it.setupOpened(); fake.calls.clear() }
    private fun http(status: Int, code: String) = ApiFailure(FailureKind.HTTP, status, code)

    @Test fun theFirstAuthenticatorBringsCodesThatStayUntilTheyAreSaved() = runTest(dispatcher) {
        val model = loaded()
        fake.stepUp = true
        model.beginSetup(); advanceUntilIdle()
        assertNotNull("Asks who you are first", model.stepUp.value)
        assertNull(model.state.value.setup)
        model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        val shown = model.state.value.setup!!
        assertTrue(shown.first); assertFalse(shown.replacing)
        assertFalse("No key in any string", model.state.value.toString().contains(SECRET))
        model.setupOpened()
        model.confirm("12345"); model.confirm("letter"); advanceUntilIdle()
        assertEquals("Six digits or nothing is sent", 0, fake.count("confirm"))
        fake.status = STATUS_APP
        model.confirm("123 456"); advanceUntilIdle()
        assertEquals("confirm 123456", fake.calls.single { it.startsWith("confirm") })
        val state = model.state.value
        assertNull(state.setup); assertEquals(TwoStepOutcome.AuthenticatorOn, state.outcome)
        assertEquals(CODES, state.codes!!.values); assertFalse(state.codesReplaced)
        assertFalse("No code in any string", state.toString().contains(CODES[0]))
        assertNotNull("The status is read again", state.status!!.authenticator)
        model.leave()
        assertNotNull("Leaving the screen keeps them up", model.state.value.codes)
        model.codesSaved()
        assertNull(model.state.value.codes)
        assertEquals("Nothing to cancel", 0, fake.count("cancel"))
    }

    @Test fun leavingWhileTheCodeIsOnItsWayStillShowsTheCodes() = runTest(dispatcher) {
        val model = inSetup()
        fake.hold = CompletableDeferred()
        model.confirm("123456"); advanceUntilIdle()
        model.confirm("123456"); model.closeSetup(model.state.value.setup!!.token); advanceUntilIdle()
        fake.hold!!.complete(Unit); fake.hold = null; advanceUntilIdle()
        assertEquals("Sent once, and not cancelled", listOf("confirm 123456"), fake.calls.filterNot { it == "status" })
        assertEquals(CODES, model.state.value.codes!!.values)
        assertNull(model.state.value.setup)
    }

    @Test fun aWrongCodeStaysAndAnExpiredSetupOnlyStartsAgain() = runTest(dispatcher) {
        val model = inSetup()
        val token = model.state.value.setup!!.token
        fake.confirmFailure = http(403, "invalid_totp")
        model.confirm("123456"); advanceUntilIdle()
        assertEquals(SetupProblem.WrongCode, model.state.value.setup!!.problem)
        fake.confirmFailure = http(409, "totp_enrollment_expired")
        model.confirm("123456"); advanceUntilIdle()
        assertEquals(SetupProblem.Expired, model.state.value.setup!!.problem)
        model.confirm("123456"); model.checkSetup(); advanceUntilIdle()
        assertEquals("Neither a code nor a check after it expired", 2, fake.count("confirm"))
        fake.beginFailure = ApiFailure(FailureKind.NETWORK)
        model.startAgain(); advanceUntilIdle()
        assertEquals("Start again stays the only choice", SetupProblem.Expired, model.state.value.setup!!.problem)
        fake.beginFailure = null
        model.startAgain(); advanceUntilIdle()
        assertNull(model.state.value.setup!!.problem)
        assertEquals("setup-3", model.state.value.setup!!.setup.id)
        assertTrue("Still this screen's setup", model.state.value.setup!!.opened)
        model.closeSetup(Any()); advanceUntilIdle()
        assertNotNull("Another screen's late end closes nothing", model.state.value.setup)
        model.closeSetup(token); advanceUntilIdle()
        assertNull(model.state.value.setup)
        assertEquals("cancel setup-3", fake.calls.last { it.startsWith("cancel") })
        assertEquals(1, fake.count("cancel"))
    }

    @Test fun aLostAnswerIsCheckedAndNeverSentAgain() = runTest(dispatcher) {
        val model = inSetup()
        fake.confirmFailure = ApiFailure(FailureKind.TIMEOUT)
        model.confirm("123456"); advanceUntilIdle()
        assertEquals(SetupProblem.Unknown, model.state.value.setup!!.problem)
        model.confirm("123456"); model.startAgain(); advanceUntilIdle()
        assertEquals(1, fake.count("confirm"))
        fake.statusFailure = ApiFailure(FailureKind.NETWORK)
        model.checkSetup(); advanceUntilIdle()
        assertEquals("A failed check settles nothing", SetupProblem.Unknown, model.state.value.setup!!.problem)
        fake.statusFailure = null
        model.checkSetup(); advanceUntilIdle()
        assertEquals(SetupProblem.NotTurnedOn, model.state.value.setup!!.problem)
        model.startAgain(); advanceUntilIdle()
        model.confirm("123456"); advanceUntilIdle()
        fake.status = STATUS_APP
        model.checkSetup(); advanceUntilIdle()
        assertNull(model.state.value.setup)
        assertEquals("On, but the first codes were lost", TwoStepOutcome.OnWithoutCodes, model.state.value.outcome)
    }

    @Test fun aReplacementIsToldFromTheOldOneByItsDate() = runTest(dispatcher) {
        fake.status = STATUS_APP
        val model = inSetup()
        assertTrue(model.state.value.setup!!.replacing)
        fake.confirmFailure = ApiFailure(FailureKind.TIMEOUT)
        model.confirm("123456"); advanceUntilIdle()
        model.checkSetup(); advanceUntilIdle()
        assertEquals("The old one is still the one", SetupProblem.NotTurnedOn, model.state.value.setup!!.problem)
        model.startAgain(); advanceUntilIdle()
        model.confirm("123456"); advanceUntilIdle()
        fake.status = STATUS_APP.replace("2026-12-01", "2026-12-11")
        model.checkSetup(); advanceUntilIdle()
        assertEquals("A replacement keeps the codes it has", TwoStepOutcome.AuthenticatorOn, model.state.value.outcome)
    }

    @Test fun aServerThatCannotDoItClosesTheSetup() = runTest(dispatcher) {
        val model = inSetup()
        fake.confirmFailure = http(503, "totp_unavailable")
        model.confirm("123456"); advanceUntilIdle()
        assertNull(model.state.value.setup)
        assertEquals(TwoStepOutcome.AuthenticatorUnavailable, model.state.value.outcome)
    }

    @Test fun newCodesThatNeverArrivedAreSaidToBeLost() = runTest(dispatcher) {
        fake.status = STATUS_APP
        val model = loaded()
        fake.codesFailure = ApiFailure(FailureKind.TIMEOUT)
        model.replaceCodes(); model.replaceCodes(); advanceUntilIdle()
        assertEquals(1, fake.count("codes"))
        assertEquals(TwoStepOutcome.CodesLost, model.state.value.outcome)
        fake.codesFailure = null
        model.replaceCodes(); advanceUntilIdle()
        assertTrue(model.state.value.codesReplaced); assertEquals(CODES, model.state.value.codes!!.values)
    }

    @Test fun removingAsksTheServerOnceAndReadsTheStatusAgain() = runTest(dispatcher) {
        fake.status = STATUS_APP
        val model = loaded()
        model.removeAuthenticator(); advanceUntilIdle()
        assertEquals("The only method isn't offered", 0, fake.count("remove"))
        fake.status = STATUS_BOTH
        model.load(); advanceUntilIdle()
        for ((failure, outcome) in listOf(null to TwoStepOutcome.AuthenticatorRemoved, http(409, "last_mfa_method") to TwoStepOutcome.LastMethod,
            http(404, "totp_not_found") to TwoStepOutcome.Unconfirmed, ApiFailure(FailureKind.TIMEOUT) to TwoStepOutcome.Unconfirmed)) {
            fake.removeFailure = failure
            val reads = fake.count("status")
            model.removeAuthenticator(); advanceUntilIdle()
            assertEquals(outcome, model.state.value.outcome)
            assertEquals(reads + 1, fake.count("status"))
        }
        assertEquals(4, fake.count("remove"))
        fake.removeFailure = null
        model.removePasskey(4); advanceUntilIdle()
        assertEquals(TwoStepOutcome.PasskeyRemoved, model.state.value.outcome)
        model.renamePasskey(4, "  "); model.renamePasskey(4, "x".repeat(81)); advanceUntilIdle()
        assertEquals(0, fake.count("rename"))
        model.renamePasskey(4, " Desk key "); advanceUntilIdle()
        assertEquals("rename 4 Desk key", fake.calls.single { it.startsWith("rename") })
    }

    @Test fun theFirstPasskeyBringsTheCodesAndIsSentOnce() = runTest(dispatcher) {
        val model = loaded()
        model.addPasskey("  "); model.addPasskey("x".repeat(81)); advanceUntilIdle()
        assertEquals("No name, no passkey", 0, fake.count("create"))
        fake.stepUp = true
        model.addPasskey(" My phone "); advanceUntilIdle()
        assertNotNull("Asks who you are first", model.stepUp.value)
        fake.status = STATUS_BOTH
        model.verify("yes", StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(listOf("create", "create", "add My phone answer"), fake.calls.filterNot { it == "status" })
        assertEquals(TwoStepOutcome.PasskeyAdded, model.state.value.outcome)
        assertEquals(CODES, model.state.value.codes!!.values); assertFalse(model.state.value.codesReplaced)
        assertEquals(1, model.state.value.status!!.passkeys.size)
    }

    @Test fun aPasskeyThatWasNotAddedSaysWhy() = runTest(dispatcher) {
        val model = loaded()
        for ((code, problem) in listOf("passkey_cancelled" to PasskeyProblem.CANCELLED, "passkey_exists_here" to PasskeyProblem.EXISTS)) {
            fake.createFailure = ApiFailure(FailureKind.HTTP, code = code)
            model.addPasskey("My phone"); advanceUntilIdle()
            assertEquals(TwoStepOutcome.PasskeyNotAdded(problem), model.state.value.outcome)
        }
        assertEquals("The server never heard of it", 0, fake.count("add"))
        fake.createFailure = null
        fake.addFailure = http(403, "webauthn_origin_mismatch")
        model.addPasskey("My phone"); advanceUntilIdle()
        assertEquals(TwoStepOutcome.PasskeyNotAdded(PasskeyProblem.UNAVAILABLE), model.state.value.outcome)
        // A lost answer: the account's first codes are gone if it was added, and the status says whether it was.
        fake.addFailure = ApiFailure(FailureKind.TIMEOUT)
        model.addPasskey("My phone"); advanceUntilIdle()
        assertEquals(TwoStepOutcome.Unconfirmed, model.state.value.outcome)
        fake.onAdd = { fake.status = STATUS_BOTH }
        model.addPasskey("My phone"); advanceUntilIdle()
        assertEquals(TwoStepOutcome.PasskeyWithoutCodes, model.state.value.outcome)
        assertNull(model.state.value.codes); assertEquals(3, fake.count("add"))
    }

    @Test fun cancellingTheProofSendsNothingMoreAndTurningOffSettles() = runTest(dispatcher) {
        fake.status = STATUS_APP; fake.stepUp = true
        val model = loaded()
        model.turnOff(); advanceUntilIdle()
        assertNotNull(model.stepUp.value); assertTrue(model.state.value.working)
        model.leave(); advanceUntilIdle()
        assertNull(model.stepUp.value); assertFalse(model.state.value.working)
        assertEquals("The refused request only", 1, fake.count("off"))
        fake.stepUp = false
        for ((renewal, outcome) in listOf(SignInRenewal.NotChanged to TwoStepOutcome.NotTurnedOff, SignInRenewal.Unknown to TwoStepOutcome.Unconfirmed)) {
            fake.renewal = renewal
            model.turnOff(); advanceUntilIdle()
            assertEquals(outcome, model.state.value.outcome)
        }
        fake.session.value = fake.session.value.copy(generation = 2); advanceUntilIdle()
        assertEquals("Another sign-in starts empty", TwoStepUiState(), model.state.value)
    }

    @Test fun aStatusThatCannotBeReadIsNeverAnOldOne() = runTest(dispatcher) {
        fake.status = STATUS_BOTH
        val model = loaded()
        fake.statusFailure = ApiFailure(FailureKind.NETWORK)
        model.removePasskey(4); advanceUntilIdle()
        assertNull(model.state.value.status); assertNotNull(model.state.value.loadError)
        fake.statusFailure = null
        model.load(); advanceUntilIdle()
        assertNotNull(model.state.value.status); assertNull(model.state.value.loadError)
    }

    @Test fun answersAreAllOrNothing() {
        val both = twoStepStatus(STATUS_BOTH)
        assertEquals(listOf("Laptop key"), both.passkeys.map { it.label }); assertEquals(8, both.codesLeft)
        assertTrue(both.canRemoveAuthenticator); assertTrue(both.canRemovePasskey)
        assertFalse(twoStepStatus(STATUS_APP).canRemoveAuthenticator)
        assertFalse("An authenticator the server can't use is no other way in",
            twoStepStatus(STATUS_BOTH.replace("\"totp\":{\"enabled\":true,\"available\":true", "\"totp\":{\"enabled\":true,\"available\":false")).canRemovePasskey)
        for (broken in listOf(STATUS_BOTH.replace("\"enabled\":true", "\"enabled\":\"true\""), STATUS_BOTH.replace("\"id\":4", "\"id\":0"),
            STATUS_BOTH.replace("\"recovery_codes_remaining\":8", "\"recovery_codes_remaining\":-1"), "{}", "[]"))
            assertEquals(FailureKind.INCOMPATIBLE, (runCatching { twoStepStatus(broken) }.exceptionOrNull() as ApiFailure).kind)
        assertEquals(SECRET, authenticatorSetup(SETUP).secret)
        for (broken in listOf(SETUP.replace("SHA1", "SHA256"), SETUP.replace("\"digits\":6", "\"digits\":8"), SETUP.replace("otpauth://totp", "https://evil"), SETUP.replace("totp/x", "totp/ü"),
            SETUP.replace(SECRET, "lower")))
            assertEquals(FailureKind.INCOMPATIBLE, (runCatching { authenticatorSetup(broken) }.exceptionOrNull() as ApiFailure).kind)
        assertEquals(CODES, recoveryCodes("""{"recovery_codes":["${CODES[0]}","${CODES[1]}"]}""").values)
        assertTrue(recoveryCodes("""{"recovery_codes":[]}""").values.isEmpty())
        assertEquals("A code in another shape is shown, never lost", listOf("abcd efgh"), recoveryCodes("""{"recovery_codes":["abcd efgh"]}""").values)
        for (broken in listOf("7", "\"\"", "\"a\\nb-cdef\"", "\"${"a".repeat(65)}\""))
            assertEquals(broken, FailureKind.INCOMPATIBLE, (runCatching { recoveryCodes("""{"recovery_codes":[$broken]}""") }.exceptionOrNull() as ApiFailure).kind)
        for (label in listOf("\"\"", "\"\\u200B\"", "null"))
            assertEquals("The list survives a name that can't be shown", listOf(4L to ""),
                twoStepStatus(STATUS_BOTH.replace("\"Laptop key\"", label)).passkeys.map { it.id to it.label })
        assertEquals("123456", authenticatorCode("123-456")); assertNull(authenticatorCode("12345")); assertNull(authenticatorCode("１23456"))
    }

    /** The drawn squares read back as exactly the text, so a scanner gets the server's own setup link. */
    @Test fun theQrCodeReadsBackAsTheSetupLink() {
        val text = "otpauth://totp/The%20Common%20Room:J%C3%BCrgen?secret=$SECRET&issuer=The%20Common%20Room&algorithm=SHA1&digits=6&period=30"
        val squares = qrSquares(text)!!
        val matrix = BitMatrix(squares.size)
        for (y in 0 until squares.size) for (x in 0 until squares.size) if (squares.dark(x, y)) matrix.set(x, y)
        val read = Decoder().decode(matrix)
        assertEquals(text, read.text); assertEquals("No character set marker", 1, read.symbologyModifier)
        assertNull("Only ASCII", qrSquares("otpauth://totp/ü"))
        assertNull("Too long for one code", qrSquares("x".repeat(5_000)))
    }

    private class Accounts : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 2, false), authenticatorOffered = true))
        val calls = mutableListOf<String>()
        fun count(name: String) = calls.count { it.startsWith(name) }
        var status = STATUS_OFF
        var stepUp = false
        var hold: CompletableDeferred<Unit>? = null
        var statusFailure: ApiFailure? = null; var beginFailure: ApiFailure? = null; var confirmFailure: ApiFailure? = null
        var codesFailure: ApiFailure? = null; var removeFailure: ApiFailure? = null
        var createFailure: ApiFailure? = null; var addFailure: ApiFailure? = null; var onAdd: () -> Unit = {}
        var renewal: SignInRenewal = SignInRenewal.Renewed
        private var setups = 0
        override suspend fun open() = object : AccountAccess {
            private fun call(name: String, failure: ApiFailure? = null) {
                calls += name
                if (stepUp) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required")
                failure?.let { throw it }
            }
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, true, 0)
            override suspend fun verifyPassword(password: String) { stepUp = false }
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun twoStepStatus() = run { calls += "status"; statusFailure?.let { throw it }; twoStepStatus(status) }
            override suspend fun beginAuthenticator(): AuthenticatorSetup { setups++; call("begin", beginFailure)
                return AuthenticatorSetup("setup-$setups", SECRET, "otpauth://totp/x") }
            override suspend fun confirmAuthenticator(setup: AuthenticatorSetup, code: String): RecoveryCodes {
                call("confirm $code"); hold?.await(); confirmFailure?.let { throw it }; return RecoveryCodes(CODES)
            }
            override suspend fun cancelAuthenticator(setup: AuthenticatorSetup) = call("cancel ${setup.id}")
            override suspend fun removeAuthenticator() = call("remove", removeFailure)
            override suspend fun createPasskey(): String { call("create", createFailure); return "answer" }
            override suspend fun addPasskey(label: String, credential: String): RecoveryCodes {
                onAdd(); call("add $label $credential", addFailure); return RecoveryCodes(CODES)
            }
            override suspend fun renamePasskey(id: Long, label: String) = call("rename $id $label")
            override suspend fun removePasskey(id: Long) = call("passkey $id")
            override suspend fun replaceRecoveryCodes(): RecoveryCodes { call("codes", codesFailure); return RecoveryCodes(CODES) }
            override suspend fun turnOffTwoStep(): SignInRenewal { call("off"); return renewal }
        }
    }

    private companion object {
        const val SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"
        val CODES = listOf("0123-4567-89AB-CDEF-0123-4567", "FEDC-BA98-7654-3210-FEDC-BA98")
        const val STATUS_OFF = """{"mfa":{"available":true,"enabled":false,"required_by_admin_policy":false,"credentials":[],"recovery_codes_remaining":0,"totp":{"enabled":false,"available":true,"created_at":null,"last_used_at":null}}}"""
        private const val TOTP = """"totp":{"enabled":true,"available":true,"created_at":"2026-12-01T10:00:00+00:00","last_used_at":null}"""
        const val STATUS_APP = """{"mfa":{"available":true,"enabled":true,"required_by_admin_policy":false,"credentials":[],"recovery_codes_remaining":10,$TOTP}}"""
        const val STATUS_BOTH = """{"mfa":{"available":true,"enabled":true,"required_by_admin_policy":false,"credentials":[{"id":4,"label":"Laptop key","backup_state":true,"created_at":"2026-11-02T10:00:00+00:00","last_used_at":null}],"recovery_codes_remaining":8,$TOTP}}"""
        const val SETUP = """{"enrollment_id":"abcdefghijklmnop","secret":"$SECRET","otpauth_uri":"otpauth://totp/x?secret=$SECRET","algorithm":"SHA1","digits":6,"period_seconds":30}"""
    }
}
