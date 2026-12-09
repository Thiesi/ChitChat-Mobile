package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.account.ClosureResult
import io.github.thiesi.chitchat.core.account.ClosureState
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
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
 * #430 for the PL's J, through the real root with a saved server, at a real Configuration font scale: "Session not
 * available" after a start that failed in transit shows the automatic-retry line under the title. The order is the top
 * line, the title, the line, Reconnect, then Clear local session, each whole at 200%. With a deletion refusal caption
 * too, the caption comes first (light, default). Collected into `auth-presentation`. No network.
 */
class SessionRetryPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    private lateinit var sessions: TestSessions

    @Test fun presentationLight() = presentation(dark = false)
    @Test fun presentationDark() = presentation(dark = true)

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
    private fun bounds(id: Int): Rect = compose.onNode(hasText(text(id))).performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    private fun lineBounds(): Rect = compose.onNodeWithTag("session_retry_automatic").performScrollTo().assertIsDisplayed()
        .fetchSemanticsNode().boundsInRoot

    private fun presentation(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(dark, fontScale) {
            compose.runOnIdle { sessions.state.value = sessions.state.value.copy(phase = SessionPhase.INVALIDATED,
                error = ApiFailure(FailureKind.NETWORK)) }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("session_retry_automatic").fetchSemanticsNodes().isNotEmpty() }
            val line = compose.onNodeWithTag("session_retry_automatic").fetchSemanticsNode()
            assertNull("No live region on the line (PL)", line.config.getOrNull(SemanticsProperties.LiveRegion))
            // The order, each whole on screen in turn (the title, the line, Reconnect, Clear local session).
            val title = bounds(R.string.session_not_available)
            val retry = lineBounds()
            val reconnect = bounds(R.string.reconnect)
            val clear = bounds(R.string.clear_local_session)
            assertTrue("Order: title $title, line $retry, Reconnect $reconnect, Clear $clear ($label, $name)",
                title.bottom <= retry.top && retry.bottom <= reconnect.top && reconnect.bottom <= clear.top)
            compose.onNode(hasText(text(R.string.session_not_available))).performScrollTo() // The title, then what follows it.
            capture("auth-invalidated-network-$label-$name")
            if (!dark && fontScale == 1f) {
                // A deletion refused after the session ended (D2): its caption first, then this line.
                compose.runOnIdle { sessions.state.value = sessions.state.value.copy(
                    closure = ClosureState.EndedWithRefusal(sessions.state.value.server!!.value, 7, ClosureResult.LastSuperAdmin)) }
                compose.waitUntil(5_000) { compose.onAllNodesWithTag("delete_account_ended_refusal").fetchSemanticsNodes().isNotEmpty() }
                val caption = compose.onNodeWithTag("delete_account_ended_refusal").fetchSemanticsNode().boundsInRoot
                val after = lineBounds()
                assertTrue("The caption comes first: caption $caption, line $after", caption.bottom <= after.top)
                compose.onNode(hasText(text(R.string.session_not_available))).performScrollTo() // The title, then what follows it.
                capture("auth-invalidated-network-endedrefusal-light-default")
            }
        }
    }

    private fun scene(dark: Boolean, fontScale: Float, drive: () -> Unit) {
        FontScaleTestActivity.requestedFontScale = fontScale
        sessions = TestSessions()
        val auth = AuthViewModel(sessions)
        val settings = SettingsViewModel(object : SettingsStore {
            override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address,
                theme = if (dark) ThemePreference.DARK else ThemePreference.LIGHT))
            override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
            override suspend fun savePureBlack(enabled: Boolean) = Unit
            override suspend fun saveTheme(theme: ThemePreference) = Unit
        })
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                activity.showContent { Box(Modifier.fillMaxSize().testTag("retry_host")) { TestChitChatApp(settings, auth) } }
            }
            // The start itself settles first; the failed state is then set directly, so no lifecycle event retries it.
            compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.ANONYMOUS }
            drive()
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-auth-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("retry_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
