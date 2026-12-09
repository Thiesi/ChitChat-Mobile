package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * TL on #412: at the default font scale, a WarningLine's measured height equals its intrinsic height, for both styles in
 * use (bodyLarge, and bodyMedium as in FileTransfersUi). The glyph's place is clamped to the text's bottom, so centring
 * never grows the line beyond max(text, glyph), the Row's height and WarningLinePolicy's intrinsics.
 */
class WarningLineIntrinsicsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun measuredHeightEqualsIntrinsicHeightForBodyLargeAndBodyMedium() {
        val free = IntArray(2)
        compose.setContent { ChitChatTheme(dark = false) {
            val styles = listOf(MaterialTheme.typography.bodyLarge, MaterialTheme.typography.bodyMedium)
            Column(Modifier.width(320.dp)) {
                styles.forEachIndexed { i, style ->
                    WarningLine(LEAD, BODY, Modifier.onSizeChanged { free[i] = it.height }, style = style)
                    Row(Modifier.width(320.dp).height(IntrinsicSize.Min).testTag("intrinsic_$i")) { WarningLine(LEAD, BODY, style = style) }
                }
            }
        } }
        compose.waitForIdle()
        for ((i, name) in listOf("bodyLarge", "bodyMedium").withIndex()) {
            val intrinsic = compose.onNodeWithTag("intrinsic_$i").fetchSemanticsNode().size.height
            assertTrue("$name is laid out (${free[i]} px)", free[i] > 0)
            assertEquals("$name: measured height equals the intrinsic height", intrinsic, free[i])
        }
    }

    private companion object {
        const val LEAD = "Couldn't save."
        const val BODY = "Try again, or choose another place."
    }
}
