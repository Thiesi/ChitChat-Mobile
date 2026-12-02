package io.github.thiesi.chitchat.core.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #415 (TL, PL rulings 2026-12-02): heightTarget's box clauses keep a published floating label's top (box.top - H/2) in
 * view with the margin, not only the border; when label and field don't both fit, the field wins, whole and bottom-flush
 * (or the border at the margin for a field taller than the viewport), independent of the earlier offset. With no label
 * every clause is today's, bit for bit. Inputs are diag run 46961100859's logged restores (density 1, margin 8).
 */
class FormDialogLabelTopTest {
    private val margin = 8f

    // Today's clauses, verbatim from heightTarget before #415, for the bit-identical sweeps.
    private fun todayKept(beforeField: Float, v: Float, h: Float): Float {
        val lo = margin; val hi = v - h
        return if (hi >= lo) beforeField.coerceIn(lo, hi) else beforeField.coerceIn(hi, lo)
    }
    private fun todayUnseen(boxTop: Float, boxBottom: Float, value: Float, v: Float): Float {
        val top = value; val bottom = top + v
        return when {
            boxTop - margin < top || (boxBottom - boxTop) + margin > v -> boxTop - margin
            boxBottom > bottom -> boxBottom - v
            else -> value
        }
    }
    private fun todayWhole(target: Float, boxTop: Float, boxBottom: Float, v: Float): Float {
        var t = target
        if ((boxBottom - boxTop) + margin <= v) {
            if (boxTop - margin < t) t = boxTop - margin
            else if (boxBottom > t + v) t = boxBottom - v
        }
        return t
    }

    /** §6 at 100% (sos-band-100-r1): the field cut at its top (-2), a 16 px label: today the label is flush (air 0). */
    @Test fun sixAt100PercentGivesTheLabelItsMargin() {
        val boxTop = 24f; val target = boxTop - keptFieldOffset(-2f, margin, 8f, 217f, 56f)
        assertEquals(8f, target, 0f)
        assertEquals("the label's top 8 below the viewport's top", 8f, (boxTop - 8f) - target, 0f)
        assertEquals("today's", 16f, boxTop - keptFieldOffset(-2f, margin, 0f, 217f, 56f), 0f)
    }

    /** §6 at 200% (sos-band-200-r1): a 32 px label; today it's cut by 8. */
    @Test fun sixAt200PercentGivesTheLabelItsMargin() {
        val boxTop = 30f; val target = boxTop - keptFieldOffset(-3f, margin, 16f, 183f, 70f)
        assertEquals(6f, target, 0f)
        assertEquals(8f, (boxTop - 16f) - target, 0f)
        assertEquals("today's", 22f, boxTop - keptFieldOffset(-3f, margin, 0f, 183f, 70f), 0f)
    }

    /** stepup-font200-landscape (PL ruling (i)): label + field don't fit (94 > 82); whole and bottom-flush at 448. */
    @Test fun aFieldThatFitsOnlyWithoutItsLabelIsWholeAndBottomFlushWhateverItsEarlierOffset() {
        for (before in listOf(-500f, 0f, 12f, 198f, 5000f))
            assertEquals("beforeField $before", 448f, 460f - keptFieldOffset(before, margin, 16f, 82f, 70f), 0f)
    }

    /** fixture-font200-landscape (PL ruling, known limit): a field taller than the viewport: the border at the margin. */
    @Test fun aFieldTallerThanTheViewportKeepsItsBorderAtTheMargin() {
        for (before in listOf(-500f, -97f, 0f, 72f, 5000f))
            assertEquals("beforeField $before", 996f, 1004f - keptFieldOffset(before, margin, 48f, 82f, 179f), 0f)
    }

    /** The portrait cases: an earlier offset that already leaves the label its margin is kept (no change). */
    @Test fun anEarlierOffsetThatAlreadyGivesTheLabelItsMarginIsKept() {
        assertEquals(195f, 460f - keptFieldOffset(265f, margin, 16f, 357f, 71f), 0f) // stepup-font200-portrait
        assertEquals(520f, 616f - keptFieldOffset(332f, margin, 16f, 189f, 93f), 0f) // fixture-default-portrait
        assertEquals(916f, 1004f - keptFieldOffset(88f, margin, 48f, 357f, 177f), 0f) // fixture-font200-portrait
        assertEquals(0f, 124f - keptFieldOffset(124f, margin, 8f, 180f, 56f), 0f) // stepup-default-portrait
    }

