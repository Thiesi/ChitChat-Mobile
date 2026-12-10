package io.github.thiesi.chitchat.feature.conversation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.busyRefusal
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.AttachmentCard
import io.github.thiesi.chitchat.core.ui.AttachmentCardFacts
import io.github.thiesi.chitchat.core.ui.AttachmentCardPhase
import io.github.thiesi.chitchat.core.ui.AttachmentSendFailure
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import org.junit.After
import org.junit.Rule
import org.junit.Test

/**
 * #442 (f) for J (PL 7548643886): an upload refused by the app before its request, in the attachment card's notice slot,
 * worded by the room's real text-send mapper exactly as ConversationScreen passes it (refreshShown = true). Light and dark
 * at a real Configuration font scale, default and 200%.
 */
class AttachmentLocalRefusalPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private val cases = listOf(
        Triple("refresh", ApiFailure(FailureKind.HTTP, code = LocalRefusal.SESSION_REFRESH_REQUIRED), R.string.session_refresh_needed),
        Triple("storage", ApiFailure(FailureKind.STORAGE, code = LocalRefusal.SESSION_STORAGE_UNAVAILABLE), R.string.session_storage_failed),
        Triple("notready", busyRefusal(), R.string.session_not_ready),
    )

    @Test fun presentationLight() = presentation(dark = false)
    @Test fun presentationDark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        val theme = if (dark) "dark" else "light"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((scaleName, fontScale) in listOf("default" to 1f, "font200" to 2f)) for ((name, failure, line) in cases) {
            FontScaleTestActivity.requestedFontScale = fontScale
            val facts = AttachmentCardFacts("quarterly-report.pdf", "application/pdf", 240_000, AttachmentCardPhase.READY,
                sendFailure = AttachmentSendFailure.LocalRefused(failure))
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.showContent { ChitChatTheme(dark = dark) {
                        Surface(color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("attach_refusal_host")) {
                                AttachmentCard(facts, enabled = true, onRemove = {}, onSendAnyway = null,
                                    localRefusalText = { conversationError(it) }, modifier = Modifier.padding(horizontal = 16.dp))
                            }
                        }
                    } }
                }
                // The real mapper's line, whole (the J reads the capture for clipping).
                compose.onNodeWithText(context.getString(line), substring = false, useUnmergedTree = true).assertExists()
                capture("files-$theme-$scaleName-attach-$name")
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-files-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("attach_refusal_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
