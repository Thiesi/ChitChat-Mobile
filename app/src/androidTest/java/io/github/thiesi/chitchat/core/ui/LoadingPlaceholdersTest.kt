package io.github.thiesi.chitchat.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** P-34: still shapes for a first load, and after two seconds a line that says it's still loading. */
class LoadingPlaceholdersTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun afterTwoSecondsItSaysItsStillLoading() {
        compose.mainClock.autoAdvance = false
        for ((dark, scale) in listOf(false to 1f, true to 1f, false to 2f)) {
            scenario?.close()
            FontScaleTestActivity.requestedFontScale = scale
            scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
                it.onActivity { activity -> activity.showContent { ChitChatTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.testTag("fixture").padding(16.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) {
                            LoadingBubbles()
                            LoadingRows(Lantern.room)
                        }
                    }
                } } }
            }
            compose.mainClock.advanceTimeBy(1_000)
            for (tag in TAGS) compose.onNodeWithTag(tag).assertIsDisplayed().assertContentDescriptionEquals(text(R.string.loading))
            compose.mainClock.advanceTimeBy(1_500)
            for (tag in TAGS) compose.onNodeWithTag(tag).assertIsDisplayed().assertContentDescriptionEquals(text(R.string.still_loading))
            capture("loading-${if (dark) "dark" else "light"}-${if (scale == 1f) "default" else "font200"}")
        }
    }

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-you-presentation")
        assertTrue(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("fixture").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private companion object { val TAGS = listOf("loading_bubbles", "loading_rows") }
}
