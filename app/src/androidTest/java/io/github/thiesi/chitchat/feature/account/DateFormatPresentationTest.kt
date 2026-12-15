package io.github.thiesi.chitchat.feature.account

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.DisplayPreferenceOperations
import io.github.thiesi.chitchat.core.conversation.ChatPolicy
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Date and time in Appearance, light and dark at a real font scale of 1 and 2. Captures go to `you-presentation`. */
class DateFormatPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private val now = ZonedDateTime.of(2026, 12, 11, 17, 5, 0, 0, ZoneId.of("Europe/Berlin"))
    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private class Server : DisplayPreferenceOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), chatPolicy = ChatPolicy(emptySet(), null, DisplayPreferences(null, "h12"))))
        var lose = false
        override suspend fun change(expected: SessionState, value: DisplayPreferences) {
            if (lose) throw ApiFailure(FailureKind.TIMEOUT)
            session.value = session.value.copy(chatPolicy = ChatPolicy(emptySet(), null, value))
        }
    }

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "dateformat-${if (dark) "dark" else "light"}-$scaleName"
            val server = Server(); val model = DateFormatViewModel(server)
            show(scale, dark, model)

            compose.onNodeWithTag("date_format_format").performScrollTo().assertHeightIsAtLeast(48.dp)
                .assertTextContains(text(R.string.date_format_automatic)).performClick()
            compose.waitUntil(5_000) { exists("date_format_sheet") }
            compose.onNodeWithTag("date_format:auto").assertIsSelected().assertHeightIsAtLeast(48.dp)
            capture("$prefix-formats", compose.onNode(isDialog()))
            compose.onNodeWithTag("date_format:ja-JP").performScrollTo().assertIsDisplayed() // The last one is reachable.
            compose.onNodeWithTag("date_format:de-DE").performScrollTo().performClick()
            compose.waitUntil(5_000) { !exists("date_format_sheet") && server.session.value.chatPolicy!!.display.dateLocale == "de-DE" }
            compose.onNodeWithTag("date_format_format").performScrollTo().assertTextContains("Deutsch (Deutschland)")

            compose.onNodeWithTag("date_format_clock").performScrollTo().assertTextContains(text(R.string.date_format_12)).performClick()
            compose.waitUntil(5_000) { exists("date_clock_sheet") }
            compose.onNodeWithTag("date_clock:h12").assertIsSelected()
            compose.onNodeWithTag("date_clock:h23").performScrollTo().assertTextContains("17:05").performClick()
            compose.waitUntil(5_000) { !exists("date_clock_sheet") && server.session.value.chatPolicy!!.display.hourCycle == "h23" }
            compose.onNodeWithTag("date_format_example").performScrollTo().assertTextEquals(text(R.string.date_format_example, "11.12.26 17:05"))

            server.lose = true
            compose.onNodeWithTag("date_format_clock").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("date_clock_sheet") }
            compose.onNodeWithTag("date_clock:auto").performScrollTo().performClick()
            compose.waitUntil(5_000) { model.state.value.unconfirmed && !exists("date_clock_sheet") }
            compose.onNodeWithText(text(R.string.date_format_unconfirmed)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("date_format_clock").performScrollTo().assertTextContains(text(R.string.date_format_24)) // Only what's confirmed.
            capture("$prefix-section", compose.onNodeWithTag("date_format_host"))
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun show(scale: Float, dark: Boolean, model: DateFormatViewModel) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        val operations = model.session
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("date_format_host")
                            .verticalScroll(rememberScrollState()).padding(16.dp)) {
                            DateFormatSection(model, operations.collectAsStateWithLifecycle().value, now)
                        }
                    }
                } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, node: SemanticsNodeInteraction) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = File(output, "ccm-you-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try { File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
}
