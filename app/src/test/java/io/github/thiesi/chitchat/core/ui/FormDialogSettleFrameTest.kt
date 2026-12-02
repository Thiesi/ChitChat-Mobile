package io.github.thiesi.chitchat.core.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #383 (PL): a carried arrival's settle move is drawn in a frame with no inset change. Diag run 46890340519 (API35
 * interrupted-on, probe 317933..317934) had the inset's last step (253 -> 259) and the settle (carried 1321 -> the end's
 * 1318) in one placement, drawn together at f87 (+2, against the arrival per frame).
 *
 * A frame is modelled as its frame time, the same for every call in one frame ([currentFrameTime] on a device). Each
 * placement is [SlideClamp.observeInset] (the outer placement's first step) and then [slideFrameTarget]. The slide's
 * frames are S3's (FormDialogSwapFrameTest: keyboard-first-on's arrival on API35), which end carried at 1321.
 */
class FormDialogSettleFrameTest {
    private val margin = 8f
    private val bodyTop = 136f
    private val place = BodyPlace(Any(), Rect(0f, 1324f, 272f, 1470f), Rect(0f, 1340f, 2f, 1378f), null, bodyTop,
        bodyHeight = 1830, belowBody = 0f, label = Rect(0f, 1198f, 272f, 1312f))
    private val end = EndLayout(pinned = false, viewport = 357f)

    /** One placement in [frame]: the inset observed, then the decision; [slide] null when settled. */
    private fun placement(clamp: SlideClamp, frame: Long, ime: Int, slide: KeyboardSlide?, pinned: Boolean, raw: Int, v: Float,
        maxValue: Int, endTarget: Int = 0): Int {
        clamp.observeInset(ime, holding = slide != null, frame = frame)
        val shift = if (pinned) 0f else bodyTop
        return slideFrameTarget(raw, slide, place, pinned, { _, _ -> end }, { endTarget }, clamp, 1340f + shift, 1378f + shift,
            v, (1198f + shift)..(1312f + shift), margin, maxValue, frame)
    }

    /** S3's slide in frames 1..5, carried to 1321 at the switch; returns the clamp. */
    private fun carriedArrival(): SlideClamp {
        val clamp = SlideClamp()
        fun slide(ime: Float) = KeyboardSlide(ime = ime, target = 259f, navBottom = 24f, arriving = true)
        placement(clamp, 1, 60, slide(60f), true, 1312, 256f, 1574)
        placement(clamp, 2, 120, slide(120f), true, 1321, 201f, 1629)
        placement(clamp, 3, 170, slide(170f), true, 1312, 165f, 1665)
        placement(clamp, 4, 210, slide(210f), true, 1312, 138f, 1692)
        val swap = placement(clamp, 5, 253, slide(253f), false, 1318, 422f, 1712, endTarget = 1318)
        assertEquals("The switch frame is carried (F1)", 1321, swap)
        return clamp
    }

    /**
     * The discriminator: the inset's last step and the settle in one frame (6). Every call in that frame keeps the carried
     * 1321; the next frame (7), with the inset unchanged, takes the end's 1318.
     */
    @Test fun aSettleInTheFrameTheInsetStoppedKeepsTheCarriedPlaceUntilTheNextFrame() {
        val clamp = carriedArrival()
        val first = placement(clamp, 6, 259, null, false, 1318, 357f, 1777)
        assertEquals("The settle in the inset's last frame keeps the carried place", 1321, first)
        assertTrue("A step must release it", clamp.held)
        val again = placement(clamp, 6, 259, null, false, 1318, 357f, 1777)
        assertEquals("A second placement in the same frame keeps it too", 1321, again)
        val next = placement(clamp, 7, 259, null, false, 1318, 357f, 1777)
        assertEquals("The next frame takes the end's target", 1318, next)
        assertFalse(clamp.held)
    }

    /** GUARD (text-first-on f93): the settle a frame after the inset's last step takes the end's target at once. */
    @Test fun guardASettleAFrameAfterTheInsetStoppedTakesTheEndAtOnce() {
        val clamp = carriedArrival()
        assertEquals(1321, placement(clamp, 6, 259, KeyboardSlide(259f, 259f, 24f, arriving = true), false, 1318, 357f, 1777,
            endTarget = 1318))
        assertEquals(1318, placement(clamp, 7, 259, null, false, 1318, 357f, 1777))
        assertFalse(clamp.held)
    }

    /** GUARD: an unknown frame never holds. */
    @Test fun guardAnUnknownFrameTakesTheEndAtOnce() {
        val clamp = carriedArrival()
        clamp.observeInset(259, holding = false, frame = NoFrame)
        assertEquals(1318, slideFrameTarget(1318, null, place, false, { _, _ -> end }, { 0 }, clamp, 1476f, 1514f, 357f,
            1334f..1448f, margin, 1777))
        assertFalse(clamp.held)
    }

    /** GUARD: a kept place that would show the caret line out of view, or outside the range, is never kept. */
    @Test fun guardTheCaretLineFloorAndTheRangeBeatTheHold() {
        val clamp = carriedArrival()
        assertEquals("caret line below a 30 px viewport", 1318, placement(clamp, 6, 259, null, false, 1318, 30f, 1777))
        val other = carriedArrival()
        assertEquals("range shorter than the kept place", 1318, placement(other, 6, 259, null, false, 1318, 357f, 1320))
    }

    /** GUARD: a new slide's start drops whatever was carried. */
    @Test fun guardANewSlideStartsClean() {
        val clamp = carriedArrival()
        clamp.observeInset(259, holding = false, frame = 7)
        clamp.observeInset(240, holding = true, frame = 8)
        clamp.observeInset(0, holding = false, frame = 9)
        assertEquals(1318, placement(clamp, 9, 0, null, false, 1318, 357f, 1777))
    }
}
