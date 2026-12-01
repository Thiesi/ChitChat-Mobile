package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #389 (PL J5): the warning glyph is placed in the same layout pass as its text, so the first drawn frame at a real 2.0
 * font scale already shows the notice exactly as it settles: no stale glyph position for a frame (#351's lesson).
 */
class WarningGlyphFirstFrameTest {
    init { FontScaleTestActivity.requestedFontScale = 2f } // Read once as the rule's activity attaches.
    @get:Rule val compose = createAndroidComposeRule<FontScaleTestActivity>()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun theFirstFrameShowsTheGlyphWhereItSettlesAt200Percent() {
        assertEquals("A real Configuration font scale", 2f, compose.activity.resources.configuration.fontScale)
        compose.mainClock.autoAdvance = false
        compose.setContent { ChitChatTheme(dark = false) {
            Box(Modifier.width(320.dp).testTag("notice_host")) {
                WarningNotice("Didn't arrive.", "Your report may not have been sent. Check again before sending it a second time.")
            }
        } }
        compose.mainClock.advanceTimeByFrame()
        val first = compose.onNodeWithTag("notice_host").captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onNodeWithTag("notice_host").captureToImage().asAndroidBitmap()
        assertTrue("The first frame has a laid-out notice", first.width > 0 && first.height > 0)
        assertTrue("The first drawn frame equals the settled one (glyph included)", first.sameAs(settled))
    }
}
