package io.github.thiesi.chitchat.feature.picture

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.core.graphics.createBitmap
import io.github.thiesi.chitchat.core.media.AndroidImageDecoding
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The picked photo, upright and small enough to work with. No string form of its content. */
internal class PickedPicture(val width: Int, val height: Int, val bitmap: Bitmap?) { override fun toString() = "PickedPicture" }

internal interface PictureCodec<S> {
    /** Null when the photo can't be read or decoded here. */
    suspend fun open(source: S): PickedPicture?
    /** The chosen square as a new JPEG: pixels only, so no location, camera or other data of the photo goes along. */
    suspend fun render(picture: PickedPicture, crop: PictureCrop): ByteArray?
}

/** Reads the photo once, on this phone. */
internal class AndroidPictureCodec(private val resolver: ContentResolver) : PictureCodec<Uri> {
    override suspend fun open(source: Uri): PickedPicture? = withContext(Dispatchers.IO) {
        try {
            val bytes = resolver.openInputStream(source)?.use { input ->
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val read = input.read(chunk)
                    if (read < 0) break
                    if (out.size() + read > MAX_BYTES) return@withContext null
                    out.write(chunk, 0, read)
                }
                out.toByteArray()
            } ?: return@withContext null
            decode(bytes)
        } catch (_: IOException) { null } catch (_: SecurityException) { null } catch (_: OutOfMemoryError) { null }
        // A provider may fail in its own ways; the photo is simply unusable then.
        catch (_: IllegalArgumentException) { null } catch (_: IllegalStateException) { null }
    }

    override suspend fun render(picture: PickedPicture, crop: PictureCrop): ByteArray? = withContext(Dispatchers.Default) {
        val source = picture.bitmap ?: return@withContext null
        val size = min(OUTPUT_SIDE, crop.side.roundToInt().coerceAtLeast(1))
        try {
            val square = createBitmap(size, size)
            try {
                // JPEG has no transparency: what was see-through becomes white, not black.
                Canvas(square).apply {
                    drawColor(Color.WHITE)
                    val scale = size / crop.side
                    drawBitmap(source, Rect(0, 0, source.width, source.height), RectF(-crop.left * scale, -crop.top * scale,
                        (source.width - crop.left) * scale, (source.height - crop.top) * scale), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                ByteArrayOutputStream().use { out -> if (square.compress(Bitmap.CompressFormat.JPEG, 90, out)) out.toByteArray() else null }
            } finally { square.recycle() }
        } catch (_: OutOfMemoryError) { null }
    }

    internal companion object {
        const val MAX_BYTES = 48 * 1024 * 1024
        /** Four times what the server keeps; well under its 5 MB. */
        const val OUTPUT_SIDE = 1024
        const val MAX_PIXELS = 8L * 1024 * 1024

        /** Halves the photo while its shorter side stays above [OUTPUT_SIDE], and as often as [MAX_PIXELS] needs. */
        fun sampleSize(width: Int, height: Int): Int {
            var sample = 1
            while (min(width, height) / (sample * 2) >= OUTPUT_SIDE ||
                max(1, width / sample).toLong() * max(1, height / sample) > MAX_PIXELS) sample *= 2
            return sample
        }

        fun decode(bytes: ByteArray): PickedPicture? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            val orientation = AndroidImageDecoding.orientation(bytes)
            val upright = if (orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL) decoded
                else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, AndroidImageDecoding.matrix(orientation), true)
            if (upright !== decoded) decoded.recycle()
            return PickedPicture(upright.width, upright.height, upright)
        }
    }
}
