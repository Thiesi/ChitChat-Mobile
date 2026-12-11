package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = Accounts()
    private lateinit var model: AccountViewModel
    private var writes = 0
    private val destination = ExportDestination { bytes, current -> current(); assertEquals("private fixture", bytes.decodeToString()); writes++ }
    @Before fun setUp() { Dispatchers.setMain(dispatcher); model = AccountViewModel(fake) }
    @After fun tearDown() { model.cancel(); Dispatchers.resetMain() }

    private fun start(destination: ExportDestination = this.destination) {
        assertTrue(model.chooseDestination())
        model.destinationSelected(destination, 1)
    }

    @Test fun cancelledOrUnsolicitedPickerResultNeverContactsServer() = runTest(dispatcher) {
        model.destinationSelected(destination, 1)
        assertTrue(model.chooseDestination())
        model.destinationSelected(null, 1)
        advanceUntilIdle()
        assertEquals(0, fake.opens)
        assertEquals(0, writes)
        assertEquals(ExportStage.CANCELLED, model.state.value.stage)
    }

    @Test fun passwordVerificationRetriesOnceAndWipesTransientExportBytes() = runTest(dispatcher) {
        start(); advanceUntilIdle()
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
        model.verify("", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(0, fake.passwords)
        model.verify("  exact fixture password  ", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals("  exact fixture password  ", fake.lastPassword)
        assertEquals(2, fake.exports)
        assertEquals(1, writes)
        assertEquals(ExportStage.SAVED, model.state.value.stage)
        assertTrue(fake.bytes.all { it == 0.toByte() })
    }

    @Test fun wrongPasswordAllowsCorrectionWithoutResubmittingProtectedAction() = runTest(dispatcher) {
        fake.passwordFailure = ApiFailure(FailureKind.HTTP, 403, "step_up_invalid_credentials")
        start(); advanceUntilIdle()
        model.verify("wrong fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
        assertFalse(model.state.value.verificationBusy)
        assertEquals(1, fake.exports)
        fake.passwordFailure = null
        model.verify("correct fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(2, fake.passwords)
        assertEquals(2, fake.exports)
        assertEquals(1, writes)
    }

    @Test fun secondStepUpRejectionDoesNotLoopOrWriteAFile() = runTest(dispatcher) {
        fake.rejectEvenAfterVerification = true
        start(); advanceUntilIdle()
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertEquals(2, fake.exports)
        assertEquals(1, fake.passwords)
        assertEquals(0, writes)
    }

    @Test fun metadataNeverOffersPasswordForMfaOrPasswordlessAccounts() = runTest(dispatcher) {
        fake.methods = VerificationMethods(false, false, 0)
        start(); advanceUntilIdle()
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(0, fake.passwords)
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
        model.cancel()
        fake.methods = VerificationMethods(true, true, 8)
        start(); advanceUntilIdle()
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(0, fake.passwords)
    }

    @Test fun policyUpgradeRefreshesMethodsAndRequiresStrongerVerification() = runTest(dispatcher) {
        start(); advanceUntilIdle()
        fake.methods = VerificationMethods(true, true, 8)
        fake.passwordFailure = ApiFailure(FailureKind.HTTP, 403, "passkey_step_up_required")
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertTrue(model.state.value.methods!!.mfaEnabled)
        assertEquals(1, fake.exports)
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); advanceUntilIdle()
        assertEquals(ExportStage.SAVED, model.state.value.stage)
        assertEquals(7, model.state.value.remainingCodes)
        assertEquals(1, fake.recoveries)
        assertEquals(2, fake.exports)
    }

    @Test fun ambiguousRecoveryIsNotReplayedAndWarnsThatCodeMayBeSpent() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8)
        fake.recoveryFailure = ApiFailure(FailureKind.TIMEOUT)
        start(); advanceUntilIdle()
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertTrue(model.state.value.recoveryMayBeSpent)
        assertEquals(1, fake.exports)
        assertEquals(1, fake.recoveries)
        assertEquals(0, writes)
    }

    // --- #436 T1: the authenticator as a step-up proof ---
    private val totp = io.github.thiesi.chitchat.core.account.StepUpProof.TOTP
    private val withAuthenticator = VerificationMethods(true, true, 0, totpUsable = true)

    @Test fun issue436AnAuthenticatorCodeVerifiesOnceAndTheActionRunsOnce() = runTest(dispatcher) {
        fake.methods = withAuthenticator
        start(); advanceUntilIdle()
        model.verify("012345", totp); advanceUntilIdle()
        assertEquals("012345", fake.lastTotp)
        assertEquals(1, fake.totps); assertEquals(0, fake.recoveries); assertEquals(0, fake.passwords)
        assertEquals(2, fake.exports); assertEquals(1, writes)
        assertEquals(ExportStage.SAVED, model.state.value.stage)
        assertNull("No recovery count from an authenticator", model.state.value.remainingCodes)
    }

    @Test fun issue436TheAuthenticatorIsOnlySentWhenUsable() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8)
        start(); advanceUntilIdle()
        model.verify("012345", totp); advanceUntilIdle()
        assertEquals(0, fake.totps)
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
    }

    @Test fun issue436AWrongCodeKeepsTheDialogAndNothingIsResent() = runTest(dispatcher) {
        fake.methods = withAuthenticator
        fake.totpFailure = ApiFailure(FailureKind.HTTP, 403, "invalid_totp")
        start(); advanceUntilIdle()
        model.verify("111111", totp); advanceUntilIdle()
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
        assertEquals("invalid_totp", model.state.value.error?.code)
        assertFalse(model.state.value.verificationBusy)
        assertEquals(1, fake.totps); assertEquals(1, fake.exports)
    }

    @Test fun issue436AnUnavailableAuthenticatorIsHiddenForTheRestOfTheDialogAndNotAmbiguous() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8, totpUsable = true)
        fake.totpFailure = ApiFailure(FailureKind.HTTP, 503, "totp_unavailable")
        start(); advanceUntilIdle()
        model.verify("012345", totp); advanceUntilIdle()
        val state = model.state.value
        assertEquals(ExportStage.VERIFYING, state.stage)
        assertFalse(state.methods!!.totpUsable)
        assertEquals("The recovery choice remains", 8, state.methods.recoveryCodesRemaining)
        assertFalse(state.recoveryMayBeSpent)
        model.verify("012345", totp); advanceUntilIdle()
        assertEquals("Not offered again", 1, fake.totps)
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); advanceUntilIdle()
        assertEquals(ExportStage.SAVED, model.state.value.stage)
    }

    @Test fun issue436AnyOther503EndsTheActionAsToday() = runTest(dispatcher) {
        for (failure in listOf(ApiFailure(FailureKind.HTTP, 503, null), ApiFailure(FailureKind.HTTP, 503, "maintenance_lockdown"))) {
            fake.methods = withAuthenticator
            fake.totpFailure = failure
            start(); advanceUntilIdle()
            model.verify("012345", totp); advanceUntilIdle()
            assertEquals("${failure.code}", ExportStage.FAILED, model.state.value.stage)
            assertFalse(model.state.value.recoveryMayBeSpent)
            model.cancel(); model = AccountViewModel(fake)
        }
    }

    @Test fun issue436AnAmbiguousCodeEndsTheActionWithoutTheSpentNoticeAndIsNeverResent() = runTest(dispatcher) {
        fake.methods = withAuthenticator
        fake.totpFailure = ApiFailure(FailureKind.TIMEOUT)
        start(); advanceUntilIdle()
        model.verify("012345", totp); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertFalse("Authenticator codes aren't finite (TL 4)", model.state.value.recoveryMayBeSpent)
        assertEquals(1, fake.totps); assertEquals(1, fake.exports); assertEquals(0, writes)
    }

    @Test fun aWaitingProofSurvivesASwitchToAnotherApp() = runTest(dispatcher) {
        start(); advanceUntilIdle()
        model.background(); advanceUntilIdle()
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
        assertEquals("Nothing is sent meanwhile", 0, fake.passwords)
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(ExportStage.SAVED, model.state.value.stage)
        assertEquals(1, fake.passwords); assertEquals(2, fake.exports); assertEquals(1, writes)
    }

    @Test fun leavingCancelsWaitingVerificationAndNeverRetriesIt() = runTest(dispatcher) {
        start(); advanceUntilIdle()
        model.cancel(); advanceUntilIdle()
        model.verify("fixture", io.github.thiesi.chitchat.core.account.StepUpProof.PASSWORD); advanceUntilIdle()
        assertEquals(ExportStage.CANCELLED, model.state.value.stage)
        assertNull(model.state.value.methods)
        assertEquals(0, fake.passwords)
        assertEquals(1, fake.exports)
    }

    @Test fun pickerMayBackgroundAppButDoesNotCarryAcrossAccountChanges() = runTest(dispatcher) {
        assertTrue(model.chooseDestination())
        model.background()
        assertEquals(ExportStage.CHOOSING, model.state.value.stage)
        fake.session.value = fake.session.value.copy(generation = 2, phase = SessionPhase.SIGNED_OUT, user = null)
        advanceUntilIdle()
        model.destinationSelected(destination, 1); advanceUntilIdle()
        assertEquals(0, fake.opens)
        assertEquals(ExportStage.IDLE, model.state.value.stage)
    }

    @Test fun backgroundDuringRecoveryWarnsThatTheInFlightCodeMayBeSpent() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8)
        fake.waitForRecovery = true
        start(); advanceUntilIdle()
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); runCurrent()
        model.background(); advanceUntilIdle()
        assertEquals(ExportStage.CANCELLED, model.state.value.stage)
        assertTrue(model.state.value.recoveryMayBeSpent)
        assertEquals(1, fake.recoveries)
        assertEquals(1, fake.exports)
    }

    @Test fun providerWriteFailureWipesBytesAndNeverClaimsSuccess() = runTest(dispatcher) {
        fake.verified = true
        start(ExportDestination { _, _ -> throw ApiFailure(FailureKind.STORAGE) }); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertEquals(FailureKind.STORAGE, model.state.value.error!!.kind)
        assertTrue(fake.bytes.all { it == 0.toByte() })
        assertEquals(1, fake.exports)
    }

    @Test fun oldPickerCannotExportANewAccountsDataEvenIfAnotherPickerIsPending() = runTest(dispatcher) {
        assertTrue(model.chooseDestination())
        fake.session.value = fake.session.value.copy(generation = 2)
        advanceUntilIdle()
        assertTrue(model.chooseDestination())
        model.destinationSelected(destination, 1); advanceUntilIdle()
        assertEquals(0, fake.opens)
        assertEquals(ExportStage.CHOOSING, model.state.value.stage)
    }

    /** #323a: mfa_recovery's local gate (no request) is the same definite refusal: the code isn't spent. */
    @Test fun aLocallyGatedRecoveryCodeIsDefiniteAndNotSpent() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8)
        fake.recoveryFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited", 30, localGate = true)
        start(); advanceUntilIdle()
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertFalse(model.state.value.recoveryMayBeSpent)
    }

    @Test fun definiteRecoveryRejectionDoesNotClaimTheCodeMayBeSpent() = runTest(dispatcher) {
        fake.methods = VerificationMethods(true, true, 8)
        fake.recoveryFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        start(); advanceUntilIdle()
        model.verify("UNUSED-FIXTURE-CODE", io.github.thiesi.chitchat.core.account.StepUpProof.RECOVERY_CODE); advanceUntilIdle()
        assertEquals(ExportStage.FAILED, model.state.value.stage)
        assertFalse(model.state.value.recoveryMayBeSpent)
        assertEquals(1, fake.recoveries)
    }

    @Test fun cancellationDuringWriteWipesBytesAndDoesNotShowSaved() = runTest(dispatcher) {
        fake.verified = true
        start(ExportDestination { _, current -> current(); awaitCancellation() }); runCurrent()
        model.background(); advanceUntilIdle()
        assertEquals(ExportStage.CANCELLED, model.state.value.stage)
        assertTrue(fake.bytes.all { it == 0.toByte() })
    }

    @Test fun destinationReturnWaitsForForegroundRevalidation() = runTest(dispatcher) {
        assertTrue(model.chooseDestination())
        fake.session.value = fake.session.value.copy(busy = true)
        model.destinationSelected(destination, 1); runCurrent()
        assertEquals(0, fake.opens)
        fake.session.value = fake.session.value.copy(busy = false)
        advanceUntilIdle()
        assertEquals(1, fake.opens)
        assertEquals(ExportStage.VERIFYING, model.state.value.stage)
    }

    private class Accounts : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Alice", listOf("member"), 1, false)))
        var opens = 0; var exports = 0; var passwords = 0; var recoveries = 0; var totps = 0
        var totpFailure: ApiFailure? = null
        var lastTotp: String? = null
        var verified = false
        var rejectEvenAfterVerification = false
        var methods = VerificationMethods(false, true, 8)
        var passwordFailure: ApiFailure? = null
        var recoveryFailure: ApiFailure? = null
        var waitForRecovery = false
        var lastPassword: String? = null
        val bytes = "private fixture".encodeToByteArray()
        override suspend fun open(): AccountAccess {
            opens++
            val generation = session.value.generation
            return object : AccountAccess {
                override fun ensureCurrent() {
                    if (session.value.generation != generation || session.value.phase != SessionPhase.AUTHENTICATED)
                        throw CancellationException("Fixture session changed")
                }
                override suspend fun export(): PersonalExport {
                    ensureCurrent(); exports++
                    if (!verified || rejectEvenAfterVerification) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required")
                    return PersonalExport(bytes)
                }
                override suspend fun verificationMethods() = methods
                override suspend fun verifyPassword(password: String) {
                    passwords++; lastPassword = password
                    passwordFailure?.let { throw it }
                    verified = true
                }
                override suspend fun createRecoveryKey(): io.github.thiesi.chitchat.core.account.CreatedRecoveryKey = error("No recovery key in this fixture")
                override suspend fun verifyTotp(code: String) {
                    totps++; lastTotp = code
                    totpFailure?.let { throw it }; verified = true
                }
                override suspend fun verifyRecovery(code: String): Int {
                    recoveries++
                    if (waitForRecovery) awaitCancellation()
                    recoveryFailure?.let { throw it }; verified = true
                    return methods.recoveryCodesRemaining - 1
                }
            }
        }
    }
}
