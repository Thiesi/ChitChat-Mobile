package io.github.thiesi.chitchat.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.ByteArrayOutputStream
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test

/** The picked photo's small card picture: a bounded centred square, leased before every allocation. */
class AndroidAttachmentThumbnailsTest {
    private val always: (Long) -> Boolean = { true }

    /** Red, green and blue thirds, left to right. */
    private fun thirds(width: Int, height: Int): ByteString {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        listOf(Color.RED, Color.GREEN, Color.BLUE).forEachIndexed { index, color ->
            canvas.drawRect(index * width / 3f, 0f, (index + 1) * width / 3f, height.toFloat(), Paint().apply { this.color = color })
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().toByteString()
    }

    @Test fun aWidePhotoBecomesItsCentredSquare() {
        val image = AndroidAttachmentThumbnails.create(thirds(1_200, 400), always)!!
        assertEquals(160, image.width); assertEquals(160, image.height)
        assertTrue(image.byteCount in 1..160L * 160 * 4)
        val bitmap = image.bitmap!!
        // 400 of 1,200 px: exactly the green third (the edges may blend by a pixel).
        for (x in listOf(8, 80, 151)) assertEquals("x=$x", Color.GREEN, bitmap.getPixel(x, 80))
    }

    @Test fun aSmallPhotoIsNeverEnlarged() {
        val image = AndroidAttachmentThumbnails.create(thirds(30, 12), always)!!
        assertEquals(12, image.width); assertEquals(12, image.height)
    }

    @Test fun everyAllocationIsApprovedFirstAndARefusalMeansNoPicture() {
        val bytes = thirds(1_200, 400)
        val asked = mutableListOf<Long>()
        assertNotNull(AndroidAttachmentThumbnails.create(bytes) { asked += it; true })
        assertEquals(bytes.size.toLong(), asked.first()) // The flat copy, before anything is decoded.
        for (allowed in asked.indices) {
            var calls = 0
            val image = AndroidAttachmentThumbnails.create(bytes) { ++calls <= allowed }
            assertNull("refused from request ${allowed + 1} of ${asked.size} on", image)
        }
    }

    @Test fun bytesThatAreNoImageHaveNoPicture() {
        assertNull(AndroidAttachmentThumbnails.create("GIF89a".encodeUtf8(), always))
        assertNull(AndroidAttachmentThumbnails.create("not a picture".encodeUtf8(), always))
    }
}
