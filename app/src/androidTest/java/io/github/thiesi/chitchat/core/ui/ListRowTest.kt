package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A list row on a narrow phone: a long date beside the text, or under it once the text is large. */
class ListRowTest {
    @get:Rule val compose = createComposeRule()

    private fun show(scale: Float) = compose.setContent {
        ChitChatTheme(dark = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                Box(Modifier.width(320.dp)) {
                    ListRow("Garden", AnnotatedString("4 here now"), "Garden", "row", time = "Oct 12, 2025", onClick = {},
                        badges = { Text("12") }) { Box(Modifier.size(48.dp)) }
                }
            }
        }
    }

    private fun wholeOnOneLine(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val result = results.single()
        // Not hasVisualOverflow: it compares the node's width with the whole width on offer (see NavShellPresentationTest).
        assertEquals("$text on one line", 1, result.lineCount); assertFalse("$text whole", result.isLineEllipsized(0))
    }

    private fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()

    @Test fun atLargeTextADateStandsUnderTheNameAndLeavesItWhole() {
        show(2f)
        listOf("Garden", "4 here now", "Oct 12, 2025").forEach(::wholeOnOneLine)
        assertTrue("The date under the line", bounds("Oct 12, 2025").top >= bounds("4 here now").bottom)
    }

    @Test fun atNormalTextItStandsBesideThem() {
        show(1f)
        listOf("Garden", "4 here now", "Oct 12, 2025").forEach(::wholeOnOneLine)
        assertTrue("The date beside the name", bounds("Oct 12, 2025").left >= bounds("Garden").right)
        assertTrue(bounds("Oct 12, 2025").top < bounds("4 here now").top)
    }
}
