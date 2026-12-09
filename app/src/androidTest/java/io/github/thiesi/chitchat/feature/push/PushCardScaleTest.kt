package io.github.thiesi.chitchat.feature.push

import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.push.PushDistributor
import io.github.thiesi.chitchat.core.push.PushDistributors
import io.github.thiesi.chitchat.core.push.PushPhone
import io.github.thiesi.chitchat.core.push.PushPhoneStatus
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test

/**
 * #397 (PL ruling on #410): the phone card at a real 2.0 font scale while "Turn off" stands alone (Waiting: PushPhoneCard's
 * else branch, start 0 / top 8 padding), so whether that label wraps into a corner is seen, not estimated. Capture only.
 */
class PushCardScaleTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private class Phone : PushPhone {
        override val status = MutableStateFlow<PushPhoneStatus>(PushPhoneStatus.Waiting)
        override suspend fun start(expected: SessionState) = true
        override suspend fun turnOff(expected: SessionState) = true
        override suspend fun turnOffLocally() {}
    }

    private class Distributors : PushDistributors {
        override fun installed() = listOf(PushDistributor("org.example.delivery", "Fixture Delivery"))
        override fun current(): String? = null
        override fun choose(packageName: String) {}
    }

    @Test fun turnOffAloneAt200Percent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // As NotificationSettingsScreenTest: granted up front, so the card has no blocked line.
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val session = SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED)
        for (dark in listOf(false, true)) {
            FontScaleTestActivity.requestedFontScale = 2f
            val phone = PushPhoneViewModel(Phone(), Distributors(), {})
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { ChitChatTheme(dark = dark) { PushPhoneCard(phone, session, direct = false, enabled = true) } } }
                compose.onNodeWithTag("push_phone_off").assertExists()
                compose.waitForIdle()
                if (android.os.Build.VERSION.SDK_INT < 28) return@use
                val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
                    ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
                val folder = java.io.File(output, "ccm-push-presentation").also { check(it.isDirectory || it.mkdirs()) }
                val bitmap = compose.onNodeWithTag("push_status").captureToImage().asAndroidBitmap()
                try {
                    java.io.File(folder, "push-${if (dark) "dark" else "light"}-font200-card-turnoff-alone.png").outputStream()
                        .use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
                } finally { bitmap.recycle() }
            }
        }
    }
}
