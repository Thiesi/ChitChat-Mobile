package io.github.thiesi.chitchat.feature.auth

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.account.StepUpProof
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.PendingReset
import io.github.thiesi.chitchat.core.session.ResetSupport
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * #436 T2 (PL J2, J3): the authenticator code at the pending sign-in and in step-up. A switch clears the field and never
 * moves focus (an unfocused field stays unfocused, a focused one keeps it), so it never brings up the keyboard; the code
 * is in composition memory only, so it's gone after ON_STOP and after a recreation; each code is one call. Text goes in
 * by semantics: the native keyboard journeys are covered elsewhere, and none of these asserts needs the IME. The reset's
 * MFA step: its authenticator code is one completeResetTotp call, its recovery code one completeResetRecovery call, and
 * an unavailable authenticator leaves the recovery code (or, with none, the passkey-only line).
 */
class AuthenticatorCodeJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sessions = TestSessions().apply { requireMfa = true; mfaMethods = setOf("passkey", "recovery_code", "totp") }
    private val auth = AuthViewModel(sessions)
    private val settings = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address,
            theme = ThemePreference.LIGHT))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun text(tag: String): String = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    /** The field's label is among its merged text (hasText matches any item, never the typed text alone). */
    private fun assertLabel(tag: String, label: String) { compose.onNodeWithTag(tag).assert(hasText(label)) }

    private fun pendingSignIn() {
        compose.setContent { TestChitChatApp(settings, auth) }
        compose.waitUntil(5_000) { !settings.state.value.loading && exists("onboarding_sign_in") }
        compose.onNodeWithTag("onboarding_sign_in").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("sign_in_username") }
        compose.onNodeWithTag("sign_in_username").performScrollTo().performTextReplacement("Viewer")
        compose.onNodeWithTag("sign_in_password").performScrollTo().performTextReplacement("fixture-password")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("sign_in_submit").performClick()
        compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.PENDING_MFA && exists("mfa_code") }
    }

    @Test fun theSwitchClearsTheFieldAndNeverMovesFocus() {
        pendingSignIn()
        val authenticator = context.getString(R.string.authenticator_code)
        assertLabel("mfa_code", authenticator)
        // Unfocused: the switch leaves it unfocused (no focus request, so no keyboard).
        compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_authenticator") }
        compose.onNodeWithTag("mfa_code").assertIsNotFocused()
        assertLabel("mfa_code", context.getString(R.string.recovery_code))
        // Focused with text: the switch clears it and focus stays on the same field.
        compose.onNodeWithTag("mfa_code").performTextReplacement("UNUSED-FIXTURE-CODE")
        compose.onNodeWithTag("mfa_code").assertIsFocused()
        compose.onNodeWithTag("mfa_switch_authenticator").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_recovery") }
        assertEquals("Cleared by the switch", "", text("mfa_code"))
        assertLabel("mfa_code", authenticator)
        compose.onNodeWithTag("mfa_code").assertIsFocused()
        assertEquals("Nothing sent by switching", 0, sessions.totps + sessions.recoveries)
    }

    @Test fun anAuthenticatorCodeIsOneCallAndSignsIn() {
        pendingSignIn()
        compose.onNodeWithTag("mfa_code").performTextReplacement("012345")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("mfa_submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.AUTHENTICATED }
        assertEquals(1, sessions.totps); assertEquals(0, sessions.recoveries)
    }

    @Test fun theCodeIsGoneAfterOnStopAndAfterRecreation() {
        pendingSignIn()
        compose.onNodeWithTag("mfa_code").performTextReplacement("012345")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("ON_STOP clears it", "", text("mfa_code"))
        compose.onNodeWithTag("mfa_code").performTextReplacement("012345")
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { TestChitChatApp(settings, auth) } }
        compose.waitUntil(5_000) { exists("mfa_code") }
        assertEquals("Not kept across a recreation", "", text("mfa_code"))
        assertLabel("mfa_code", context.getString(R.string.authenticator_code))
        assertEquals(0, sessions.totps)
    }

    /** Signs in to the reset's MFA step with [methods] pending (the fake's reset reply), through the real form. */
    private fun pendingReset(methods: List<String>, totpUnavailable: Boolean = false) {
        sessions.resetSupport = ResetSupport.SUPPORTED
        sessions.nextReset = { it.copy(reset = it.reset.copy(pending = PendingReset(methods, null, totpUnavailable))) }
        compose.setContent { TestChitChatApp(settings, auth) }
        compose.waitUntil(5_000) { !settings.state.value.loading && exists("onboarding_sign_in") }
        compose.onNodeWithTag("onboarding_sign_in").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("forgot_password") }
        compose.runOnIdle { auth.startReset("Viewer") }
        compose.waitUntil(5_000) { exists("reset_form") }
        compose.onNodeWithTag("reset_key").performScrollTo().performTextReplacement("a7k2b9qx-c4mz-d8rt-e2wn-f6hp")
        compose.onNodeWithTag("reset_password").performScrollTo().performTextReplacement("a new fixture password")
        compose.onNodeWithTag("reset_confirmation").performScrollTo().performTextReplacement("a new fixture password")
        // O4b2: the reset form's action block is absent while the IME is up, so the keyboard closes first (as
        // PasswordResetJourneyTest.fillAndSubmit).
        Espresso.closeSoftKeyboard()
        compose.waitUntil(5_000) { exists("reset_submit") }
        compose.onNodeWithTag("reset_submit").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { exists("reset_mfa") }
    }

    /** Review (push, 807c010): the reset's authenticator code goes to completeResetTotp; the switch clears and moves no focus. */
    @Test fun theResetsAuthenticatorCodeIsOneTotpCall() {
        pendingReset(listOf("recovery_code", "totp"))
        assertLabel("reset_mfa_code", context.getString(R.string.authenticator_code))
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("UNUSED-FIXTURE-CODE")
        compose.onNodeWithTag("reset_mfa_code").assertIsFocused()
        compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_authenticator") }
        assertEquals("Cleared by the switch", "", text("reset_mfa_code"))
        assertLabel("reset_mfa_code", context.getString(R.string.reset_mfa_code_label))
        compose.onNodeWithTag("reset_mfa_code").assertIsFocused()
        compose.onNodeWithTag("mfa_switch_authenticator").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_recovery") }
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("012345")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("reset_mfa_use_code").performClick()
        compose.waitUntil(5_000) { sessions.totps == 1 }
        compose.waitForIdle()
        assertEquals(1, sessions.totps); assertEquals("Not sent as a recovery code", 0, sessions.recoveries)
    }

    @Test fun theResetsRecoveryCodeAfterTheSwitchIsOneRecoveryCall() {
        pendingReset(listOf("recovery_code", "totp"))
        compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_authenticator") }
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("FIXTURE-RECOVERY")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("reset_mfa_use_code").performClick()
        compose.waitUntil(5_000) { sessions.recoveries == 1 }
        compose.waitForIdle()
        assertEquals(1, sessions.recoveries); assertEquals("Not sent as an authenticator code", 0, sessions.totps)
    }

    @Test fun anUnavailableAuthenticatorLeavesTheRecoveryCodeOrThePasskeyLine() {
        pendingReset(listOf("recovery_code", "totp"), totpUnavailable = true)
        assertLabel("reset_mfa_code", context.getString(R.string.reset_mfa_code_label))
        assertEquals("No way back to the authenticator", false, exists("mfa_switch_authenticator"))
        assertEquals(false, exists("mfa_switch_recovery"))
    }

    @Test fun anUnavailableAuthenticatorWithNoRecoveryCodeShowsThePasskeyOnlyLine() {
        pendingReset(listOf("passkey", "totp"), totpUnavailable = true)
        assertEquals(true, exists("reset_mfa_passkey_only"))
        assertEquals("Nothing to enter", false, exists("reset_mfa_code"))
    }

    @Test fun stepUpOffersTheAuthenticatorFirstAndEachProofOnce() {
        val proofs = mutableListOf<StepUpProof>()
        compose.setContent {
            StepUpDialog("Fixture step-up title", VerificationMethods(true, false, 3, totpUsable = true), busy = false,
                errorMessage = null, onVerify = { _, proof -> proofs += proof }, onCancel = {})
        }
        assertLabel("step_up_secret", context.getString(R.string.authenticator_code))
        compose.onNodeWithTag("step_up_secret").performTextReplacement("012345")
        compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_authenticator") }
        assertEquals("Cleared by the switch", "", text("step_up_secret"))
        compose.onNodeWithTag("step_up_secret").assertIsFocused()
        compose.onNodeWithTag("mfa_switch_authenticator").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("mfa_switch_recovery") }
        compose.onNodeWithTag("step_up_secret").performTextReplacement("012345")
        compose.onNodeWithTag("step_up_secret").performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(StepUpProof.TOTP), proofs)
    }

    @Test fun withNoRecoveryCodesLeftTheStepUpOffersNoSwitch() {
        compose.setContent {
            StepUpDialog("Fixture step-up title", VerificationMethods(true, false, 0, totpUsable = true), busy = false,
                errorMessage = null, onVerify = { _, _ -> }, onCancel = {})
        }
        compose.waitForIdle()
        assertEquals(false, exists("mfa_switch_recovery"))
        assertLabel("step_up_secret", context.getString(R.string.authenticator_code))
    }
}