    @Test fun withNoLabelEveryClauseIsTodaysBitForBit() {
        val values = listOf(-300f, -8f, -0.5f, 0f, 3f, 8f, 12.5f, 40f, 82f, 183f, 357f, 900f)
        for (b in values) for (v in listOf(30f, 82f, 183f, 357f)) for (h in listOf(10f, 56f, 70f, 82f, 179f, 400f)) {
            assertEquals(todayKept(b, v, h), keptFieldOffset(b, margin, 0f, v, h), 0f)
            for (value in listOf(0f, 100f, 950f)) {
                assertEquals(todayUnseen(b + 900f, b + 900f + h, value, v), unseenFieldTarget(b + 900f, b + 900f + h, value, v, margin, 0f), 0f)
                assertEquals(todayWhole(value, b + 900f, b + 900f + h, v), wholeFieldTarget(value, b + 900f, b + 900f + h, v, margin, 0f), 0f)
            }
        }
    }

    @Test fun anUnseenFieldWithItsLabelAboveGetsTheLabelAtTheMargin() {
        // Box 100..156 above the view at 300: label + field fit (56 + 8 + 16 <= 183): the label's top at the margin.
        assertEquals(76f, unseenFieldTarget(100f, 156f, 300f, 183f, margin, 16f), 0f)
    }

    @Test fun anUnseenFieldThatFitsOnlyWithoutItsLabelIsWholeAndBottomFlush() {
        assertEquals(530f - 82f, unseenFieldTarget(460f, 530f, 0f, 82f, margin, 16f), 0f)
    }

    @Test fun anUnseenFieldTallerThanTheViewportKeepsItsBorderAtTheMargin() {
        assertEquals(996f, unseenFieldTarget(1004f, 1183f, 0f, 82f, margin, 48f), 0f)
    }

    @Test fun anUnseenFieldBelowGoesJustFarEnoughAndOneInViewStays() {
        assertEquals(700f - 183f, unseenFieldTarget(600f, 700f, 400f, 183f, margin, 16f), 0f) // below
        assertEquals(400f, unseenFieldTarget(450f, 500f, 400f, 183f, margin, 16f), 0f) // label 434 >= 408: stays
    }

    @Test fun aFittingFieldKeepsItsLabelsMarginAtTheTopOrGoesJustFarEnoughAtTheBottom() {
        assertEquals(76f, wholeFieldTarget(90f, 100f, 156f, 183f, margin, 16f), 0f) // label top 84 < 90 + 8
        assertEquals(400f - 183f, wholeFieldTarget(100f, 300f, 400f, 183f, margin, 16f), 0f) // bottom below: just enough
        assertEquals(50f, wholeFieldTarget(50f, 100f, 156f, 183f, margin, 16f), 0f) // whole with margin: unchanged
    }

    @Test fun aFieldThatFitsOnlyWithoutItsLabelGoesWholeAndBottomFlushInTheFitsClauseToo() {
        assertEquals(530f - 82f, wholeFieldTarget(460f, 460f, 530f, 82f, margin, 16f), 0f)
        assertEquals("taller than the viewport: no fits action", 996f, wholeFieldTarget(996f, 1004f, 1183f, 82f, margin, 48f), 0f)
    }

    /** The caret comes first (TL): every result with a label keeps a field that fits wholly in view, so a caret inside it stays. */
    @Test fun aFieldThatFitsStaysWholeSoACaretInsideItStaysInView() {
        for (b in listOf(-200f, 0f, 30f, 300f)) for (v in listOf(82f, 183f, 357f)) for (h in listOf(40f, 56f, 70f, 82f))
            for (half in listOf(8f, 16f, 48f)) for (t0 in listOf(-100f, 0f, 250f)) {
                if (h > v) continue
                val top = b + 400f; val bottom = top + h
                val t = wholeFieldTarget(unseenFieldTarget(top, bottom, t0, v, margin, half), top, bottom, v, margin, half)
                val k = wholeFieldTarget(top - keptFieldOffset(t0, margin, half, v, h), top, bottom, v, margin, half)
                for (x in listOf(t, k)) assertTrue("field $top..$bottom in view at $x (v $v, half $half)",
                    top - x >= -0.01f && bottom - x <= v + 0.01f)
            }
    }

    @Test fun theBandIsCentredOnTheBorderWithALabelAndTodaysWithout() {
        val box = Rect(0f, 8f, 272f, 78f)
        assertEquals(0f..16f, labelExtent(box, null, 16f, 8f))
        assertEquals(-8f..24f, labelExtent(box, null, 28f, 16f))
        assertEquals("no label: today's band", 8f..36f, labelExtent(box, null, 28f))
        assertEquals("a separate label wins", 1f..5f, labelExtent(box, Rect(0f, 1f, 1f, 5f), 28f, 16f))
    }

    // Slide frames (TL review of 46f593d): the floors act only on the label the settled rule protects --------------------

    private val band = 28f
    private fun place(box: Rect) = BodyPlace(Any(), box, null, null, 0f, bodyHeight = 2000, belowBody = 0f, label = null)
    private val arrival = KeyboardSlide(ime = 120f, target = 214f, navBottom = 24f, arriving = true)

