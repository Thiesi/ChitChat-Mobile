package io.github.thiesi.chitchat.feature.invite

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.Intent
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
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Invite someone, light and dark at a real font scale of 1 and 2: the drawn code reads back as the address alone. */
class InvitePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val session = SessionState(server = server, generation = 1, phase = SessionPhase.AUTHENTICATED,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room")
    private fun text(id: Int, vararg args: Any) = instrumentation.targetContext.getString(id, *args)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            show(scale, dark)
            compose.onNodeWithTag("invite_link").performScrollTo().assertTextEquals("https://chat.example.test/")
            val code = compose.onNodeWithContentDescription(text(R.string.invite_qr, "chat.example.test")).performScrollTo().assertIsDisplayed()
            val drawn = code.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            val pixels = IntArray(drawn.width * drawn.height).also { drawn.getPixels(it, 0, drawn.width, 0, 0, drawn.width, drawn.height) }
            assertEquals("The code holds the address and nothing else", "https://chat.example.test/",
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(drawn.width, drawn.height, pixels)))).text)
            compose.onNodeWithTag("invite_name").performScrollTo()
            capture("invite-${if (dark) "dark" else "light"}-$scaleName")
        }
    }

    @Test fun shareOffersTheNameAndLinkAndCopyOnlyTheLink() {
        show(1f, dark = false)
        val sent = mutableListOf<Intent>()
        val watch = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                sent += intent; return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(watch)
        try {
            compose.onNodeWithTag("invite_share").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.waitForIdle()
        } finally { instrumentation.removeMonitor(watch) }
        @Suppress("DEPRECATION") val inner = sent.single().getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("text/plain", inner.type)
        assertEquals(text(R.string.invite_message, "The Common Room", "https://chat.example.test/"), inner.getStringExtra(Intent.EXTRA_TEXT))
        compose.onNodeWithTag("invite_copy").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("invite_copied").performScrollTo().assertIsDisplayed()
        scenario!!.onActivity { activity ->
            assertEquals("https://chat.example.test/",
                activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        }
    }

    private fun show(scale: Float, dark: Boolean) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("invite_host")
                            .verticalScroll(rememberScrollState()).padding(24.dp)) { InviteScreen(session, server) }
                    }
                } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = File(output, "ccm-you-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("invite_host").captureToImage().asAndroidBitmap()
        try { File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
}
