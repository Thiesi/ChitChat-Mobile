package io.github.thiesi.chitchat.app

import androidx.compose.ui.semantics.SemanticsActions
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.espresso.Espresso
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.policies.RulesOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.PendingReset
import io.github.thiesi.chitchat.core.session.ResetOutcome
import io.github.thiesi.chitchat.core.session.ResetSupport
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptance
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptanceStore
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel
import io.github.thiesi.chitchat.testing.openTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.height
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.onRoot
import org.junit.Rule
import org.junit.Test

/**
 * Forgot your password? (O4b2; recovery-key.md) through the real root: step 4a's discovery row, the reset form with its
 * pinned action, every outcome, the pending MFA step and its stop dialog, the cancel outcomes back on step 4a, and the
 * new-key display after a reset ahead of the guidelines and the shell. Nothing is ever resent.
 */
class PasswordResetJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val sessions = TestSessions().apply { resetSupport = ResetSupport.SUPPORTED }
    private val auth = AuthViewModel(sessions)
    private val settings = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = server))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })
    private val store = object : GuidelinesAcceptanceStore {
        override val accepted = MutableStateFlow<Set<GuidelinesAcceptance>>(emptySet())
        override suspend fun record(acceptance: GuidelinesAcceptance) { accepted.value = accepted.value + acceptance }
        override suspend fun forgetServer(origin: String) = Unit
    }
    private val rules = object : RulesOperations {
        override val state get() = sessions.state
        override suspend fun acceptRules(version: Int, expected: SessionState) = error("No rules in this fixture")
        override suspend fun refresh() = sessions.refresh()
    }
    private val guidelines = GuidelinesViewModel(rules, store)
    private val key = "a7k2b9qx-c4mz-d8rt-e2wn-f6hp"

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun secure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    private fun signInForm() {
        compose.runOnUiThread { compose.activity.setContent { Box(Modifier.fillMaxSize()) {
            TestChitChatApp(settings, auth, guidelines = guidelines)
        } } }
        compose.waitUntil(5_000) { exists("onboarding_sign_in") }
        compose.onNodeWithTag("onboarding_sign_in").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("sign_in_password") }
    }
    /**
     * #298's cause: performTextReplacement focuses the field, which also asks for the keyboard. When it opened between
     * scrolling to Forgot password? and tapping it, the pinned Sign in bar moved over the button and took the tap (run at
     * 9a016863: the bar went from y=548 to 313, the button sat at 316, and it got no tap). What's typed isn't tested here,
     * so the username is set without focus, and the keyboard stays out of it.
     */
    private fun enterUsername(name: String) {
        compose.onNodeWithTag("sign_in_username").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }
    }
    private fun resetForm(username: String = "Alice") {
        signInForm()
        enterUsername(username)
        forgotPassword()
        openResetForm()
    }

    /**
     * #298: the tap on Forgot password? and the wait for the reset form (the failing wait, :84 on main). The same scroll,
     * tap, wait and 5s deadline, no retry, extra wait or text. Single reads of the layout at four points (before the
     * scroll, after it and before the tap, right after the tap, and at the timeout); on timeout only, they and the click
     * path end to end are added as scalars, then the same failure is rethrown as the cause.
     */
    private fun openResetForm() {
        val beforeScroll = layoutSample()
        compose.onNodeWithTag("forgot_password").performScrollTo()
        val beforeTap = layoutSample()
        compose.onNodeWithTag("forgot_password").performClick()
        val afterTap = layoutSample()
        try { compose.waitUntil(5_000) { exists("reset_form") } }
        catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val now = sessions.state.value
            throw AssertionError("Reset form missing after the tap (#298): sampledAt=${android.os.SystemClock.uptimeMillis()}, " +
                "authFlow=${now.authFlow}, support=${now.reset.support}, busy=${now.busy}, pending=${now.reset.pending != null}, " +
                "phase=${now.phase}, beforeScroll={$beforeScroll}, beforeTap={$beforeTap}, afterTap={$afterTap}, " +
                "atTimeout={${layoutSample()}}, " +
                "taps=${auth.resetEntry.taps}, forwarded=${auth.resetEntry.forwarded}, " +
                "droppedActiveOperation=${auth.resetEntry.droppedActiveOperation}, flowRequests=${sessions.resetFlowRequests}, " +
                "refusedPending=${sessions.resetRefusedPending}, refusedSupport=${sessions.resetRefusedSupport}, " +
                "accepted=${sessions.resetAccepted}, form=${compose.onAllNodesWithTag("reset_form").fetchSemanticsNodes().size}", e)
        }
    }

    /**
     * One read of step 4a's layout, scalars only: each Forgot password? node in the unmerged tree (enabled, clipped
     * bounds, which read as zero once fully outside the scroller's viewport, and the unclipped position and size), the
     * scroller (bounds, scroll value and max), the pinned action (present means pinned; absent means in flow), the
     * password field and Sign in, the root size, the native window (IME and focus) and the uptime.
     */
    private fun layoutSample(): String {
        val at = android.os.SystemClock.uptimeMillis()
        fun bounds(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
            .take(2).joinToString("|") { "${it.boundsInRoot}" }.ifEmpty { "absent" }
        val buttons = compose.onAllNodesWithTag("forgot_password", useUnmergedTree = true).fetchSemanticsNodes()
        val button = buttons.take(3).joinToString("|") { node ->
            "enabled=${SemanticsProperties.Disabled !in node.config}, clipped=${node.boundsInRoot}, " +
                "position=${node.positionInRoot}, size=${node.size}" }.ifEmpty { "absent" }
        val scroller = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            hasAnyDescendant(hasTestTag("sign_in_password")), useUnmergedTree = true).fetchSemanticsNodes().take(2)
            .joinToString("|") { node -> val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
                "bounds=${node.boundsInRoot}, value=${range.value()}, max=${range.maxValue()}" }.ifEmpty { "absent" }
        val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().size
        return "at=$at, buttons=${buttons.size} [$button], scroller=[$scroller], pinned=${bounds("pinned_action")}, " +
            "password=${bounds("sign_in_password")}, signIn=${bounds("sign_in_submit")}, root=$root, " +
            "window=${io.github.thiesi.chitchat.testing.nativeInputWindow()}"
    }
    /**
     * #298: failure-only scalars for the intermittent API36 wait for Forgot password?. The same wait and 5s deadline, no
     * retry; on timeout only scalars are added (no text), then the same failure is rethrown as the cause.
     */
    private fun forgotPassword() {
        try { compose.waitUntil(5_000) { exists("forgot_password") } }
        catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val now = sessions.state.value
            val count = { tag: String -> compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size }
            val visits = compose.onAllNodes(SemanticsMatcher.keyIsDefined(io.github.thiesi.chitchat.feature.auth.ResetVisitState),
                useUnmergedTree = true).fetchSemanticsNodes().take(3)
                .joinToString("|") { it.config[io.github.thiesi.chitchat.feature.auth.ResetVisitState] }.ifEmpty { "none" }
            throw AssertionError("Forgot password? missing (#298): sampledAt=${android.os.SystemClock.uptimeMillis()}, " +
                "support=${now.reset.support}, phase=${now.phase}, busy=${now.busy}, generation=${now.generation}, " +
                "authFlow=${now.authFlow}, visit=$visits, button=${count("forgot_password")}, " +
                "static=${count("forgot_password_static")}, pending=${count("forgot_password_pending")}, " +
                "discoveries=${sessions.discoveries}", e)
        }
    }

    private fun fillAndSubmit() {
        compose.onNodeWithTag("reset_key").performScrollTo().performTextReplacement(key)
        compose.onNodeWithTag("reset_password").performScrollTo().performTextReplacement("a new fixture password")
        compose.onNodeWithTag("reset_confirmation").performScrollTo().performTextReplacement("a new fixture password")
        Espresso.closeSoftKeyboard()
        compose.waitUntil(5_000) { exists("reset_submit") }
        compose.onNodeWithTag("reset_submit").assertIsEnabled().performClick()
    }
    private fun pending(methods: List<String>): (SessionState) -> SessionState = {
        it.copy(reset = it.reset.copy(pending = PendingReset(methods, "2026-11-18T10:05:00+00:00")))
    }
    private fun text(tag: String, value: String) =
        compose.onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)))

    @Test fun theForgotRowStaysEmptyWhileCheckingThenShowsTheButtonOnce() {
        sessions.discoveryHold = CompletableDeferred()
        signInForm()
        compose.waitUntil(5_000) { exists("forgot_password_pending") }
        assertFalse("Nothing to read while checking", exists("forgot_password") || exists("forgot_password_static"))
        compose.runOnIdle { sessions.discoveryHold!!.complete(Unit) }
        compose.waitUntil(5_000) { exists("forgot_password") }
        compose.waitForIdle()
        assertEquals("One discovery GET per visit, never on recomposition", 1, sessions.discoveries)
    }

    @Test fun stepFourAOpenedWhileBusyAsksOnceItSettlesInTheReservedRow() {
        // #298: a refresh or Check again (busy, one generation) while step 4a is composed. The repository drops an ask while
        // busy; the row must not stay empty for the visit.
        compose.runOnUiThread { compose.activity.setContent { Box(Modifier.fillMaxSize()) {
            TestChitChatApp(settings, auth, guidelines = guidelines)
        } } }
        compose.waitUntil(5_000) { exists("onboarding_sign_in") }
        compose.runOnIdle { sessions.state.value = sessions.state.value.copy(busy = true) }
        compose.onNodeWithTag("onboarding_sign_in").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("forgot_password_pending") }
        compose.waitForIdle()
        assertEquals("Nothing asked while busy", 0, sessions.discoveries)
        assertFalse("The reserved row, never the static line", exists("forgot_password_static") || exists("forgot_password"))
        val reserved = compose.onNodeWithTag("forgot_password_pending").getUnclippedBoundsInRoot()
        compose.runOnIdle { sessions.state.value = sessions.state.value.copy(busy = false) }
        compose.waitUntil(5_000) { exists("forgot_password") }
        compose.waitForIdle()
        assertEquals("Exactly one discovery once settled", 1, sessions.discoveries)
        val filled = compose.onNodeWithTag("forgot_password").getUnclippedBoundsInRoot()
        assertEquals("The late result fills the reserved slot: same top", reserved.top.value, filled.top.value, 0.5f)
        assertEquals("and the same height, so nothing below moves", reserved.height.value, filled.height.value, 0.5f)
        // Quiet (O4b2): no live region, so its late appearance is never announced.
        assertTrue(compose.onAllNodes(hasTestTag("forgot_password") and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes().isEmpty())
        enterUsername("Alice")
        compose.waitForIdle()
        assertEquals("Typing never asks again", 1, sessions.discoveries)
        // The form opens only on a confirmed SUPPORTED, and the tap sends no discovery GET of its own.
        openResetForm()
        compose.waitForIdle()
        assertEquals("No extra GET from the tap", 1, sessions.discoveries)
    }

    @Test fun aReconnectStartsANewVisitThatAsksTheNewRuntimeOnce() {
        // Every runtime replacement bumps the generation, and the page is keyed on it: a new visit with one ask (#298).
        signInForm()
        compose.waitUntil(5_000) { exists("forgot_password") }
        assertEquals(1, sessions.discoveries)
        compose.runOnIdle { sessions.resetSupport = ResetSupport.UNSUPPORTED; sessions.discoveryHold = CompletableDeferred()
            sessions.state.value = sessions.state.value.copy(generation = sessions.state.value.generation + 1,
                reset = io.github.thiesi.chitchat.core.session.ResetState()) }
        compose.waitUntil(5_000) { exists("forgot_password_pending") }
        assertFalse("The empty reserved row: a new visit holds nothing over", exists("forgot_password") || exists("forgot_password_static"))
        compose.runOnIdle { sessions.discoveryHold!!.complete(Unit) }
        compose.waitUntil(5_000) { exists("forgot_password_static") }
        compose.waitForIdle()
        assertEquals("One ask of the new runtime, and its own answer", 2, sessions.discoveries)
        assertFalse(exists("forgot_password"))
    }

    /** #438: a check that failed keeps Forgot password?. Its tap checks again: another failure says so, a success opens. */
    @Test fun aFailedCheckKeepsTheButtonWhoseTapChecksAgainThenOpensTheForm() {
        sessions.resetSupport = ResetSupport.UNAVAILABLE
        signInForm()
        compose.waitUntil(5_000) { exists("forgot_password") }
        assertFalse("Never the static line", exists("forgot_password_static"))
        assertFalse("Nothing was tapped yet", exists("forgot_password_check_failed"))
        enterUsername("Alice")
        compose.onNodeWithTag("forgot_password").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("forgot_password_check_failed") }
        assertEquals("The visit's own and the tap's", 2, sessions.discoveries); assertFalse(exists("reset_form"))
        compose.runOnIdle { sessions.resetSupport = ResetSupport.SUPPORTED }
        compose.onNodeWithTag("forgot_password").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("reset_form") }
        assertEquals(3, sessions.discoveries); text("reset_username", "Alice")
    }

    @Test fun anUnsupportedServerShowsTheStaticLineInstead() {
        sessions.resetSupport = ResetSupport.UNSUPPORTED
        signInForm()
        compose.waitUntil(5_000) { exists("forgot_password_static") }
        assertFalse(exists("forgot_password"))
    }

    @Test fun aCompletedResetShowsTheNewKeyBeforeTheGuidelinesAndTheShell() {
        resetForm("Viewer")
        text("reset_username", "Viewer") // Prefilled from step 4a.
        assertTrue("Pinned while the keyboard is hidden", exists("reset_action_block"))
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("recovery_key_display") }
        assertEquals(Triple("Viewer", key, "a new fixture password"), sessions.lastReset)
        assertEquals("One POST", 1, sessions.resets)
        compose.onNodeWithText(compose.activity.getString(io.github.thiesi.chitchat.R.string.recovery_key_title_new)).assertExists()
        compose.onNodeWithText(compose.activity.getString(io.github.thiesi.chitchat.R.string.recovery_key_reset_note)).assertExists()
        assertTrue("FLAG_SECURE while the key shows", secure())
        assertFalse(exists("guidelines_screen")); assertFalse(exists("nav_tab_rooms"))
        compose.onNodeWithTag("recovery_key_continue").performScrollTo().performClick()
        compose.onNodeWithTag("recovery_key_saved").performClick()
        compose.waitUntil(5_000) { exists("guidelines_screen") }
        compose.onNodeWithTag("guidelines_agree").performScrollTo().performClick()
        compose.openTab("rooms").assertIsDisplayed()
    }

    @Test fun aRefusalKeepsTheFieldsShowsTheLineBesideTheActionAndPreparesAgain() {
        resetForm()
        sessions.nextReset = { it.copy(error = ApiFailure(FailureKind.HTTP, 400, "reset_failed")) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_failed") }
        assertTrue("The line sits in the action block", compose.onAllNodes(hasTestTag("reset_failed")
            and hasAnyAncestor(hasTestTag("reset_action_block"))).fetchSemanticsNodes().isNotEmpty())
        text("reset_key", key) // The key and passwords keep their text.
        compose.waitUntil(5_000) { sessions.state.value.reset.preparation == io.github.thiesi.chitchat.core.session.RegistrationPreparation.READY }
        compose.onNodeWithTag("reset_submit").assertIsEnabled()
        assertEquals("Never resent", 1, sessions.resets)
    }

    @Test fun aStaleChallengeSaysNothingWasSentBesideTheAction() {
        // Review (#294): the tap found an expired challenge, so nothing was sent and a fresh check runs (PL wording).
        resetForm()
        sessions.nextReset = { it.copy(error = ApiFailure(FailureKind.HTTP, 400, "reset_challenge_expired")) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_challenge_renewed") }
        assertTrue(compose.onAllNodes(hasTestTag("reset_challenge_renewed") and hasAnyAncestor(hasTestTag("reset_action_block")))
            .fetchSemanticsNodes().isNotEmpty())
        text("reset_key", key)
    }

    @Test fun anUnknownResetSaysWhatToDoAndSignInReturnsToStep4a() {
        resetForm()
        sessions.nextReset = { it.copy(reset = it.reset.copy(outcome = ResetOutcome.UNCERTAIN)) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_unknown") }
        compose.onNodeWithTag("reset_unknown").assertIsDisplayed() // Brought into view, not only announced.
        // The pinned primary is Sign in now, never another reset (PL J1).
        assertFalse("No Reset password while the password may have changed", exists("reset_submit"))
        assertTrue(compose.onAllNodes(hasTestTag("reset_unknown_sign_in") and hasAnyAncestor(hasTestTag("reset_action_block")))
            .fetchSemanticsNodes().isNotEmpty())
        val discoveries = sessions.discoveries
        compose.onNodeWithTag("reset_unknown_sign_in").performClick()
        compose.waitUntil(5_000) { exists("sign_in_password") }
        // Only navigation (TL): no reset POST and no new discovery GET; a deliberate retry stays via Forgot password?.
        compose.waitForIdle()
        assertEquals("Never resent", 1, sessions.resets)
        assertEquals("No network call on the way back", discoveries, sessions.discoveries)
        compose.onNodeWithTag("forgot_password").assertExists()
    }

    @Test fun thePendingStepTakesTheCodeAndCompletes() {
        resetForm()
        sessions.nextReset = pending(listOf("passkey", "recovery_code"))
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa") }
        compose.onNodeWithTag("reset_mfa_deadline").assertExists()
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("code-1234")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("reset_mfa_use_code").performClick()
        compose.waitUntil(5_000) { exists("recovery_key_display") }
    }

    @Test fun anErrorOnThePendingStepIsShownThere() {
        // Review (#294): the form's own lines don't exist on the MFA step, so its refusals use the screen's error line.
        resetForm()
        sessions.nextReset = pending(listOf("recovery_code"))
        sessions.nextResetCode = { it.copy(error = ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 30),
            retryAtMillis = System.currentTimeMillis() + 30_000) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa") }
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("code-1234")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("reset_mfa_use_code").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(compose.activity.getString(io.github.thiesi.chitchat.R.string.rate_limited))
            .fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("reset_mfa").assertExists()
    }

    @Test fun aPasskeyOnlyPendingResetCanOnlyBeCancelled() {
        resetForm()
        sessions.nextReset = pending(listOf("passkey"))
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa_passkey_only") }
        assertFalse(exists("reset_mfa_code")); assertFalse(exists("reset_mfa_use_code"))
        compose.onNodeWithTag("reset_cancel").assertExists()
    }

    @Test fun stopAsksFirstAndAnAcknowledgedCancelSaysNothingChanged() {
        resetForm()
        sessions.nextReset = pending(listOf("recovery_code"))
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa") }
        // Back asks too; Keep going stays.
        Espresso.pressBack()
        compose.onNodeWithTag("reset_keep_going").performClick()
        compose.onNodeWithTag("reset_mfa").assertExists()
        compose.onNodeWithTag("reset_cancel").performScrollTo().performClick()
        compose.onNodeWithTag("reset_stop").performClick()
        compose.waitUntil(5_000) { exists("reset_cancelled") }
        compose.onNodeWithTag("sign_in_password").assertExists()
        assertEquals(1, sessions.cancels)
    }

    @Test fun anUncertainCancelShowsTheLevelTwoBlockOnStep4a() {
        resetForm()
        sessions.nextReset = pending(listOf("recovery_code"))
        sessions.nextCancel = { it.copy(authFlow = AuthFlow.SIGN_IN,
            reset = it.reset.copy(pending = null, outcome = ResetOutcome.CANCEL_UNCERTAIN)) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa") }
        compose.onNodeWithTag("reset_cancel").performScrollTo().performClick()
        compose.onNodeWithTag("reset_stop").performClick()
        compose.waitUntil(5_000) { exists("reset_cancel_unknown") }
        assertFalse("Never \"nothing changed\"", exists("reset_cancelled"))
    }

    @Test fun anExpiredPendingResetReturnsToTheFormWithTheLine() {
        resetForm()
        sessions.nextReset = pending(listOf("recovery_code"))
        sessions.nextResetCode = { it.copy(reset = it.reset.copy(pending = null, outcome = ResetOutcome.EXPIRED)) }
        fillAndSubmit()
        compose.waitUntil(5_000) { exists("reset_mfa") }
        compose.onNodeWithTag("reset_mfa_code").performTextReplacement("code-1234")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("reset_mfa_use_code").performClick()
        compose.waitUntil(5_000) { exists("reset_expired") }
        compose.onNodeWithTag("reset_form").assertExists()
    }
}
