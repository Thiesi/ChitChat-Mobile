package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #426 B (PL, TL): a refusal of the registration form shows on its field or first in the block above Create, on a
 * persistent carrier node. Each refused tap is one change of that node (a trailing space flipped by the attempt's
 * parity), an edit clears its field's line silently, rotation keeps it byte-identical, and nothing requests focus or the
 * keyboard. Transport, session, 429 and 503 refusals stay on the screen's top line.
 */
class RegistrationRefusalTest {
    @get:Rule val compose = createComposeRule()
    @Volatile private var imeBottom = 0
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val rules = PolicyDiscovery(PolicyLink("https://chat.example.test/rules", 4, "2026-11-08T12:00:00+00:00"), null, null)
    private val sessions = TestSessions().apply {
        registrationEnabled = true
        nextConnect = { it.copy(installationName = "The Common Room", public = it.public!!.copy(policies = rules)) }
    }
    private val auth = AuthViewModel(sessions)
    private val settings = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })
    private val carriers = listOf("registration_username_refusal", "registration_password_refusal",
        "registration_birth_date_refusal", "registration_block_refusal")

    @androidx.compose.runtime.Composable
    private fun App() {
        val bottom = WindowInsets.ime.getBottom(LocalDensity.current)
        SideEffect { imeBottom = bottom }
        Box(Modifier.fillMaxSize()) { TestChitChatApp(settings, auth) }
    }

    private fun open() {
        compose.waitUntil(5_000) { !settings.state.value.loading }
        compose.onNodeWithTag("onboarding_create").performScrollTo().performClick() // Server found's Create (O2a).
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("Alice")
    }

    /** One real Create tap answered with [failure]; the passwords are typed again (submit clears them) and Done hides the keyboard. */
    private fun submit(failure: ApiFailure) {
        val attempt = sessions.state.value.registrationAttempt
        sessions.nextRegistrationFailure = failure
        // Replaced, not appended: a step may have typed into Password since the refusal cleared it (the fake checks the exact password).
        compose.onNodeWithTag("registration_password").performScrollTo().performTextReplacement("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performScrollTo().performTextReplacement("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performImeAction() // Done brings the block back (#275).
        compose.onNodeWithTag("registration_submit").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { sessions.state.value.registrationAttempt == attempt + 1 && !sessions.state.value.busy }
        compose.waitForIdle()
    }

    private fun carrier(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun description(tag: String): String? = carrier(tag).fetchSemanticsNode().config
        .let { if (SemanticsProperties.ContentDescription in it) it[SemanticsProperties.ContentDescription].single() else null }
    /**
     * Only [tag]'s carrier speaks ([spoken]); every other is silent. A carrier may be absent only if it's the block's and
     * the keyboard is up: the pinned block, and its line with it, leaves composition while the IME shows (#275).
     */
    private fun assertOnly(tag: String?, spoken: String?) {
        for (other in carriers) {
            val present = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(other), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            if (!present) {
                assertTrue("$other absent only as the block's line with the keyboard up (imeBottom=$imeBottom)",
                    other == "registration_block_refusal" && imeBottom > 0 && tag != other)
                continue
            }
            assertEquals(other, if (other == tag) spoken else null, description(other))
        }
    }
    private fun spoken(text: String) = if (sessions.state.value.registrationAttempt % 2 == 1L) "$text " else text
    private val taken get() = context.getString(R.string.username_taken)

    @Test fun eachRefusalSitsInItsPlace() {
        compose.setContent { App() }
        open()
        val cases = listOf(
            ApiFailure(FailureKind.HTTP, 409, "username_taken") to ("registration_username_refusal" to taken),
            ApiFailure(FailureKind.HTTP, 400, "invalid_username") to
                ("registration_username_refusal" to context.getString(R.string.username_refused)),
            ApiFailure(FailureKind.HTTP, 400, "weak_password") to
                ("registration_password_refusal" to context.getString(R.string.password_refused)),
            ApiFailure(FailureKind.HTTP, 400, "invalid_birth_date") to
                ("registration_birth_date_refusal" to context.getString(R.string.invalid_birth_date)),
            ApiFailure(FailureKind.HTTP, 400, "registration_too_fast") to
                ("registration_block_refusal" to context.getString(R.string.registration_too_fast)),
            ApiFailure(FailureKind.HTTP, 409, "rules_version_outdated") to
                ("registration_block_refusal" to context.getString(R.string.registration_rules_outdated, "The Common Room")),
        )
        for ((failure, place) in cases) {
            submit(failure)
            val (tag, text) = place
            assertOnly(tag, spoken(text))
            carrier(tag).assertIsDisplayed()
            compose.onNodeWithTag("registration_submit").assertIsEnabled()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            if (tag == "registration_block_refusal") assertTrue("${failure.code}: the line first, above the consent line",
                carrier(tag).fetchSemanticsNode().boundsInRoot.bottom <=
                    compose.onNodeWithTag("registration_rules_consent").fetchSemanticsNode().boundsInRoot.top + 1f)
            if (tag == "registration_username_refusal") compose.onNodeWithTag("registration_username")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            // Not on the screen's top line too: the carrier has no text semantics, so any node with the text is the top line.
            assertTrue("${failure.code}: no top line", compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty())
        }
    }

    /** TL, PL: the solver's 408 on the first prepare, before any tap, is on the top line with its own string. */
    @Test fun aTimeoutOnTheFirstPrepareWithNoTapStaysOnTheTopLine() {
        sessions.nextPrepareFailure = ApiFailure(FailureKind.HTTP, 408, "registration_challenge_timeout")
        compose.setContent { App() }
        compose.waitUntil(5_000) { !settings.state.value.loading }
        compose.onNodeWithTag("onboarding_create").performScrollTo().performClick()
        compose.waitUntil(5_000) { sessions.state.value.registration == io.github.thiesi.chitchat.core.session.RegistrationPreparation.FAILED }
        compose.waitForIdle()
        assertEquals(0L, sessions.state.value.registrationAttempt)
        compose.onNodeWithText(context.getString(R.string.registration_check_timeout)).assertExists()
        assertOnly(null, null)
        compose.onNodeWithText(context.getString(R.string.refresh_registration_check)).assertExists()
    }

    @Test fun topLineRefusalsLeaveEveryCarrierEmpty() {
        compose.setContent { App() }
        open()
        for ((failure, text) in listOf(ApiFailure(FailureKind.HTTP, 429, "rate_limited") to R.string.rate_limited,
            ApiFailure(FailureKind.HTTP, 503, null) to R.string.server_unavailable,
            ApiFailure(FailureKind.HTTP, 403, "registration_disabled") to R.string.registration_disabled)) {
            submit(failure)
            assertOnly(null, null)
            compose.onNodeWithText(context.getString(text)).assertExists()
            if (failure.code == "registration_disabled") break // The form itself changes; nothing to tap again.
        }
    }

    @Test fun twoTapsWithTheSameRefusalAreTwoChangesAndNothingTakesFocusOrTheKeyboard() {
        compose.setContent { App() }
        open()
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        assertEquals("$taken ", description("registration_username_refusal"))
        compose.waitUntil(5_000) { imeBottom == 0 }
        assertTrue("Nothing focused after a refusal", compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        assertEquals("The same text, one change on the same node", taken, description("registration_username_refusal"))
        compose.waitUntil(5_000) { imeBottom == 0 }
        assertTrue("Nothing focused after a refusal", compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
        assertEquals("IME hidden", 0, imeBottom)
    }

    @Test fun anOwnedRefusalThenATopLineRefusalThenTheSameOwnedRefusal() {
        compose.setContent { App() }
        open()
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        assertEquals("$taken ", description("registration_username_refusal"))
        submit(ApiFailure(FailureKind.NETWORK))
        assertOnly(null, null)
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        assertEquals("Current again", "$taken ", description("registration_username_refusal"))
    }

    @Test fun anEditClearsItsFieldsLineButNotTheBlocksLine() {
        compose.setContent { App() }
        open()
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("2")
        assertOnly(null, null)
        compose.onNodeWithTag("registration_username").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        submit(ApiFailure(FailureKind.HTTP, 400, "weak_password"))
        compose.onNodeWithTag("registration_password").performScrollTo().performTextInput("x")
        assertOnly(null, null)
        submit(ApiFailure(FailureKind.HTTP, 400, "registration_too_fast"))
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("3")
        compose.onNodeWithTag("registration_confirmation").performScrollTo().performImeAction() // The block is back.
        assertOnly("registration_block_refusal", spoken(context.getString(R.string.registration_too_fast)))
    }

    @Test fun rotationKeepsTheLineByteIdenticalAndAClearedLineCleared() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { App() }
        open()
        submit(ApiFailure(FailureKind.HTTP, 409, "username_taken"))
        val before = description("registration_username_refusal")
        assertEquals("$taken ", before)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals("Byte-identical after the restore", before, description("registration_username_refusal"))
        carrier("registration_username_refusal").assertIsDisplayed()
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("2")
        assertOnly(null, null)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertOnly(null, null)
    }
}
