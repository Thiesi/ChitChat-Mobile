package io.github.thiesi.chitchat.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #391 (TL, PL): showOnScreenTarget, where a ScrollBy from SHOW_ON_SCREEN or a scroll-to lands in a form dialog. Content
 * px, margin 8 px (CI's density 1). TL condition 5: every place it adjusts keeps the field fully visible (or, taller than
 * the viewport, covering it), so Compose's next delta for the field is 0 and ui-test's scroll-to loop ends; the sweep
 * asserts that for every Compose place.
 */
class ShowOnScreenTargetTest {
    private val margin = 8f

    private fun target(value: Float, composed: Float, field: ClosedFloatingPointRange<Float>, label: ClosedFloatingPointRange<Float>?,
        v: Float, maxValue: Float = 10_000f) =
        showOnScreenTarget(value, composed, field.start, field.endInclusive, label?.start, label?.endInclusive, v, maxValue, margin)

    @Test fun aZeroDeltaNeverMoves() {
        // A fully visible field whose label the person's own scroll left cut stays put (PL, #372).
        assertEquals(150f, target(150f, 150f, 200f..300f, 140f..180f, 400f))
    }

    @Test fun noLabelOrNotTheFieldKeepsComposesPlace() {
        assertEquals(73f, target(0f, 73f, 138f..473f, null, 400f))
        // Compose's place puts neither of the field's edges flush: another node was the target (a page scroll, the
        // counter, a category), so its place stands even with the label half there.
        assertEquals(60f, target(0f, 60f, 138f..473f, 16f..130f, 400f))
    }

    @Test fun aSeparateLabelOverAFieldCutAtTheBottomGoesEntirelyOut() {
        // T1's geometry: bottom-flush (473 - 400 = 73) puts the label (16..130) at -57..57. Out: its bottom on the edge;
        // whole would cut the field's bottom. The field stays whole: 138 >= 130 and 473 <= 530.
        assertEquals(130f, target(0f, 73f, 138f..473f, 16f..130f, 400f))
    }

    @Test fun aOneLineFloatingLabelLeftFlushGetsItsAir() {
        // T3: top-flush puts the node's top, and the one-line label's (lineHeight/2 - labelHeight/2 = 0), on the edge.
        assertEquals(192f, target(228f, 200f, 200f..256f, 200f..228f, 400f))
    }

    @Test fun aWrappedFloatingLabelIsNotCutByItsOverhang() {
        // T2: a three-line label (84 px, line 28) overhangs the node's top by (84 - 28) / 2 = 28.
        assertEquals(164f, target(250f, 200f, 200f..300f, 172f..256f, 400f))
    }

    @Test fun whenNeitherPlaceKeepsTheFieldComposesPlaceStands() {
        // Known limit: the label, its air and the field don't fit together (164 is below the lowest place keeping the field,
        // 190), and out would cut the field's top.
        assertEquals(200f, target(250f, 200f, 200f..290f, 172f..256f, 100f))
        // Known limit: the content's top. The body's first field can't have air above it at 0.
        assertEquals(4f, target(30f, 4f, 4f..60f, 4f..32f, 400f))
        // Known limit: the range's end. Out (130) is past maxValue 100; whole would cut the field.
        assertEquals(73f, target(0f, 73f, 138f..473f, 16f..130f, 400f, maxValue = 100f))
    }

    @Test fun aFieldTallerThanTheViewportKeepsCoveringIt() {
        // Top-flush on a 500 px field in a 200 px viewport: its floating label overhangs by 14. Whole would uncover the
        // field's top; out (314) keeps it covering 314..514.
        assertEquals(314f, target(150f, 300f, 300f..800f, 286f..314f, 200f))
        // A separate label above it is already out at top-flush: Compose's place.
        assertEquals(300f, target(150f, 300f, 300f..800f, 180f..290f, 200f))
    }

    /**
     * TL condition 5, the sweep: for each geometry and every Compose place 1 px apart, the result is Compose's place, or a
     * place keeping the field fully visible (covering, if taller) with the label whole with its air or entirely out.
     */
    @Test fun everyAdjustedPlaceKeepsTheFieldSoScrollToEnds() {
        class G(val field: ClosedFloatingPointRange<Float>, val label: ClosedFloatingPointRange<Float>, val v: Float, val max: Float)
        val geometries = listOf(
            G(138f..473f, 16f..130f, 400f, 600f),   // T1, separate
            G(200f..256f, 200f..228f, 400f, 900f),  // T3, one line
            G(200f..300f, 172f..256f, 400f, 900f),  // T2, wrapped
            G(300f..800f, 286f..314f, 200f, 900f),  // taller, floating
            G(300f..800f, 180f..290f, 200f, 900f),  // taller, separate
            G(200f..290f, 172f..256f, 100f, 900f),  // doesn't fit with its air
        )
        var adjusted = 0
        for (g in geometries) {
            val fits = g.field.endInclusive - g.field.start <= g.v
            for (composed in 0..g.max.toInt()) {
                val c = composed.toFloat()
                val t = target(c + 37f, c, g.field, g.label, g.v, g.max)
                if (t == c) continue
                adjusted++
                val detail = "field=${g.field} label=${g.label} v=${g.v} composed=$c -> $t"
                if (fits) assertTrue("the field stays fully visible ($detail)", g.field.start >= t - 0.5f && g.field.endInclusive <= t + g.v + 0.5f)
                else assertTrue("the field still covers the viewport ($detail)", g.field.start <= t + 0.5f && g.field.endInclusive >= t + g.v - 0.5f)
                assertFalse("the label is whole with its air or out ($detail)", labelHalf(t, g.label.start, g.label.endInclusive, margin))
                assertTrue("inside the range ($detail)", t >= -0.5f && t <= g.max + 0.5f)
            }
        }
        assertTrue("the sweep adjusted some places ($adjusted)", adjusted >= 4)
    }
}