    /** stepup-font200-landscape, same mode: every frame equals the settle (448); 46f593d's unprotected extent gave 476. */
    @Test fun aSameModeFrameNeverTakesAFloatingLabelOutByCuttingTheField() {
        val box = Rect(0f, 460f, 272f, 530f)
        fun frame(extent: ClosedFloatingPointRange<Float>) = slideFrameTarget(448, arrival, place(box), false,
            { _, _ -> EndLayout(false, 82f) }, { 448 }, SlideClamp(), null, null, 82f, extent, margin, 616)
        assertEquals("protected: the settle's 448", 448, frame(protectedLabelExtent(box, null, band, 16f, 82f, margin)))
        assertEquals("unprotected (46f593d): the field's top cut 16", 476, frame(labelExtent(box, null, band, 16f)))
    }

    /** stepup-font200-landscape, a mode switch (clamp branch, no caret): the label never acts; the border stays in view. */
    @Test fun aModeSwitchFrameNeverTakesAFloatingLabelOutByCuttingTheField() {
        val box = Rect(0f, 460f, 272f, 530f)
        for (v in listOf(60f, 82f)) {
            val t = slideFrameTarget(448, arrival, place(box), true, { _, _ -> EndLayout(false, 82f) }, { 448 }, SlideClamp(),
                null, null, v, protectedLabelExtent(box, null, band, 16f, v, margin), margin, 616)
            val none = slideFrameTarget(448, arrival, place(box), true, { _, _ -> EndLayout(false, 82f) }, { 448 }, SlideClamp(),
                null, null, v, NoLabelExtent, margin, 616)
            assertEquals("v $v: as if no label", none, t)
            assertTrue("v $v: the border not above the viewport ($t)", 460f - t >= 0f)
        }
    }

    /** §6 at 200%, same mode through an arrival: the label's top 8 below the viewport's top in every frame. */
    @Test fun sixsLabelKeepsItsMarginInEveryFrame() {
        val box = Rect(0f, 30f, 272f, 100f)
        for (v in listOf(300f, 260f, 220f, 183f)) {
            val t = slideFrameTarget(6, arrival, place(box), false, { _, _ -> EndLayout(false, 183f) }, { 6 }, SlideClamp(),
                null, null, v, protectedLabelExtent(box, null, band, 16f, v, margin), margin, 272)
            assertEquals("v $v", 8f, (30f - 16f) - t, 0f)
        }
    }

    /** A floating label with a caret, through carry: where label and field don't fit, the result is the no-label one. */
    @Test fun carryNeverActsOnAFloatingLabelTheFieldWins() {
        val box = Rect(0f, 460f, 272f, 530f)
        fun run(extent: (Float) -> ClosedFloatingPointRange<Float>): List<Float> {
            val clamp = SlideClamp()
            return listOf(82f, 70f, 60f).mapIndexed { i, v ->
                val e = extent(v)
                clamp.carry(440f + 4 * i, true, 476f, 514f, 0f, v, e.start, e.endInclusive, margin, 616, false)
            }
        }
        assertEquals(run { NoLabelExtent }, run { v -> protectedLabelExtent(box, null, band, 16f, v, margin) })
    }

    @Test fun noLabelAndASeparateLabelAreUnchanged() {
        val box = Rect(0f, 460f, 272f, 530f)
        for (v in listOf(30f, 82f, 183f, 357f)) {
            assertEquals(labelExtent(box, null, band), protectedLabelExtent(box, null, band, 0f, v, margin))
            val separate = Rect(0f, 300f, 272f, 414f)
            assertEquals(300f..414f, protectedLabelExtent(box, separate, band, 0f, v, margin))
            assertEquals("a separate label wins over a half", 300f..414f, protectedLabelExtent(box, separate, band, 16f, v, margin))
        }
    }

    /** The sweep, frames: a same-mode frame from a labelled settle keeps a field that fits whole. */
    @Test fun aSameModeFrameFromALabelledSettleKeepsAFittingFieldWhole() {
        for (b in listOf(0f, 30f, 300f)) for (v in listOf(82f, 183f, 357f)) for (h in listOf(56f, 70f, 82f))
            for (half in listOf(8f, 16f, 48f)) for (t0 in listOf(0f, 250f)) {
                if (h > v) continue
                val top = b + 400f; val box = Rect(0f, top, 272f, top + h)
                val settle = wholeFieldTarget(unseenFieldTarget(top, top + h, t0, v, margin, half), top, top + h, v, margin, half)
                val t = slideFrameTarget(settle.toInt(), arrival, place(box), false, { _, _ -> EndLayout(false, v) },
                    { settle.toInt() }, SlideClamp(), null, null, v, protectedLabelExtent(box, null, band, half, v, margin), margin, 100_000)
                assertTrue("field $top..${top + h} at $t (v $v, half $half)", top - t >= -1f && top + h - t <= v + 1f)
            }
    }
}
