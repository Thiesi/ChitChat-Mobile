package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.google.zxing.WriterException
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import io.github.thiesi.chitchat.core.theme.Lantern

/** A QR code's squares, without its quiet zone. Drawn on this device; the text goes nowhere. */
internal class QrSquares(val size: Int, private val dark: BooleanArray) {
    fun dark(x: Int, y: Int) = dark[y * size + x]
    override fun toString() = "QrSquares($size)"
}

/**
 * [text] as a QR code (medium error correction), or null when it's too long for one or not plain ASCII. Links are ASCII, so
 * the code needs no character set marker, which some scanners don't understand.
 */
internal fun qrSquares(text: String): QrSquares? = if (text.any { it !in ' '..'~' }) null else try {
    val matrix = Encoder.encode(text, ErrorCorrectionLevel.M).matrix
    QrSquares(matrix.width, BooleanArray(matrix.width * matrix.width) { matrix.get(it % matrix.width, it / matrix.width).toInt() == 1 })
} catch (_: WriterException) { null } catch (_: IllegalArgumentException) { null }

/** The quiet zone scanners expect around the code, in squares. */
internal const val QR_QUIET = 4

/** Dark on light in every theme. Whole pixels per square, so no seams show between them; the rest widens the quiet zone. */
@Composable
internal fun QrCode(squares: QrSquares, description: String, side: Dp, modifier: Modifier = Modifier) =
    Canvas(modifier.size(side).background(Lantern.codeTile, Lantern.chip).semantics { contentDescription = description; role = Role.Image }) {
        val step = (size.minDimension / (squares.size + 2 * QR_QUIET)).toInt().coerceAtLeast(1)
        val start = ((size.minDimension - step * squares.size) / 2).toInt()
        for (y in 0 until squares.size) {
            var x = 0
            while (x < squares.size) {
                var end = x
                while (end < squares.size && squares.dark(end, y)) end++
                if (end > x) drawRect(Lantern.codeInk, Offset((start + x * step).toFloat(), (start + y * step).toFloat()),
                    Size(((end - x) * step).toFloat(), step.toFloat()))
                x = end + 1
            }
        }
    }
