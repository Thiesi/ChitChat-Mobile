package io.github.thiesi.chitchat.app

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.policies.RulesAcceptResult
import io.github.thiesi.chitchat.core.policies.RulesOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.session.BrowserPage
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.BrowserReturn
import io.github.thiesi.chitchat.core.session.BrowserSignIn
import io.github.thiesi.chitchat.core.session.PendingBrowserReturn
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.RegistrationPreparation
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptance
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptanceStore
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthScreen
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.auth.browserIntent
import io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Signing in with another service: the buttons, waiting for the browser and choosing a username, light and dark at a real
 * font scale of 1 and 2. Then the whole way through the app without a real browser: the fake hands back what one would.
 */
class BrowserSignInPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val google = SignInProvider("google", "Google")
    private val public = PublicSession(true, listOf(SignInProvider("networkxxiii", "NETWORK XXIII"), google), Lockdown(false), browserSignIn = true)
    private val anonymous = SessionState(server, 1, SessionPhase.ANONYMOUS, installationName = "The Common Room", public = public)
    private val page = BrowserPage("https://chat.example.test/native-auth.php?entry=fixture")

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "browser-${if (dark) "dark" else "light"}-$scaleName"
            val chosen = mutableListOf<String>()
            show(scale, dark) { ServerFound(anonymous, server.value, onChoose = {}, onOtherServer = {}, onProvider = { chosen += it }) }
            compose.onNodeWithText("Continue with NETWORK XXIII").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("provider_google").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle { assertEquals(listOf("google"), chosen) }
            capture("$prefix-offer")

            screen(scale, dark, anonymous.copy(browser = BrowserSignIn(google, BrowserPurpose.SIGN_IN, page)))
            compose.onNodeWithTag("browser_open_again").assertHeightIsAtLeast(48.dp).assertIsEnabled()
            compose.onNodeWithTag("browser_cancel").performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled()
            compose.onNodeWithTag("sign_in_password").assertDoesNotExist()
            capture("$prefix-waiting")

            screen(scale, dark, anonymous.copy(authFlow = AuthFlow.REGISTER, pendingSignUp = google, registration = RegistrationPreparation.READY))
            compose.onNodeWithTag("provider_sign_up_lead").assertExists()
            compose.onNodeWithTag("registration_username").assertExists()
            for (tag in listOf("registration_password", "registration_confirmation", "provider_google")) compose.onNodeWithTag(tag).assertDoesNotExist()
            capture("$prefix-sign-up")
        }
    }

    @Test fun whatTheFormSaysWithoutTheOfferAndAfterAnInterruptedSignIn() {
        screen(1f, dark = false, anonymous.copy(public = public.copy(browserSignIn = false)))
        compose.onNodeWithText("Signing in with another service isn’t available in the app on this server yet.").assertExists()
        compose.onNodeWithTag("provider_google").assertDoesNotExist()
        screen(1f, dark = false, anonymous.copy(browserInterrupted = true))
        compose.onNodeWithTag("browser_interrupted", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("provider_google").assertExists()
        screen(1f, dark = false, anonymous.copy(authFlow = AuthFlow.RESTORE))
        compose.onNodeWithTag("provider_google").assertExists()
    }

    @Test fun thePageOpensInTheBrowserItself() {
        val intent = browserIntent(page)
        assertEquals(Intent.ACTION_VIEW, intent.action); assertEquals(page.url, intent.dataString)
        assertTrue("As a tab over the app where the browser can", intent.hasExtra("android.support.customtabs.extra.SESSION"))
        assertNull("The person's own choice of browser", intent.`package`)
    }

    /** Server found, the browser, Back, the browser again, its answer for someone new, a username, and in. */
    @Test fun someoneNewSignsUpThroughTheirBrowser() {
        FontScaleTestActivity.requestedFontScale = 1f
        val sessions = TestSessions().apply { nextConnect = { it.copy(installationName = "The Common Room", public = public) } }
        val returns = PendingBrowserReturn()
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
            activity.showContent { TestChitChatApp(settings, auth, guidelines = guidelines, browserReturns = returns) }
        } }
        compose.waitUntil(5_000) { !settings.state.value.loading }
        compose.onNodeWithTag("onboarding_welcome_start").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding_server_input").performTextReplacement("chat.example.test")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
        compose.onNodeWithTag("provider_google").performScrollTo().performClick()
        compose.onNodeWithTag("browser_open_again").assertExists()
        Espresso.pressBack() // Stops waiting; the form it would have led to stays.
        compose.onNodeWithTag("browser_waiting").assertDoesNotExist()
        compose.onNodeWithTag("provider_google").performScrollTo().performClick()
        compose.onNodeWithTag("browser_open_again").assertExists()

        val back = checkNotNull(BrowserReturn.from("chitchat.test:/native-auth/callback?code=${"c".repeat(20)}&transaction_id=${"t".repeat(20)}&state=${"s".repeat(40)}",
            "chitchat.test"))
        returns.offer(back)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("provider_sign_up_lead").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(1, sessions.browserReturns); assertNull("Taken once", returns.state.value) }
        compose.onNodeWithTag("registration_username").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Alice")) }
        compose.waitUntil(5_000) { sessions.state.value.registration == RegistrationPreparation.READY }
        compose.onNodeWithTag("registration_submit").performClick()
        compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.AUTHENTICATED }
        compose.runOnIdle { assertEquals("Alice", sessions.state.value.user?.username); assertEquals(1, sessions.registrations) }
    }

    private fun screen(scale: Float, dark: Boolean, state: SessionState) {
        val model = AuthViewModel(TestSessions())
        show(scale, dark) { AuthScreen(state, model, onBack = {}) }
    }

    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().testTag("browser_host").verticalScroll(rememberScrollState()).padding(16.dp)) { content() }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-guidelines-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("browser_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
