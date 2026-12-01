package io.github.thiesi.chitchat.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #389 (PL J1 and J5), at a real 2.0 font scale: the warning glyph's ink centre sits within 1 px of the centre of line 1's
 * capitals, and it's placed in the same layout pass as its text, so the first drawn frame already equals the settled one
 * (no stale glyph position for a frame, #351's lesson).
 */
class WarningGlyphFirstFrameTest {
    private companion object {
        const val LEAD = "Didn't arrive."
        const val BODY = "Your report may not have been sent. Check again before sending it a second time."
    }
    init { FontScaleTestActivity.requestedFontScale = 2f } // Read once as the rule's activity attaches.
    @get:Rule val compose = createAndroidComposeRule<FontScaleTestActivity>()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun theGlyphCentresOnLineOnesCapitalsFromTheFirstFrameAt200Percent() {
        assertEquals("A real Configuration font scale", 2f, compose.activity.resources.configuration.fontScale)
        compose.mainClock.autoAdvance = false
        compose.setContent { ChitChatTheme(dark = false) {
            Box(Modifier.width(320.dp).testTag("notice_host")) {
                WarningNotice(LEAD, BODY)
            }
        } }
        compose.mainClock.advanceTimeByFrame()
        val first = compose.onNodeWithTag("notice_host").captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onNodeWithTag("notice_host").captureToImage().asAndroidBitmap()
        assertTrue("The first frame has a laid-out notice", first.width > 0 && first.height > 0)
        assertTrue("The first drawn frame equals the settled one (glyph included)", first.sameAs(settled))
        val (glyph, capitals) = centres(settled)
        assertTrue("Glyph ink centre $glyph within 1 px of line 1's cap-band centre $capitals", abs(glyph - capitals) <= 1f)
    }

    /**
     * TL on #412: under an IntrinsicSize.Min parent the line keeps its full height and its whole glyph, as the Row it
     * replaced did (WarningLinePolicy's intrinsics). The same line laid out freely is the reference.
     */
    @Test fun underAnIntrinsicMinHeightRowTheLineKeepsItsHeightAndWholeGlyphAt200Percent() {
        var free = 0
        compose.setContent { ChitChatTheme(dark = false) {
            Column(Modifier.width(320.dp)) {
                Box(Modifier.testTag("free_line")) { WarningLine(LEAD, BODY, Modifier.onSizeChanged { free = it.height }) }
                Row(Modifier.width(320.dp).height(IntrinsicSize.Min).testTag("intrinsic_row")) { WarningLine(LEAD, BODY) }
            }
        } }
        compose.waitForIdle()
        val row = compose.onNodeWithTag("intrinsic_row").fetchSemanticsNode().size.height
        assertTrue("The free line is laid out ($free px)", free > 0)
        assertTrue("The IntrinsicSize.Min row ($row px) is at least the line's own height ($free px)", row >= free)
        val freeGlyph = amberPixels(compose.onNodeWithTag("free_line").captureToImage().asAndroidBitmap())
        val rowGlyph = amberPixels(compose.onNodeWithTag("intrinsic_row").captureToImage().asAndroidBitmap())
        assertTrue("The glyph is drawn ($freeGlyph px)", freeGlyph >= 25)
        assertEquals("The whole glyph is inside the row", freeGlyph, rowGlyph)
    }

    private fun amberPixels(b: Bitmap) = (0 until b.height).sumOf { y -> (0 until b.width).count { x -> amber(b.getPixel(x, y)) } }

    private fun amber(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return r - b > 60 && g - b > 30 && r > g
    }

    /**
     * The glyph's ink-row centre and the cap-band centre of line 1's first character (the lead's capital), in px. Glyph ink
     * is the honey/amber hue (red above green above blue, little blue), which the text, the wash and the page never have.
     */
    private fun centres(b: Bitmap): Pair<Float, Float> {
        fun r(c: Int) = (c shr 16) and 0xFF
        fun g(c: Int) = (c shr 8) and 0xFF
        fun bl(c: Int) = c and 0xFF
        val bg = b.getPixel(0, 0) // the notice's wash
        fun ink(c: Int) = !amber(c) && abs(r(c) - r(bg)) + abs(g(c) - g(bg)) + abs(bl(c) - bl(bg)) > 150
        val glyph = (0 until b.height).flatMap { y -> (0 until minOf(b.width, 160)).filter { x -> amber(b.getPixel(x, y)) }.map { x -> x to y } }
        assertTrue("The glyph is drawn (${glyph.size} px)", glyph.size >= 25)
        val gx1 = glyph.maxOf { it.first }; val gy0 = glyph.minOf { it.second }; val gy1 = glyph.maxOf { it.second }
        val rows = (maxOf(0, gy0 - 20) until minOf(b.height, gy1 + 21)).toList()
        val start = (gx1 + 2 until b.width).first { x -> rows.any { ink(b.getPixel(x, it)) } }
        val cols = generateSequence(start) { it + 1 }.takeWhile { x -> x < b.width && rows.any { ink(b.getPixel(x, it)) } }.toList()
        val ys = rows.filter { y -> cols.any { ink(b.getPixel(it, y)) } }
        // Line 1 only: the run of rows (gaps of 3+ separate lines) that overlaps the glyph's rows the most.
        val runs = mutableListOf<IntArray>()
        for (y in ys) if (runs.isNotEmpty() && y - runs.last()[1] <= 2) runs.last()[1] = y else runs += intArrayOf(y, y)
        val line = runs.maxBy { maxOf(0, minOf(it[1], gy1) - maxOf(it[0], gy0) + 1) }
        return (gy0 + gy1 + 1) / 2f to (line[0] + line[1] + 1) / 2f
    }
}
