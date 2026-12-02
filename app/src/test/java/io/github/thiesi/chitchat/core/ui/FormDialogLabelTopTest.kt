package io.github.thiesi.chitchat.core.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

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

    /** StepUp at 200% landscape after the keyboard hides: the border kept at 12 moves to 24, the label whole with 8 (TL). */
    @Test fun afterTheKeyboardHidesTheLandscapeLabelGetsItsMargin() {
        assertEquals(24f, keptFieldOffset(12f, margin, 16f, 272f, 70f), 0f)
        assertEquals("today's", 12f, keptFieldOffset(12f, margin, 0f, 272f, 70f), 0f)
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
        assertEquals("protected: the settle's 448", 448, newFrame(box, 16f, 448, SlideClamp(), 82f, false, false, 82f, 448, 616))
        assertEquals("unprotected (46f593d): the field's top cut 16", 476, slideFrameTarget(448, arrival, place(box), false,
            { _, _ -> EndLayout(false, 82f) }, { 448 }, SlideClamp(), null, null, 82f, labelExtent(box, null, band, 16f), margin, 616))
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

    // The sweep (PL, TL on 56db8e3): the real slideFrameTarget with the end viewport fixed at the settle's and this frame's v
    // stepping 1 px; equal at every step to d12ed1a's input (no published text: today's band) -------------------------------

    /** The new head's call (FormDialogContent.slideTarget): the protected extent, judged at min(this frame's v, the end's). */
    private fun newFrame(box: Rect, half: Float, raw: Int, clamp: SlideClamp, v: Float, pinned: Boolean, endPinned: Boolean,
        endV: Float, tEnd: Int, maxValue: Int, slide: KeyboardSlide = arrival) = slideFrameTarget(raw, slide, place(box), pinned,
        { _, _ -> EndLayout(endPinned, endV) }, { tEnd }, clamp, null, null, v, protectedLabelExtent(box, null, band, half, v, margin),
        margin, maxValue, NoFrame, { at -> protectedLabelExtent(box, null, band, half, at, margin) }, box.top..box.bottom)

    /** d12ed1a's input: no published text, so today's band. */
    private fun oldFrame(box: Rect, raw: Int, clamp: SlideClamp, v: Float, pinned: Boolean, endPinned: Boolean, endV: Float,
        tEnd: Int, maxValue: Int, slide: KeyboardSlide = arrival) = slideFrameTarget(raw, slide, place(box), pinned,
        { _, _ -> EndLayout(endPinned, endV) }, { tEnd }, clamp, null, null, v, labelExtent(box, null, band), margin, maxValue)

    /** 56db8e3's call: the extent protected at this frame's v only (no end viewport). */
    private fun frame56(box: Rect, half: Float, raw: Int, v: Float, endV: Float, tEnd: Int, maxValue: Int) =
        slideFrameTarget(raw, arrival, place(box), false, { _, _ -> EndLayout(false, endV) }, { tEnd }, SlideClamp(), null, null, v,
            protectedLabelExtent(box, null, band, half, v, margin), margin, maxValue)

    /**
     * [before] set: each frame's raw is the real restore's, heightTarget's keep-offset then fits-whole clauses at this frame's v, in this
     * scroller's coordinates (the new head's clause with the label, d12ed1a's without), as the mode-switch branch receives it.
     * Production computes that raw in FormDialog.kt's two slideTarget callers, each at the current frame's viewport:
     * `heightStep` (FormDialog.kt:248, `heightTarget(state, box, caret, trailing, before, viewport.toFloat(), label)`) and the
     * placement restore (FormDialog.kt:349, the same call at `viewportHeight`). For StepUp's field (no caret, its earlier
     * place in view) heightTarget is keptFieldOffset then wholeFieldTarget, with the same beforeField, v, h, label half and
     * margin modelled here.
     * Unset: a ramp, for the same-mode branch, which ignores raw (it acts on the end's target).
     */
    private fun sweep(name: String, box: Rect, half: Float, vFrom: Int, vTo: Int, rawFrom: Int, rawTo: Int, pinned: Boolean,
        endPinned: Boolean, endV: Float, tEnd: Int, maxValue: Int, slide: KeyboardSlide = arrival, before: Float? = null): List<String> {
        val newClamp = SlideClamp(); val oldClamp = SlideClamp()
        val steps = kotlin.math.abs(vTo - vFrom)
        val diffs = mutableListOf<String>()
        for (i in 0..steps) {
            val v = (vFrom + (if (vTo < vFrom) -i else i)).toFloat()
            val ramp = rawFrom + ((rawTo - rawFrom) * i) / maxOf(1, steps)
            // heightTarget's order for a field with no caret and an earlier place in view: keep-offset, then fits-whole.
            fun restore(h: Float) = before?.let {
                wholeFieldTarget(box.top - keptFieldOffset(it, margin, h, v, box.height), box.top, box.bottom, v, margin, h)
                    .roundToInt() }
            val rawNew = restore(half) ?: ramp
            val rawOld = restore(0f) ?: ramp
            val n = newFrame(box, half, rawNew, newClamp, v, pinned, endPinned, endV, tEnd, maxValue, slide)
            val o = oldFrame(box, rawOld, oldClamp, v, pinned, endPinned, endV, tEnd, maxValue, slide)
            if (n != o) diffs += "$name v=$v raw=$rawNew/$rawOld old=$o new=$n"
        }
        return diffs
    }

    /**
     * The floor's own behaviour (TL, lt6's finding kept): on a raw that cuts a field that fits the frame, the target is the
     * field's bottom less v, so the frames differ from d12ed1a by design: 189 frames on gate/lt6 (5369769), e.g. v 288:
     * d12ed1a 0, new 243. Production raws don't reach this in an arrival: heightTarget keeps a fitting field whole (keep-offset
     * clamps to v - h, then fits-whole), and SlideClamp.apply only raises the target.
     */
    @Test fun onARawThatCutsAFittingFieldTheFloorKeepsItWhole() {
        val newClamp = SlideClamp(); val oldClamp = SlideClamp()
        for (i in 0..188) {
            val v = (288 - i).toFloat(); val raw = (195 * i) / 188
            val n = newFrame(portrait, 16f, raw, newClamp, v, true, false, 357f, 195, 342)
            val o = oldFrame(portrait, raw, oldClamp, v, true, false, 357f, 195, 342)
            assertEquals("v $v raw $raw (d12ed1a $o)", maxOf(o, 531 - v.toInt()), n)
        }
    }

    /**
     * The premise of the floor's no-op in arrivals (PL): with no caret and no label to protect, SlideClamp.apply only raises
     * the target in an arrival (the larger of raw and the previous frame's), whatever the raws do.
     */
    @Test fun inAnArrivalApplyOnlyRaisesTheTarget() {
        val clamp = SlideClamp(); var previous: Float? = null
        for ((i, raw) in listOf(40f, 10f, 90f, 90f, 5f, 200f, 150f, 151f, 0f, 300f).withIndex()) {
            val t = clamp.apply(raw, true, true, null, null, 288f, NoLabelExtent.start, NoLabelExtent.endInclusive, margin)
            assertEquals("frame $i raw $raw", previous?.let { maxOf(raw, it) } ?: raw, t, 0f)
            previous?.let { assertTrue("frame $i: an arrival never lowers ($it -> $t)", t >= it) }
            previous = t
        }
    }

    /** The same in a hide: SlideClamp.apply only lowers the target (the smaller of raw and the previous frame's). */
    @Test fun inAHideApplyOnlyLowersTheTarget() {
        val clamp = SlideClamp(); var previous: Float? = null
        for ((i, raw) in listOf(300f, 320f, 250f, 250f, 400f, 100f, 180f, 99f, 342f, 0f).withIndex()) {
            val t = clamp.apply(raw, false, false, null, null, 288f, NoLabelExtent.start, NoLabelExtent.endInclusive, margin)
            assertEquals("frame $i raw $raw", previous?.let { minOf(raw, it) } ?: raw, t, 0f)
            previous?.let { assertTrue("frame $i: a hide never raises ($it -> $t)", t <= it) }
            previous = t
        }
    }

    /** stepup-font200-portrait's field in the pinned body before the tap: the logged raw 0 with the field's offset 265. */
    private val portraitPinned = Rect(0f, 265f, 272f, 336f)

    private val landscape = Rect(0f, 460f, 272f, 530f)
    private val portrait = Rect(0f, 460f, 272f, 531f)
    private val hide = KeyboardSlide(ime = 120f, target = 0f, navBottom = 24f, arriving = false)

    /**
     * PL (proof run 46982750366): StepUp at 200% portrait, the keyboard's hide goes column -> pinned. Each frame from the
     * probe log, per level: the column frames (box 460..530, raw 194) and then the pinned frames (box 372..442 in the pinned
     * body, raw = the logged range end), the end pinned with viewport 336 and tEnd 106.
     * - d12ed1a: the pinned frames are same-mode frames on tEnd, 106 in every one. At v 213 the field (top 372 - 106 = 266)
     *   is below the viewport: the PL's drawn frames show no text line for about four frames (~85 ms), on both levels.
     * - This head: the field-whole floor gives max(106, 442 - v), the field whole and bottom-flush (the logged targets).
     * - The column frames are equal on both heads (194).
     * This replaces the sweep's earlier "portrait mode-switch hide" case, which modelled the hide in column coordinates
     * only and said the frames were equal; the drawn frames refuted it.
     */
    @Test fun portraitsColumnToPinnedHideKeepsTheFieldWhole() {
        val column = Rect(0f, 460f, 272f, 530f); val pinnedBox = Rect(0f, 372f, 272f, 442f)
        val levels = mapOf(
            "API35" to (listOf(367 to 331) to listOf(276 to 166, 311 to 131, 336 to 106)),
            "API35 base" to (listOf(369 to 329) to listOf(213 to 229, 276 to 166, 296 to 146, 333 to 109, 336 to 106)),
            "API36" to (listOf(369 to 329) to listOf(213 to 229, 278 to 164, 312 to 130, 336 to 106)),
            "API36 base" to (listOf(369 to 329) to listOf(213 to 229, 296 to 146, 333 to 109, 336 to 106)))
        for ((level, frames) in levels) {
            val newClamp = SlideClamp(); val oldClamp = SlideClamp()
            for ((v, max) in frames.first) {
                val n = newFrame(column, 16f, 194, newClamp, v.toFloat(), false, true, 336f, 106, max, hide)
                val o = oldFrame(column, 194, oldClamp, v.toFloat(), false, true, 336f, 106, max, hide)
                assertEquals("$level column v $v: equal on both heads", 194, o)
                assertEquals("$level column v $v: equal on both heads", 194, n)
            }
            for ((v, raw) in frames.second) {
                val n = newFrame(pinnedBox, 16f, raw, newClamp, v.toFloat(), true, true, 336f, 106, raw, hide)
                val o = oldFrame(pinnedBox, raw, oldClamp, v.toFloat(), true, true, 336f, 106, raw, hide)
                assertEquals("$level pinned v $v: d12ed1a's frame is tEnd (the red-before)", 106, o)
                assertEquals("$level pinned v $v: the field whole, bottom-flush", maxOf(106, 442 - v), n)
                assertTrue("$level pinned v $v: the field's bottom is in view", 442 - n <= v)
            }
        }
    }

    @Test fun theSweepIsEqualToD12ed1aInEveryFrame() {
        val diffs = sweep("landscape same-mode arrival", landscape, 16f, 272, 82, 262, 448, false, false, 82f, 448, 616) +
            sweep("landscape mode-switch arrival", landscape, 16f, 272, 82, 262, 448, true, false, 82f, 448, 616, before = 198f) +
            sweep("portrait same-mode arrival", portrait, 16f, 600, 357, 0, 195, false, false, 357f, 195, 342) +
            sweep("portrait mode-switch arrival", portraitPinned, 16f, 357, 100, 0, 0, true, false, 357f, 195, 342, before = 265f)
        // The arrivals include the field-whole floor (TL): a no-op there, since 448 + v >= 530 for every v >= 82. The portrait
        // hide is not equal (proof run 46982750366): see portraitsColumnToPinnedHideKeepsTheFieldWhole.
        assertTrue("every frame equals d12ed1a's: ${diffs.take(5)} (${diffs.size} differ)", diffs.isEmpty())
    }

    /**
     * PL ruling (B): StepUp at 200% landscape hiding the keyboard (end 436, the label whole with 8 at the settle). In every
     * frame the field stays whole: t = max(436, its bottom - v), riding the keyboard's edge down to 436 at v 94.
     */
    @Test fun aHideKeepsTheFieldWholeInEveryFrameAndRevealsTheLabel() {
        val clamp = SlideClamp()
        for (v in 82..272) {
            val t = newFrame(landscape, 16f, 436, clamp, v.toFloat(), false, false, 272f, 436, 616, hide)
            assertEquals("v $v", maxOf(436, 530 - v), t)
        }
    }

    /** Red before: 68857c4's frames (no field-whole floor) applied the end target 436 from the first frame, cutting 12. */
    @Test fun sixtyEightEightFivesHideCutTheFieldWhileTheKeyboardWasUp() {
        for (v in 82..272) {
            val t = slideFrameTarget(436, hide, place(landscape), false, { _, _ -> EndLayout(false, 272f) }, { 436 }, SlideClamp(),
                null, null, v.toFloat(), protectedLabelExtent(landscape, null, band, 16f, v.toFloat(), margin), margin, 616,
                NoFrame, { at -> protectedLabelExtent(landscape, null, band, 16f, at, margin) })
            assertEquals("v $v", 436, t)
            if (v < 94) assertTrue("v $v: the field's bottom cut ${530 - v - 436} px", 530 - t > v)
        }
    }

    /**
     * TL (cdce307): a floating-label field with a caret through a hide where the floor acts. carry records the drawn target,
     * so the carried line is caretTop - the floored target, and the line never moves up during the hide.
     */
    @Test fun carryRecordsTheFlooredTargetForAFieldWithACaret() {
        val clamp = SlideClamp()
        val caretTop = 476f; val caretBottom = 514f
        var lastLine = Float.NEGATIVE_INFINITY
        for (v in 82..272 step 2) {
            val r = clamp.carry(436f, false, caretTop, caretBottom, 0f, v.toFloat(), NoLabelExtent.start, NoLabelExtent.endInclusive,
                margin, 616, false, landscape.top..landscape.bottom)
            assertEquals("v $v: the floored target", maxOf(436f, 530f - v), r, 0f)
            val line = checkNotNull(clamp.carriedLine)
            assertEquals("v $v: the carried line is the drawn one", caretTop - r, line, 0f)
            assertTrue("v $v: the line never moves up in a hide ($lastLine -> $line)", line >= lastLine)
            lastLine = line
        }
    }

    @Test fun theFieldWholeFloorIsOffWithoutPublishedText() {
        for (t in listOf(0f, 436f, 448f, 600f)) for (v in listOf(30f, 82f, 272f)) {
            assertEquals(t, fieldWholeFloor(t, null, v), 0f)
        }
        assertEquals("a field taller than v: unchanged", 300f, fieldWholeFloor(300f, 100f..400f, 82f), 0f)
    }

    /** Red before (56db8e3's call, protection at this frame's v only): the same-mode arrival takes the label out at v >= 94. */
    @Test fun fiftySixDbsCallTookTheLabelOutInEarlySameModeFrames() {
        for (v in 272 downTo 82) {
            val t = frame56(landscape, 16f, 448, v.toFloat(), 82f, 448, 616)
            assertEquals("v $v", if (v >= 94) 476 else 448, t)
        }
    }

    /** The boundary at a fractional density (2.75): one fit expression decides the settle and the floors, so no 1-ulp jump. */
    @Test fun atTheFitBoundaryTheFrameEqualsTheSettle() {
        val m = 8f * 2.75f; val half = 43.3f; val h = 191.4f; val boxTop = 900f
        val edge = h + m + half
        for (v in listOf(Math.nextDown(edge), edge, Math.nextUp(edge))) {
            val box = Rect(0f, boxTop, 272f, boxTop + h)
            val settle = (boxTop - keptFieldOffset(-50f, m, half, v, h)).let { kotlin.math.round(it).toInt() }
            val t = slideFrameTarget(settle, arrival, place(box), false, { _, _ -> EndLayout(false, v) }, { settle }, SlideClamp(),
                null, null, v, protectedLabelExtent(box, null, band, half, v, m), m, 100_000,
                extentAt = { at -> protectedLabelExtent(box, null, band, half, at, m) })
            assertEquals("v $v", settle, t)
            val e = protectedLabelExtent(box, null, band, half, v, m)
            assertTrue("v $v: no half label at the settle", !labelHalf(t.toFloat(), e.start, e.endInclusive, m) ||
                e == NoLabelExtent)
        }
    }
}
