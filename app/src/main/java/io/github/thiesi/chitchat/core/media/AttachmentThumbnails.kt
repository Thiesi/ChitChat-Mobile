package io.github.thiesi.chitchat.core.media

import android.graphics.Bitmap
import android.graphics.Matrix
import okio.ByteString

/**
 * The small picture on a picked photo's card (files-media). Made on the device from bytes the preparation already holds;
 * it never reopens the provider, sends anything or says anything about consent. [lease] approves the total transient
 * memory before each allocation (M5g3h) and returns false when it doesn't fit. Null shows the image glyph instead: a
 * missing preview never fails the file.
 */
internal fun interface AttachmentThumbnails {
    fun create(bytes: ByteString, lease: (Long) -> Boolean): DecodedImage?

    companion object {
        /** The card's 40dp tile at 4x. */
        const val SIDE_PX = 160
    }
}

/** A centred square of at most [AttachmentThumbnails.SIDE_PX], through the received files' own decoder and its 16 Mpx guard. */
internal object AndroidAttachmentThumbnails : AttachmentThumbnails {
    override fun create(bytes: ByteString, lease: (Long) -> Boolean): DecodedImage? {
        val raw = bytes.size.toLong()
        // The decoder needs one flat array: charge that copy before making it.
        if (!lease(raw)) return null
        return try {
            val decoded = AndroidImageDecoding.decode(bytes.toByteArray(), AttachmentThumbnails.SIDE_PX,
                AttachmentThumbnails.SIDE_PX, orient = true, lease) as? DecodeResult.Decoded ?: return null
            decoded.image.bitmap?.let { square(it, raw, lease) }
        } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
    }

    private fun square(source: Bitmap, raw: Long, lease: (Long) -> Boolean): DecodedImage? {
        val side = minOf(source.width, source.height)
        val out = minOf(side, AttachmentThumbnails.SIDE_PX)
        if (!lease(raw + source.allocationByteCount + out.toLong() * out * 4)) { source.recycle(); return null }
        val scale = out.toFloat() / side
        val result = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side,
            Matrix().apply { setScale(scale, scale) }, true)
        if (result !== source) source.recycle()
        return DecodedImage(result, result.width, result.height, result.allocationByteCount.toLong())
    }
}

/** The bytes a preview may be made of: only what the photo rules recognized as an image, never another file. */
internal fun AttachmentPreparation.previewBytes(): ByteString? = when (this) {
    is AttachmentPreparation.Ready -> payload.bytes.takeIf { privacy != AttachmentPhotoPrivacy.NON_PHOTO }
    is AttachmentPreparation.NeedsChoice -> original.bytes
}
