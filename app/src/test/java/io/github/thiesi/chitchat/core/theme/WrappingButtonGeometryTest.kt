package io.github.thiesi.chitchat.core.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #397 (PL spec issuecomment-7296278061, J5): the capped wrapping corner never reaches a wrapped label. A content corner
 * at padding (h, v) stays inside a corner of radius r while (r - h)² + (r - v)² <= r². A token or padding change that
 * would reintroduce the clip fails here.
 */
class WrappingButtonGeometryTest {
    private val r = Lantern.wrappingButtonCorner

    private fun clear(padding: PaddingValues): Boolean {
        val corners = listOf(
            padding.calculateLeftPadding(LayoutDirection.Ltr) to padding.calculateTopPadding(),
            padding.calculateRightPadding(LayoutDirection.Ltr) to padding.calculateTopPadding(),
            padding.calculateLeftPadding(LayoutDirection.Ltr) to padding.calculateBottomPadding(),
            padding.calculateRightPadding(LayoutDirection.Ltr) to padding.calculateBottomPadding(),
        )
        return corners.all { (h, v) -> inside(h, v) }
    }

    private fun inside(h: Dp, v: Dp): Boolean {
        val dh = (r - h).value.coerceAtLeast(0f); val dv = (r - v).value.coerceAtLeast(0f)
        return dh * dh + dv * dv <= r.value * r.value
    }

    @Test fun theTokenIsTwentyEightDpSoEveryOneLineButtonStaysAFullPill() {
        assertEquals(28.dp, r)
        // The 52dp primary and the 48dp target are pills at one line: half their height is at most the corner.
        assertTrue(52.dp / 2 <= r && Lantern.target / 2 <= r)
    }

    @Test fun textButtonsDefaultPaddingKeepsAWrappedLabelInsideTheCorner() {
        // 12dp/8dp: 16² + 20² = 656 <= 784.
        assertTrue(clear(ButtonDefaults.TextButtonContentPadding))
    }

    @Test fun filledAndOutlinedButtonsDefaultPaddingKeepsAWrappedLabelInsideTheCorner() {
        // 24dp/8dp: 4² + 20² = 416 <= 784. OutlinedButton uses the same ButtonDefaults.ContentPadding.
        assertTrue(clear(ButtonDefaults.ContentPadding))
    }

    @Test fun zeroStartPaddingButtonsClipToARectangle() {
        // No radius clears a wrapped label that starts at 0dp, so those two sites take inlineButton (PL ruling on #411).
        assertTrue(!inside(0.dp, 0.dp) && Lantern.inlineButton == androidx.compose.ui.graphics.RectangleShape)
    }

    @Test fun theInequalityCatchesAPaddingThatWouldClip() {
        // PushDialogs' start 0 / top 0 and PushPhoneCard's start 0 / top 8 fail it, which is why those sites are checked one by one.
        assertTrue(!inside(0.dp, 0.dp) && !inside(0.dp, 8.dp))
        assertTrue(inside(12.dp, 8.dp) && inside(24.dp, 8.dp))
    }
}
