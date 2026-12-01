package io.github.thiesi.chitchat.core.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Complete Lantern token set; OLED changes only the four dark grounds. */
@Immutable
internal data class LanternPalette(
    val ground: Color, val surface: Color, val raised: Color, val line: Color,
    val fieldLine: Color, val text: Color, val textMuted: Color,
    val signature: Color, val onSignature: Color, val signatureText: Color,
    val outgoing: Color, val onOutgoing: Color, val presence: Color, val presenceWash: Color,
    val steward: Color, val onSteward: Color, val error: Color, val onError: Color,
    val unsureLine: Color, val fallbackOnPrimary: Color, val scrim: Color,
    val inverseSurface: Color, val inverseOnSurface: Color, val inverseAction: Color, val identityHues: List<Color>,
) {
    val boundary get() = fieldLine
    val muted get() = textMuted
    val actionText get() = signatureText
    /** Warning-level glyphs and notices (status ladder); an alias, not a separate token. */
    val warning get() = unsureLine
}

internal typealias ChitChatColors = LanternPalette
internal val RoomTileShape = RoundedCornerShape(33)
internal val PersonShape = CircleShape
internal val BubbleShape = RoundedCornerShape(20.dp)

/** Literal presentation colors and identity shapes live only in this package. */
internal object Lantern {
    val ink = Color(0xFF14111C)
    private val paper = Color(0xFFFBF7F1)
    private val white = Color.White
    private val signature = Color(0xFFF06A3B)
    private val honey = Color(0xFFFFB547)
    private val hues = listOf(0xFFF7A072,0xFFF5C451,0xFFA8D672,0xFF7FD1C1,
        0xFF8DB8F5,0xFFB7A3F5,0xFFF29BC4,0xFFD9B08C).map { Color(it) }
    val light = LanternPalette(
        ground=paper, surface=white, raised=Color(0xFFF3ECE2), line=Color(0xFFE6DCCF),
        fieldLine=Color(0xFF8C8299), text=ink, textMuted=Color(0xFF5E566B),
        signature=signature, onSignature=ink, signatureText=Color(0xFFB5401A),
        outgoing=Color(0xFFFFD9C4), onOutgoing=ink, presence=honey, presenceWash=Color(0xFFFFF0D2),
        steward=Color(0xFF3D52C4), onSteward=white, error=Color(0xFFC4314B), onError=white,
        unsureLine=Color(0xFF8F5B00), fallbackOnPrimary=white, scrim=ink,
        inverseSurface=ink, inverseOnSurface=paper, inverseAction=signature, identityHues=hues,
    )
    val dark = LanternPalette(
        ground=ink, surface=Color(0xFF1C1826), raised=Color(0xFF272233), line=Color(0xFF3A3347),
        fieldLine=Color(0xFF7D7490), text=Color(0xFFF2EDF7), textMuted=Color(0xFFA79FB4),
        signature=signature, onSignature=ink, signatureText=signature,
        outgoing=Color(0xFF8A3A1E), onOutgoing=Color(0xFFF2EDF7), presence=honey, presenceWash=Color(0xFF4A3A1C),
        steward=Color(0xFFA9B6FF), onSteward=ink, error=Color(0xFFFF8A9B), onError=ink,
        unsureLine=honey, fallbackOnPrimary=ink, scrim=Color.Black,
        inverseSurface=paper, inverseOnSurface=ink, inverseAction=Color(0xFFB5401A), identityHues=hues,
    )
    val amoledBlack = dark.copy(ground=Color.Black, surface=Color(0xFF110E17),
        raised=Color(0xFF1F1B29), line=Color(0xFF2E2938))
    val person = PersonShape
    val room = RoomTileShape
    val pill = CircleShape
    /** Composer field corners: min(height / 2, 24dp), so a tall field never turns into a circle (P-216). */
    val field = RoundedCornerShape(24.dp) // Compose clamps each corner to half the shorter side.
    /**
     * Every button whose label can wrap (PrimaryButton, LanternOutlinedButton, LanternTextButton): min(height / 2, 28dp), so
     * it's the full pill at one line (the 52dp primary too, 26dp) and a rounded rectangle when wrapped (#397, P-78).
     *
     * M3 buttons clip their content to this shape, so the corner must not reach the label. With corner radius r and content
     * padding (h, v), the content's corner stays inside the shape while (r - h)² + (r - v)² <= r². At r = 28dp:
     * TextButton's 12dp/8dp gives 16² + 20² = 656 <= 784, Button's 24dp/8dp gives 4² + 20² = 416 <= 784
     * (WrappingButtonGeometryTest). A site with its own smaller padding must check the inequality itself.
     */
    val wrappingButtonCorner = 28.dp
    val wrappingButton = RoundedCornerShape(wrappingButtonCorner)
    /**
     * Container-less text buttons whose label starts flush with the text beside it (zero start content padding): any corner
     * radius reaches such a label once it wraps, so the clip is a rectangle (#397, PL ruling on #411; P-78). Only for
     * buttons without a container or border; the press ripple is rectangular too, which suits an inline link.
     */
    val inlineButton = RectangleShape
    val target = 48.dp
    /** Received image frames and file cards: 14dp inner corners (files-media.md). */
    val frame = RoundedCornerShape(14.dp)
    /** A small label chip over an image, such as the GIF badge. */
    val chip = RoundedCornerShape(6.dp)
    /** Text and scrim for a chip drawn over an image: theme-independent, since the image is (PL, #310 J1). */
    val overlayText = Color.White
    val overlayScrim = Color.Black.copy(alpha = 0.6f)
    val badge = 24.dp
    val gap = 8.dp
    val inset = 12.dp
    val quietEdge = 1.dp
    val selectedEdge = 2.dp
    fun identity(id: Long): Color = hues[identityHueIndex(id)]
}

internal fun identityHueIndex(id: Long): Int = Math.floorMod(id xor (id ushr 32),8L).toInt()
internal fun identityHue(id: Long): Color = Lantern.identity(id)
internal fun lanternPalette(dark: Boolean,pureBlack: Boolean): LanternPalette =
    if (!dark) Lantern.light else if (pureBlack) Lantern.amoledBlack else Lantern.dark
