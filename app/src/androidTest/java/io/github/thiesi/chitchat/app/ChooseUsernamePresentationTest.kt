package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.RequiredUsername
import io.github.thiesi.chitchat.core.account.UsernameChoice
import io.github.thiesi.chitchat.core.account.UsernameOperations
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.account.UsernameViewModel
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.openTab
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * A required new username through the real root (play-readiness.md): it opens by itself, Back is Not now, You brings it
 * back, a taken name stays on the field, a saved one is said once and the You row goes. Light and dark at a real font
 * scale of 1 and 2, captured into `rules-presentation`, plus the conversation banner on its own.
 */
class ChooseUsernamePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun light() = journey(dark = false)
    @Test fun dark() = journey(dark = true)

    private fun journey(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "username-${if (dark) "dark" else "light"}-$scaleName"
            val sessions = TestSessions()
            val auth = AuthViewModel(sessions)
            val sent = mutableListOf<String>()
            val usernames = UsernameViewModel(object : UsernameOperations {
                override val state get() = sessions.state
                override suspend fun chooseUsername(name: String, expected: SessionState): UsernameChoice {
                    sent += name
                    if (name == "Taken.name") return UsernameChoice.Taken
                    sessions.state.value = sessions.state.value.let { it.copy(user = it.user?.copy(username = name), requiredUsername = null) }
                    return UsernameChoice.Saved(name)
                }
                override suspend fun refresh() = error("Nothing to check here")
            })
            val settings = SettingsViewModel(object : SettingsStore {
                override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address,
                    theme = if (dark) ThemePreference.DARK else ThemePreference.LIGHT))
                override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
                override suspend fun savePureBlack(enabled: Boolean) = Unit
                override suspend fun saveTheme(theme: ThemePreference) = Unit
            })
            show(scale) { TestChitChatApp(settings, auth, usernames = usernames) }
            compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.ANONYMOUS }
            compose.runOnIdle {
                runBlocking { sessions.signIn("member-k7q2xm", "fixture-password") }
                sessions.state.value = sessions.state.value.copy(installationName = "The Common Room", requiredUsername =
                    RequiredUsername("2026-11-12T10:00:00+00:00", "Your username was reported and found to break the community rules.", true))
            }
            compose.waitUntil(5_000) { exists("choose_username") }
            compose.onNodeWithTag("choose_username_reason").assertTextContains("reported", substring = true)
            capture("$prefix-chooser", "choose_username")
            for (tag in listOf("choose_username_save", "choose_username_not_now"))
                compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag("choose_username_save").assertIsNotEnabled()
            Espresso.pressBack()
            compose.waitUntil(5_000) { !exists("choose_username") }
            compose.openTab("you").performClick()
            compose.waitUntil(5_000) { exists("you_choose_username") }
            compose.onNodeWithTag("you_choose_username").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("choose_username") }
            // Typing opens the keyboard, which moves Save: the keyboard's Done submits until it stands still.
            compose.onNodeWithTag("choose_username_field").performScrollTo().performTextReplacement("no spaces allowed")
            compose.onNodeWithTag("choose_username_field").performImeAction()
            compose.onNodeWithText(text(R.string.username_choose_invalid), useUnmergedTree = true).assertExists()
            compose.runOnIdle { assertEquals("A typo costs no request", emptyList<String>(), sent) }
            compose.onNodeWithTag("choose_username_field").performScrollTo().performTextReplacement("Taken.name")
            compose.onNodeWithTag("choose_username_field").performImeAction()
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.username_choose_taken), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("choose_username_field").performScrollTo()
            capture("$prefix-taken", "choose_username")
            compose.onNodeWithTag("choose_username_field").performTextReplacement("Rowan")
            compose.onNodeWithTag("choose_username_save").performScrollTo().performClick()
            compose.waitUntil(5_000) { !exists("choose_username") && exists("username_notice") }
            compose.onNodeWithText(text(R.string.username_saved, "Rowan")).assertIsDisplayed()
            compose.runOnIdle { assertEquals(listOf("Taken.name", "Rowan"), sent) }
            compose.onNodeWithTag("you_choose_username").assertDoesNotExist()
            compose.onNodeWithTag("username_notice_action").assertHeightIsAtLeast(48.dp).performClick()
            compose.waitUntil(5_000) { !exists("username_notice") }
            show(scale) { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) { UsernameBanner {} } } }
            compose.onNodeWithTag("username_banner_action").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            capture("$prefix-banner", "username_host")
        }
    }

    private fun show(scale: Float, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { Box(Modifier.fillMaxSize().testTag("username_host")) { content() } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, node: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-rules-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag(node).captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
