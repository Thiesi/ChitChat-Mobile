package io.github.thiesi.chitchat.feature.push

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.push.PushDistributor
import io.github.thiesi.chitchat.core.push.PushDistributors
import io.github.thiesi.chitchat.core.push.PushPhone
import io.github.thiesi.chitchat.core.push.PushPhoneStatus
import io.github.thiesi.chitchat.core.push.PushRecord
import io.github.thiesi.chitchat.core.push.WebPushDiscovery
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #433 (PL J): this phone's card while the delivery app's address waits for a ready session, at a real Configuration
 * font scale (default and 2.0), light and dark. The line is whole, with no warning glyph, Turn off present and Turn on
 * absent. Captures `push-card-sending-*` join the push presentation family; nothing is launched. No network.
 */
class PushFinishingPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private val session = SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
        server = (ServerAddress.parse("https://fixture.example/") as AddressResult.Valid).address,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false),
        webPush = WebPushDiscovery.Available(PushRecord.create("https://vapid.example", 1, 0).publicKey))

    @Test fun finishingLight() = presentation(dark = false)
    @Test fun finishingDark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        grantNotifications()
        val label = if (dark) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                val phone = PushPhoneViewModel(FinishingPhone(), OneDistributor(), {})
                scenario.onActivity { activity ->
                    assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                    activity.showContent { ChitChatTheme(dark = dark) {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                            PushPhoneCard(phone, session, direct = false, enabled = true)
                        }
                    } }
                }
                compose.onNodeWithText(text(R.string.push_status_sending)).assertIsDisplayed()
                compose.onNodeWithTag("push_status_text:warning", useUnmergedTree = true).assertDoesNotExist()
                compose.onNodeWithTag("push_phone_off").assertExists()
                compose.onNodeWithTag("push_turn_on").assertDoesNotExist()
                // Whole at 200%: wrapped is fine, never clipped or ellipsized.
                val line = compose.onNodeWithTag("push_status_text", useUnmergedTree = true).fetchSemanticsNode()
                val layouts = mutableListOf<TextLayoutResult>()
                compose.runOnIdle { line.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
                val layout = layouts.single()
                assertFalse("$label/$name: the status line is whole", layout.hasVisualOverflow)
                assertTrue("$label/$name: never ellipsized", (0 until layout.lineCount).none { layout.isLineEllipsized(it) })
                assertEquals("$label/$name: the whole text is laid out", text(R.string.push_status_sending).length,
                    layout.getLineEnd(layout.lineCount - 1))
                capture(compose.onNodeWithTag("push_status"), "push-card-sending-$label-$name")
            }
        }
    }

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    /** Granted up front, as in NotificationSettingsScreenTest, so the blocked line never shows and captures are stable. */
    private fun grantNotifications() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun capture(node: SemanticsNodeInteraction, name: String) {
        if (android.os.Build.VERSION.SDK_INT < 28) return
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-push-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private class FinishingPhone : PushPhone {
        override val status = MutableStateFlow<PushPhoneStatus>(PushPhoneStatus.Finishing)
        override suspend fun start(expected: SessionState) = true
        override suspend fun turnOff(expected: SessionState) = true
        override suspend fun turnOffLocally() {}
    }

    private class OneDistributor : PushDistributors {
        override fun installed() = listOf(PushDistributor("org.example.delivery", "Fixture Delivery"))
        override fun current(): String? = "org.example.delivery"
        override fun choose(packageName: String) {}
    }
}
