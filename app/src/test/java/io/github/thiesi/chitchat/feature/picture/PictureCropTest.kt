package io.github.thiesi.chitchat.feature.picture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chosen square: it never leaves the photo and never gets smaller than is useful. */
class PictureCropTest {
    private val wide = PictureCrop(1000, 600)

    private fun assertInside(crop: PictureCrop) {
        assertTrue("$crop", crop.left >= -0.01f && crop.top >= -0.01f)
        assertTrue("$crop", crop.left + crop.side <= crop.width + 0.01f && crop.top + crop.side <= crop.height + 0.01f)
    }

    @Test fun itStartsAsTheLargestSquareInTheMiddle() {
        assertEquals(600f, wide.side, 0f); assertEquals(200f, wide.left, 0f); assertEquals(0f, wide.top, 0f)
        assertFalse(wide.changed)
    }

    @Test fun thePhotoFollowsTheFingerUpToItsEdge() {
        val moved = wide.moved(0.1f, 0f)
        assertEquals("Moving right shows more of the left", 140f, moved.left, 0.01f)
        assertTrue(moved.changed)
        assertEquals(0f, wide.moved(5f, 5f).left, 0.01f)
        assertEquals(400f, wide.moved(-5f, 0f).left, 0.01f)
        assertEquals("No room up or down at full size", 0f, wide.moved(0f, -5f).top, 0.01f)
    }

    @Test fun zoomKeepsThePointUnderTheFingersAndStaysInside() {
        val zoomed = wide.zoomed(2f, atX = 0.25f, atY = -0.25f)
        assertEquals(300f, zoomed.side, 0.01f)
        assertEquals(wide.centerX + 0.25f * wide.side, zoomed.centerX + 0.25f * zoomed.side, 0.01f)
        assertEquals(wide.centerY - 0.25f * wide.side, zoomed.centerY - 0.25f * zoomed.side, 0.01f)
        assertInside(zoomed)
        assertInside(zoomed.moved(-9f, 9f).zoomed(0.5f))
        assertEquals("Zoomed out again, it's full size", 600f, zoomed.zoomed(0.01f).side, 0f)
    }

    @Test fun zoomEndsWhereItWouldOnlyBlur() {
        assertEquals(600f / PictureCrop.MIN_SIDE, wide.maxZoom, 0.001f)
        assertEquals(PictureCrop.MIN_SIDE, wide.zoomed(100f).side, 0.01f)
        assertEquals(PictureCrop.MAX_ZOOM, PictureCrop(4000, 4000).maxZoom, 0f)
        assertEquals("A tiny photo can't be zoomed", 1f, PictureCrop(64, 64).maxZoom, 0f)
        assertEquals(wide, wide.zoomed(Float.NaN)); assertEquals(wide, wide.zoomed(0f))
    }

    @Test fun decodingKeepsEnoughPixelsButNoMore() {
        assertEquals(1, AndroidPictureCodec.sampleSize(1000, 800))
        assertEquals(2, AndroidPictureCodec.sampleSize(4000, 3000))
        assertEquals("A long strip is still bounded", true, 20_000L / AndroidPictureCodec.sampleSize(20_000, 1500) *
            (1500 / AndroidPictureCodec.sampleSize(20_000, 1500)) <= AndroidPictureCodec.MAX_PIXELS)
    }
}
