package io.github.thiesi.chitchat.feature.picture

import kotlin.math.max
import kotlin.math.min

/**
 * Which square of a [width] x [height] photo becomes the picture. At [zoom] 1 the square is as large as the photo allows;
 * it never leaves the photo. Moves and focus points are parts of the square's side, so the screen's size doesn't matter.
 */
internal data class PictureCrop(val width: Int, val height: Int, val zoom: Float = 1f,
    val centerX: Float = width / 2f, val centerY: Float = height / 2f) {
    init { require(width > 0 && height > 0) }

    val side: Float get() = min(width, height) / zoom
    val left: Float get() = centerX - side / 2
    val top: Float get() = centerY - side / 2
    val maxZoom: Float get() = max(1f, min(MAX_ZOOM, min(width, height) / MIN_SIDE))
    val changed: Boolean get() = this != PictureCrop(width, height)

    /** The photo follows the finger: moving it right shows more of its left. */
    fun moved(byX: Float, byY: Float): PictureCrop = copy(centerX = centerX - byX * side, centerY = centerY - byY * side).inside()

    /** Zooms by [factor], keeping the point at ([atX], [atY]) from the middle where it is. */
    fun zoomed(factor: Float, atX: Float = 0f, atY: Float = 0f): PictureCrop {
        if (!factor.isFinite() || factor <= 0f) return this
        val next = copy(zoom = (zoom * factor).coerceIn(1f, maxZoom))
        return next.copy(centerX = centerX + atX * (side - next.side), centerY = centerY + atY * (side - next.side)).inside()
    }

    private fun inside() = copy(centerX = centerX.coerceIn(side / 2, width - side / 2), centerY = centerY.coerceIn(side / 2, height - side / 2))

    companion object {
        const val MAX_ZOOM = 8f
        /** Smaller squares than this only blur: the server keeps 256 x 256. */
        const val MIN_SIDE = 128f
        const val STEP = 1.5f
        const val NUDGE = 0.1f
    }
}
