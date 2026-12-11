package io.github.thiesi.chitchat.feature.conversation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.RoomMessage
import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Removing someone's message, light and dark at a real font scale of 1 and 2: who is told and who sees the reason is said
 * before anything is sent, and a lost answer leaves only Check. Captures go to `find-people-presentation`.
 */
class RemoveMessagePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private var unsure by mutableStateOf(false)
    private var confirmed = 0

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            unsure = false; confirmed = 0
            show(scale, dark)
            val target = InstrumentationRegistry.getInstrumentation().targetContext
            compose.onNodeWithText(target.getString(R.string.remove_message_body, "Otis")).performScrollTo()
            compose.onNodeWithText(target.getString(R.string.moderation_reason_private, "Otis")).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("remove_message_reason").performScrollTo()
            compose.onNodeWithText(target.getString(R.string.remove_message_body, "Otis")).performScrollTo()
            captureScreen("remove-message-${if (dark) "dark" else "light"}-$scaleName")
            compose.onNodeWithTag("remove_message_confirm").assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(1, confirmed); unsure = true }
            compose.onNodeWithTag("remove_message_reason").assertDoesNotExist()
            compose.onNodeWithTag("remove_message_unsure").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("remove_message_confirm").assertTextEquals(target.getString(R.string.author_check_history)).assertHeightIsAtLeast(48.dp)
        }
    }

    private fun show(scale: Float, dark: Boolean) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        val message = RoomMessage(148, 43, 12, "Otis", "text", "Free coins, last chance! Answer within the hour.", false, "2026-10-19 10:00:00+00")
        val request = RoomAuthorRequest(SessionState(), message, AuthorChangeKind.REMOVE)
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    RemoveMessageDialog(RoomAuthorDialog(request, ""), "Otis", targetCurrent = true, unsure = unsure, busy = false, canConfirm = true,
                        error = null, onReason = {}, onConfirm = { confirmed++ }, onDismiss = {})
                } } }
            }
        }
        compose.waitForIdle()
    }

    /** The form is a window of its own, so the whole screen is taken. */
    private fun captureScreen(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-find-people-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
