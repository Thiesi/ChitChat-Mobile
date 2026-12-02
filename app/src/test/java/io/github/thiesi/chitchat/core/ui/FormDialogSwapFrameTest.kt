package io.github.thiesi.chitchat.core.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #383 (TL, PL): during a keyboard slide, a pinned <-> one-column switch never moves the caret line against the slide.
 * The frames run through main's own slide decision ([slideFrameTarget], moved out of FormDialogContent unchanged), with the
 * logged inputs of diag run 46096097459 (#381's final head; report form, 200%, density 1): field 1324..1470 and label
 * 1198..1312 in the body's content, caret line 1340..1378, bodyTop 136; one column adds bodyTop to every position.
 *
 * On screen the caret line is read in the outer viewport, which doesn't move across a switch (the dialog fills the area in
 * both modes): pinned, bodyTop + caret - target (the outer scroller has no range there); one column, caret - target.
 */
class FormDialogSwapFrameTest {
    private val margin = 8f
    private val bodyTop = 136f
    private val caretInBody = 1340f..1378f
    private val labelInBody = 1198f..1312f
    private val place = BodyPlace(Any(), Rect(0f, 1324f, 272f, 1470f), Rect(0f, 1340f, 2f, 1378f), null, bodyTop,
        bodyHeight = 1830, belowBody = 0f, label = Rect(0f, 1198f, 272f, 1312f))

    /** One logged frame: the mode, the per-frame raw target, the viewport, the scroll range, and the slide's end layout. */
    private class Frame(val pinned: Boolean, val raw: Int, val v: Float, val maxValue: Int, val end: EndLayout, val endTarget: Int = 0)

    /** The frames through [slideFrameTarget] with one clamp; each result paired with the caret line's outer-viewport top. */
    private fun run(frames: List<Frame>, slide: KeyboardSlide): List<Pair<Int, Float>> {
        val clamp = SlideClamp()
        return frames.map { f ->
            val shift = if (f.pinned) 0f else bodyTop
            val caretTop = caretInBody.start + shift
            val t = slideFrameTarget(f.raw, slide, place, f.pinned, { _, _ -> f.end }, { f.endTarget }, clamp, caretTop,
                caretInBody.endInclusive + shift, f.v, (labelInBody.start + shift)..(labelInBody.endInclusive + shift), margin,
                f.maxValue)
            t to (caretTop - t + (if (f.pinned) bodyTop else 0f))
        }
    }

    /**
     * S3, the discriminator: keyboard-first-on's arrival on API35 (probe d=302..306). Four pinned frames clamped to the
     * slide (1312, 1321, 1321, 1321), then the first one-column frame, where the end's target is 1318 (branch=same). On main
     * the swap takes 1318, so the caret line goes 155 -> 158 on screen, against the arrival (drawn: f74, +2).
     */
    @Test fun anArrivalsSwapToOneColumnNeverMovesTheCaretLineDown() {
        val end = EndLayout(pinned = false, viewport = 357f)
        val frames = listOf(Frame(true, 1312, 256f, 1574, end), Frame(true, 1321, 201f, 1629, end),
            Frame(true, 1312, 165f, 1665, end), Frame(true, 1312, 138f, 1692, end),
            Frame(false, 1318, 422f, 1712, end, endTarget = 1318))
        val out = run(frames, KeyboardSlide(ime = 194f, target = 259f, navBottom = 24f, arriving = true))
        assertEquals("The pinned frames are main's logged ones", listOf(1312, 1321, 1321, 1321), out.take(4).map { it.first })
        val ys = out.map { it.second }
        assertTrue("The caret line moves only up during an arrival (outer-viewport tops ${ys.map { it.toInt() }}, targets " +
            "${out.map { it.first }})", ys.zipWithNext().all { (a, b) -> b <= a })
    }

