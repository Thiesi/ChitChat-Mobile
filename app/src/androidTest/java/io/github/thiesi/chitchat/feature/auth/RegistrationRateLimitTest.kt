package io.github.thiesi.chitchat.feature.auth

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #445 (TL, PL): register.php's own 429 is definite. Its wait shows first in the block above Create on the existing
 * polite carrier, with no top line or countdown and no live region on Create. When the wait ends, the form prepares one
 * fresh check (the fake's challenge GET) and never registers again. The ticker is composition-bound: nothing runs while
 * the app is in the background, and returning after the deadline prepares exactly once.
 */
class RegistrationRateLimitTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sessions = TestSessions().apply { registrationEnabled = true }
    private val auth = AuthViewModel(sessions)
    private val settings = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })

    private fun rateLimited(seconds: Long?) = ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = seconds)

    /** Opens Create and taps it once, refused with [failure]. Returns the prepares that ran before the tap. */
    private fun openAndSubmit(failure: ApiFailure): Int {
        compose.setContent { TestChitChatApp(settings, auth) }
        compose.waitUntil(5_000) { !settings.state.value.loading }
        compose.onNodeWithTag("onboarding_create").performScrollTo().performClick()
        compose.waitUntil(5_000) { sessions.state.value.registration == RegistrationPreparation.READY }
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("Alice")
        compose.onNodeWithTag("registration_password").performScrollTo().performTextReplacement("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performScrollTo().performTextReplacement("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performImeAction()
        val before = sessions.prepares
        sessions.nextRegistrationFailure = failure
        compose.onNodeWithTag("registration_submit").performClick()
        compose.waitUntil(5_000) { sessions.state.value.registrationAttempt == 1L && !sessions.state.value.busy }
        compose.waitForIdle()
        return before
    }

    private fun carrier() = compose.onNodeWithTag("registration_block_refusal", useUnmergedTree = true)
    private fun description(): String? = carrier().fetchSemanticsNode().config
        .let { if (SemanticsProperties.ContentDescription in it) it[SemanticsProperties.ContentDescription].single() else null }
    /** The attempt's parity space, as every refusal carrier (#426 B). */
    private fun spoken(text: String) = if (sessions.state.value.registrationAttempt % 2 == 1L) "$text " else text
    /** The carrier has no text semantics (only its description), so any node with these texts is the top line or countdown. */
    private fun assertNoTopLineOrCountdown() {
        for (top in listOf(context.getString(R.string.rate_limited), "Try again in "))
            assertTrue("No top line or countdown: $top", compose.onAllNodesWithText(top, substring = true).fetchSemanticsNodes().isEmpty())
    }
    private fun assertCreateHasNoLiveRegion() = compose.onNodeWithTag("registration_submit")
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

    @Test fun aKnownWaitShowsInTheBlockWithNoTopLineAndNothingRunsDuringIt() {
        val before = openAndSubmit(rateLimited(300))
        val minutes = context.resources.getQuantityString(R.plurals.wait_about_minutes, 5, 5)
        assertEquals(spoken(context.getString(R.string.registration_rate_wait, minutes)), description())
        carrier().assertIsDisplayed()
        assertNoTopLineOrCountdown()
        assertCreateHasNoLiveRegion()
        compose.onNodeWithTag("registration_submit").assertIsNotEnabled()
        assertTrue("Nothing focused", compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
        Thread.sleep(1_500) // Several ticks of the screen's 1 s ticker: the words never change, nothing is prepared.
        compose.waitForIdle()
        assertEquals(spoken(context.getString(R.string.registration_rate_wait, minutes)), description())
        assertEquals("No check during the wait", before, sessions.prepares)
        assertEquals("One register POST", 1, sessions.registrations)
    }

    @Test fun anUnknownWaitShowsTheUnknownForm() {
        openAndSubmit(rateLimited(null))
        assertEquals(spoken(context.getString(R.string.registration_rate_wait_unknown)), description())
        assertNoTopLineOrCountdown()
        assertCreateHasNoLiveRegion()
    }

    /** TL: a 1 s wait, then exactly one prepare (the challenge GET) and no second register; the line goes silently. */
    @Test fun afterTheWaitOneFreshCheckAndNoRegister() {
        val before = openAndSubmit(rateLimited(1))
        compose.waitUntil(5_000) { sessions.prepares == before + 1 }
        Thread.sleep(1_500)
        compose.waitForIdle()
        assertEquals("Exactly one prepare", before + 1, sessions.prepares)
        assertEquals("No second register POST", 1, sessions.registrations)
        assertEquals(RegistrationPreparation.READY, sessions.state.value.registration)
        assertNull("The carrier is silent again", description())
        assertNoTopLineOrCountdown()
        assertCreateHasNoLiveRegion()
    }

    /** TL: backgrounded across the deadline, nothing runs; on return after it, exactly one prepare. */
    @Test fun backgroundedAtTheDeadlineNothingRunsAndTheReturnPreparesOnce() {
        val before = openAndSubmit(rateLimited(5))
        assertEquals("Still inside the wait when backgrounded", before, sessions.prepares)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(6_500) // Past the 5 s deadline while stopped.
        assertEquals("Nothing ran in the background", before, sessions.prepares)
        assertEquals(1, sessions.registrations)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(5_000) { sessions.prepares == before + 1 }
        Thread.sleep(1_500)
        compose.waitForIdle()
        assertEquals("Exactly one prepare on return", before + 1, sessions.prepares)
        assertEquals("No second register POST", 1, sessions.registrations)
    }
}
