package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.InstallationAbout
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.*
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.showContent

/**
 * Onboarding (O2a) at a real Configuration font scale, light and dark: Welcome, Where do you chat? and Server found,
 * each scrolled to its primary action (A-04), with captures. No network.
 */
class OnboardingPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun presentationLight() = presentation(ThemePreference.LIGHT)
    @Test fun presentationDark() = presentation(ThemePreference.DARK)

    private fun presentation(theme: ThemePreference) {
        val label = if (theme == ThemePreference.DARK) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            val sessions = TestSessions().apply {
                registrationEnabled = true
                nextConnect = { it.copy(public = it.public!!.copy(accessibilityFeedback = "https://chitchat.example/a11y")) }
            }
            val settings = SettingsViewModel(object : SettingsStore {
                override val settings = MutableStateFlow(AppSettings(theme = theme))
                override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
                override suspend fun savePureBlack(enabled: Boolean) = Unit
                override suspend fun saveTheme(theme: ThemePreference) = Unit
            })
            val auth = AuthViewModel(sessions)
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                    activity.showContent { Box(Modifier.fillMaxSize().testTag("onboarding_host")) { TestChitChatApp(settings, auth) } }
                }
                compose.waitUntil(5_000) { !settings.state.value.loading }
                compose.onNodeWithTag("onboarding_welcome_start").performScrollTo().assertIsDisplayed()
                capture("onboarding-$label-$name-welcome")
                compose.onNodeWithTag("onboarding_welcome_start").performClick()
                compose.onNodeWithTag("onboarding_server_input").performTextReplacement("chat.example.test")
                Espresso.closeSoftKeyboard()
                compose.onNodeWithTag("onboarding_continue").performScrollTo().assertIsDisplayed()
                capture("onboarding-$label-$name-address")
                compose.onNodeWithTag("onboarding_continue").performClick()
                compose.onNodeWithTag("onboarding_server_card").assertIsDisplayed()
                capture("onboarding-$label-$name-foundtop") // Unscrolled: the server card (J3). Host-only fixture.
                val small = listOf("onboarding_create", "onboarding_sign_in", "onboarding_restore", "onboarding_other_server", "a11y_feedback")
                    .mapNotNull { tag -> compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed(); undersized(tag) }
                assertTrue("A-floor: every Server found action has a 48dp target ($label, $name): $small", small.isEmpty())
                compose.onNodeWithTag("onboarding_create").performScrollTo()
                capture("onboarding-$label-$name-found")
                if (fontScale == 2f) { // A step 2 failure notice at 200% (J3).
                    sessions.nextConnect = { it.copy(phase = SessionPhase.INVALIDATED, error = ApiFailure(FailureKind.TLS)) }
                    compose.onNodeWithTag("onboarding_other_server").performScrollTo().performClick()
                    // A different host: saving the same address again starts no new connect.
                    compose.onNodeWithTag("onboarding_server_input").performTextReplacement("other.example.test")
                    Espresso.closeSoftKeyboard()
                    compose.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
                    compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext
                        .getString(io.github.thiesi.chitchat.R.string.onboarding_tls, "other.example.test")).assertExists()
                    compose.onNodeWithTag("onboarding_continue").performScrollTo().assertIsDisplayed()
                    capture("onboarding-$label-$name-failure")
                }
            }
        }
    }

    /** The installation's own words stand below the choices, whole, also at 200%. */
    @Test fun theInstallationsOwnWordsAreShownBelowTheChoices() {
        for ((name, dark, fontScale) in listOf(Triple("light-default", false, 1f), Triple("dark-default", true, 1f), Triple("light-font200", false, 2f))) {
            FontScaleTestActivity.requestedFontScale = fontScale
            val words = listOf("A place for people who build and repair old radios.\nNew here? Say hello in the Workshop.",
                "We keep messages for a year. Questions? Ask one of the moderators.")
            val session = SessionState(server = (ServerAddress.parse("https://chat.example.test") as AddressResult.Valid).address,
                phase = SessionPhase.ANONYMOUS, generation = 1, installationName = "Radio Workshop",
                public = PublicSession(true, emptyList(), Lockdown(false), about = InstallationAbout(words, "en")))
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.showContent { ChitChatTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize().testTag("onboarding_host")) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ServerFound(session, session.server?.value, onChoose = {}, onOtherServer = {})
                    } }
                } } }
                compose.onNodeWithTag("onboarding_about").performScrollTo()
                capture("onboarding-$name-about")
                words.forEach { compose.onNodeWithText(it).assertExists() }
                val choice = compose.onNodeWithTag("onboarding_other_server").fetchSemanticsNode().positionInRoot.y
                assertTrue("Below the choices ($name)", compose.onNodeWithTag("onboarding_about").fetchSemanticsNode().positionInRoot.y > choice)
            }
        }
    }

    /** Null when the touch target is at least 48dp each way (the A-floor); else both bounds, so layout and touch differ visibly. */
    private fun undersized(tag: String): String? {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val density = node.layoutInfo.density
        val min = with(density) { 48.dp.toPx() } - 0.5f
        val layout = node.layoutInfo.let { it.width.toFloat() to it.height.toFloat() }
        val touch = node.touchBoundsInRoot.let { it.width to it.height }
        val dp = { px: Float -> with(density) { px.toDp().value } }
        return if (touch.first >= min && touch.second >= min) null
        else "$tag layout=${dp(layout.first)}x${dp(layout.second)}dp touch=${dp(touch.first)}x${dp(touch.second)}dp"
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-onboarding-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("onboarding_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