    /**
     * B1, the discriminator: API36 reversed-on (probe d=128..129). A pinned arrival frame at 1312, then the keyboard reaches
     * its top as its target flips to hide (src 259, tgt 0): the first one-column frame takes the clamp branch (the end is
     * pinned), and the clamp, reset by the mode change, returns the raw 1318. On screen 164 -> 158: up, against the hide
     * (drawn: f88, -6).
     */
    @Test fun aSwapAtAReversalNeverMovesTheCaretLineAgainstTheHide() {
        val clamp = SlideClamp()
        fun frame(pinned: Boolean, raw: Int, v: Float, maxValue: Int, end: EndLayout, slide: KeyboardSlide): Pair<Int, Float> {
            val shift = if (pinned) 0f else bodyTop
            val t = slideFrameTarget(raw, slide, place, pinned, { _, _ -> end }, { 0 }, clamp, caretInBody.start + shift,
                caretInBody.endInclusive + shift, v, (labelInBody.start + shift)..(labelInBody.endInclusive + shift), margin, maxValue)
            return t to (caretInBody.start + shift - t + (if (pinned) bodyTop else 0f))
        }
        val arrival = frame(true, 1312, 252f, 1578, EndLayout(false, 357f), KeyboardSlide(60f, 259f, 24f, arriving = true))
        val reversal = frame(false, 1318, 357f, 1777, EndLayout(true, 288f), KeyboardSlide(259f, 0f, 24f, arriving = false))
        assertEquals("The pinned frame is main's logged one", 1312, arrival.first)
        assertTrue("During the hide the caret line never moves up (${arrival.second.toInt()} -> ${reversal.second.toInt()}, " +
            "targets ${arrival.first} -> ${reversal.first})", reversal.second >= arrival.second)
    }

    /**
     * The hide guard (a GUARD, not a discriminator: it holds on main too): text-first-on's hide on API35 (probe d=175..176).
     * The last one-column frame at 3011 (clamp branch, the end pinned), then the first pinned frame, where the end's target
     * is 2999. On screen 251 -> 263: down, with the hide.
     */
    @Test fun guardAHidesSwapToPinnedMovesTheCaretLineOnlyDown() {
        val clamp = SlideClamp()
        val slide = KeyboardSlide(ime = 202f, target = 0f, navBottom = 24f, arriving = false)
        val caret = 3126f..3164f; val label = 1198f..1312f
        val oneColumn = slideFrameTarget(3011, slide, place, false, { _, _ -> EndLayout(true, 288f) }, { 0 }, clamp,
            caret.start + bodyTop, caret.endInclusive + bodyTop, 414f, (label.start + bodyTop)..(label.endInclusive + bodyTop),
            margin, 3430)
        val pinned = slideFrameTarget(3067, KeyboardSlide(147f, 0f, 24f, arriving = false), place, true,
            { _, _ -> EndLayout(true, 288f) }, { 2999 }, clamp, caret.start, caret.endInclusive, 165f, label, margin, 3375)
        val before = caret.start + bodyTop - oneColumn
        val after = bodyTop + caret.start - pinned
        assertEquals("main's logged one-column frame", 3011, oneColumn)
        assertTrue("During the hide the caret line never moves up ($before -> $after)", after >= before)
    }

    /**
     * The floors' order (GUARD): the caret line wholly in view beats the slide's direction. A swap frame whose carried place
     * would leave the caret line below the new viewport takes the place that shows it.
     */
    @Test fun guardTheCaretLineFloorBeatsTheDirection() {
        val clamp = SlideClamp()
        val slide = KeyboardSlide(ime = 194f, target = 259f, navBottom = 24f, arriving = true)
        slideFrameTarget(1321, slide, place, true, { _, _ -> EndLayout(false, 30f) }, { 0 }, clamp, 1340f, 1378f, 201f,
            labelInBody, margin, 1629)
        // One column with a 30 px viewport: the caret line (38 px) can't stay where it was; it must be as low as it fits.
        val t = slideFrameTarget(1318, slide, place, false, { _, _ -> EndLayout(false, 30f) }, { 1318 + 150 }, clamp,
            1476f, 1514f, 30f, 1334f..1448f, margin, 2000)
        assertTrue("The caret line's top is in view (target $t)", 1476f - t >= -0.5f && 1476f - t <= 30f)
    }
}
