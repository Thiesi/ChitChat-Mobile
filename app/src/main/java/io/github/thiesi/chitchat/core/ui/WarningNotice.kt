package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import kotlin.math.roundToInt
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme

/**
 * The fixed 20dp honey `warning` glyph. Decorative: the text beside it carries the meaning. [WarningLine] places it on the
 * laid-out first line (#389).
 */
@Composable
internal fun WarningGlyph() {
    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, Modifier.size(20.dp), tint = ChitChatTheme.colors.warning)
}

/**
 * The capitals' height as a fraction of the font size: Roboto's OS/2 sCapHeight, 1456 of 2048 units per em. The body
 * styles use the system default font (lanternTypography replaces only display, headline and titleLarge), Roboto on CI's
 * emulators; an OEM font on a real phone may differ, so the captures' offset table proves the centring on CI's fonts only.
 */
private const val CAP_HEIGHT_RATIO = 1456f / 2048f

/**
 * The warning triangle's ink centre as a fraction of the glyph's height: in ic_warning's 24-unit viewport the stroked
 * triangle (apex 3.8, base 19.5, 1.8 stroke with round joins) spans 2.9..20.4, so its ink centre is 11.65.
 */
private const val GLYPH_INK_CENTRE = 11.65f / 24f

/**
 * #384: where a [WarningNotice]'s text starts below the notice's top: the column's vertical padding (8dp) and the line's
 * (4dp). Measured by the proof diagnostic (textOffsetInNotice 12 px at density 1, equal to the window cross-check).
 */
internal val WarningNoticeTextTop: Dp = 12.dp

/**
 * #384 (TL, PL): the lead an in-form notice published as its held keep, in px (the same value the FormDialog spec reads).
 * Test-observable only, for the held-lead guard: a custom key, not mapped to AccessibilityNodeInfo, so accessibility
 * services never see it; nothing in production reads it. Set only while a lead is published (never a placeholder).
 */
internal val HeldLead = androidx.compose.ui.semantics.SemanticsPropertyKey<Float>("HeldLead")

/**
 * The glyph and a bold lead followed by its body, merged for TalkBack. The glyph's ink centre sits on the centre of the
 * first line's capitals, read from the laid-out text in the same measure (#389, PL spec issuecomment-7300034237): the
 * text's FirstBaseline alignment line (its layout's first baseline) minus half the capitals' height. FirstBaseline is set
 * on every measure, so nothing is captured or held between passes (TL, #412). No state and no second pass, so the first
 * drawn frame already has the glyph where it settles. [onTextLayout] still reaches the caller. Intrinsic sizes match the
 * Row it replaced (see [WarningLinePolicy]).
 */
@Composable
internal fun WarningLine(lead: String, body: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: androidx.compose.ui.graphics.Color = ChitChatTheme.colors.text, gap: Dp = 8.dp,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}) {
    Layout(content = {
        WarningGlyph()
        Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(lead) }; if (body.isNotEmpty()) { append(" "); append(body) } },
            style = style, color = color, onTextLayout = onTextLayout)
    }, modifier.semantics(mergeDescendants = true) {}, remember(gap, style) { WarningLinePolicy(gap, style) })
}

/**
 * [WarningLine]'s measure: as the Row it replaced, the glyph at its own size, then the text in the width left after the
 * gap; the glyph's place comes from the text's FirstBaseline (#389). Its intrinsic sizes are the Row's too, written out
 * rather than left to Compose's defaults: the line's height is the taller of the glyph and the text at the width left,
 * its width the glyph, the gap and the text (TL, #412; an IntrinsicSize parent keeps the whole line and glyph).
 */
private class WarningLinePolicy(private val gap: Dp, private val style: TextStyle) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gapPx = gap.roundToPx()
        val glyph = measurables[0].measure(Constraints())
        val textWidth = if (constraints.hasBoundedWidth) (constraints.maxWidth - glyph.width - gapPx).coerceAtLeast(0) else Constraints.Infinity
        val text = measurables[1].measure(Constraints(maxWidth = textWidth, maxHeight = constraints.maxHeight))
        val baseline = text[FirstBaseline]
        val centred = if (baseline == AlignmentLine.Unspecified || style.fontSize.isUnspecified) 0
            else (baseline - style.fontSize.toPx() * CAP_HEIGHT_RATIO / 2 - glyph.height * GLYPH_INK_CENTRE).roundToInt().coerceAtLeast(0)
        // Never below the text's bottom (PL/TL, #412): the height stays max(text, glyph), as the Row's and the intrinsics.
        // The clamp costs at most the rounding pixel.
        val glyphY = minOf(centred, maxOf(0, text.height - glyph.height))
        val width = (glyph.width + gapPx + text.width).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = maxOf(text.height, glyphY + glyph.height).coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(width, height) {
            glyph.placeRelative(0, glyphY)
            text.placeRelative(glyph.width + gapPx, 0)
        }
    }

    private fun IntrinsicMeasureScope.height(measurables: List<IntrinsicMeasurable>, width: Int,
        of: (IntrinsicMeasurable, Int) -> Int): Int {
        val glyphWidth = measurables[0].maxIntrinsicWidth(Constraints.Infinity)
        val textWidth = if (width == Constraints.Infinity) Constraints.Infinity else (width - glyphWidth - gap.roundToPx()).coerceAtLeast(0)
        return maxOf(of(measurables[0], Constraints.Infinity), of(measurables[1], textWidth))
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        height(measurables, width) { m, w -> m.minIntrinsicHeight(w) }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        height(measurables, width) { m, w -> m.maxIntrinsicHeight(w) }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables[0].minIntrinsicWidth(height) + gap.roundToPx() + measurables[1].minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables[0].maxIntrinsicWidth(height) + gap.roundToPx() + measurables[1].maxIntrinsicWidth(height)
}

/**
 * A level-2 block (status-presentation ladder): `presenceWash`, the warning line, and its text actions right-aligned,
 * wrapping at large text. Announced politely once when it appears.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WarningNotice(lead: String, body: String, modifier: Modifier = Modifier,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}, actions: @Composable () -> Unit = {}) {
    // #384: the line's text sits WarningNoticeTextTop below the notice's top (the column's 8dp and the line's 4dp below).
    Column(modifier.fillMaxWidth().background(ChitChatTheme.colors.presenceWash).padding(horizontal = 16.dp, vertical = 8.dp)) {
        WarningLine(lead, body, Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            onTextLayout = onTextLayout)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
    }
}
