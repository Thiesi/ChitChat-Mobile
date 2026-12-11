package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.policies.RulesAcceptResult
import io.github.thiesi.chitchat.core.policies.RulesOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.EndedVisit
import io.github.thiesi.chitchat.core.session.GuestStart
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptance
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptanceStore
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * A guest visit (guests.md, P-195 to P-198): its screens light and dark at a real font scale of 1 and 2 (captures in
 * `guidelines-presentation`), and one whole visit through the app. No network.
 */
class GuestVisitPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val public = PublicSession(true, emptyList(), Lockdown(false), guestVisits = true,
        policies = PolicyDiscovery(PolicyLink("https://chat.example.test/rules", 4, "2026-11-08T12:00:00+00:00"), null, null))
    private val anonymous = SessionState(server, 1, SessionPhase.ANONYMOUS, installationName = "The Common Room", public = public)
    private val guest = anonymous.copy(phase = SessionPhase.GUEST, user = SessionUser(4821, "Guest 4821", listOf("guest"), 1, true),
        visitEnds = java.time.Instant.parse("2030-12-12T09:41:00Z"))

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "guest-${if (dark) "dark" else "light"}-$scaleName"
            var started = 0
            show(scale, dark) { GuestVisitStart(anonymous, agreed = false, onAgree = { started++ }, onStart = {}, onCheck = {}, onBack = {}, onPolicy = {}) }
            capture("$prefix-explainer")
            compose.onNodeWithTag("guest_back").performScrollTo().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag("guest_start").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.onNodeWithTag("guest_agree").performScrollTo().assertHeightIsAtLeast(48.dp)
            capture("$prefix-agreement")
            compose.onNodeWithTag("guest_agree").performClick()
            compose.runOnIdle { assertEquals("The rules are agreed to on every visit", 1, started) }

            show(scale, dark) { GuestYouScreen(guest, server.value, {}, {}, {}, {}, {}) }
            compose.onNodeWithTag("guest_until", useUnmergedTree = true).assertExists()
            capture("$prefix-you")
            for (tag in listOf("guest_join", "guest_leave", "you_appearance", "licences_open"))
                compose.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled()

            show(scale, dark) { GuestVisitEnded(anonymous.copy(phase = SessionPhase.INVALIDATED, endedVisit = EndedVisit("Guest 4821")), "Guest 4821", {}, {}) }
            capture("$prefix-ended")
            for (tag in listOf("guest_ended_continue", "guest_ended_other_server"))
                compose.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp)

            show(scale, dark) { GuestQuestionDialog(GuestQuestion.JOIN, guest, {}, {}) }
            for (tag in listOf("guest_question_cancel", "guest_question_confirm"))
                compose.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            capture("$prefix-question", "guest_question")
        }
    }

    /** Each outcome has its line; a lost answer offers only Check, never a second start. */
    @Test fun outcomesOfAStart() {
        var checks = 0; var starts = 0
        val shown = MutableStateFlow(anonymous.copy(public = public.copy(policies = null)))
        val idle = shown.value
        show(1f, dark = false) {
            val current by shown.collectAsState()
            GuestVisitStart(current, agreed = true, onAgree = {}, onStart = { starts++ }, onCheck = { checks++ }, onBack = {}, onPolicy = null)
        }
        for ((outcome, text) in listOf(
            GuestStart.BLOCKED to "Guest visits from your connection are paused for a while. You can still sign in with an account.",
            GuestStart.FULL to "There are already several guests from your connection. Try again later.",
            GuestStart.RULES_CHANGED to "The Common Room updated its rules just now. Please look again.",
            GuestStart.NOT_STARTED to "Your visit didn’t start. You can try again.")) {
            shown.value = idle.copy(guestStart = outcome)
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("guest_start").assertIsEnabled(); compose.onNodeWithTag("guest_check").assertDoesNotExist()
        }
        shown.value = idle.copy(guestStart = GuestStart.STARTING, busy = true)
        compose.onNodeWithTag("guest_starting").assertExists(); compose.onNodeWithTag("guest_start").assertIsNotEnabled()
        shown.value = idle.copy(guestStart = GuestStart.UNKNOWN, refreshRequired = true)
        compose.onNodeWithTag("guest_start").assertDoesNotExist()
        compose.onNodeWithTag("guest_check").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, checks); assertEquals(0, starts) }
        shown.value = idle
        compose.onNodeWithTag("guest_start").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Already agreed here, and no server rules", 1, starts) }
    }

    /** From Server found into the visit, around the shell, and out again to the Create form. */
    @Test fun aWholeVisit() {
        FontScaleTestActivity.requestedFontScale = 1f
        val offered: (SessionState) -> SessionState = { it.copy(installationName = "The Common Room", public = public) }
        val sessions = TestSessions().apply { nextConnect = offered }
        val settings = SettingsViewModel(object : SettingsStore {
            override val settings = MutableStateFlow(AppSettings(theme = ThemePreference.LIGHT))
            override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
            override suspend fun savePureBlack(enabled: Boolean) = Unit
            override suspend fun saveTheme(theme: ThemePreference) = Unit
        })
        val store = object : GuidelinesAcceptanceStore {
            override val accepted = MutableStateFlow<Set<GuidelinesAcceptance>>(emptySet())
            override suspend fun record(acceptance: GuidelinesAcceptance) { accepted.value = accepted.value + acceptance }
            override suspend fun forgetServer(origin: String) = Unit
        }
        val guidelines = GuidelinesViewModel(object : RulesOperations {
            override val state = sessions.state
            override suspend fun acceptRules(version: Int, expected: SessionState) = RulesAcceptResult.Outdated
            override suspend fun refresh() = Unit
        }, store)
        val auth = AuthViewModel(sessions)
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also { it.onActivity { activity ->
            activity.showContent { TestChitChatApp(settings, auth, guidelines = guidelines) }
        } }
        compose.waitUntil(5_000) { !settings.state.value.loading }
        compose.onNodeWithTag("onboarding_welcome_start").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding_server_input").performTextReplacement("chat.example.test")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding_guest").performScrollTo().performClick()
        compose.onNodeWithTag("guest_start").performScrollTo().performClick()
        Espresso.pressBack() // Back to what a visit is, not out of it.
        compose.onNodeWithTag("guest_explainer").assertExists()
        compose.onNodeWithTag("guest_start").performScrollTo().performClick()
        compose.onNodeWithTag("guest_agree").performScrollTo().performClick()

        compose.waitUntil(5_000) { compose.onAllNodesWithTag("guest_welcome").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf<Int?>(4), sessions.visits) }
        compose.onNodeWithTag("guidelines_agree").assertDoesNotExist()
        compose.onNodeWithTag("nav_tab_direct").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithTag("guest_welcome").assertDoesNotExist()
        compose.onNodeWithTag("nav_tab_you").performClick()
        compose.onNodeWithTag("guest_header").assertIsDisplayed()

        compose.onNodeWithTag("guest_join").performScrollTo().performClick()
        compose.onNodeWithTag("guest_question_cancel").performClick()
        compose.runOnIdle { assertEquals(SessionPhase.GUEST, sessions.state.value.phase) }
        compose.onNodeWithTag("guest_join").performScrollTo().performClick()
        sessions.nextConnect = offered
        compose.onNodeWithTag("guest_question_confirm").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("registration_username").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle {
            assertEquals(SessionPhase.ANONYMOUS, sessions.state.value.phase)
            assertEquals(AuthFlow.REGISTER, sessions.state.value.authFlow)
        }
    }

    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().testTag("guest_host").verticalScroll(rememberScrollState()).padding(16.dp)) { Box { content() } }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, node: String = "guest_host") {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-guidelines-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag(node).captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
