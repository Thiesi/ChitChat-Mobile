package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import kotlinx.coroutines.launch

/** A conversation header bounded to [maxHeight] so the composer always stays visible (A-04).
 * When its content overflows, a short fade at the viewport's bottom shows it continues and More,
 * on its own band below the viewport, scrolls one viewport, becoming Back to top at the end. The column keeps its scroll semantics. When it fits, neither
 * appears. Content, status precedence and the bound itself are the caller's.
 */
@Composable
internal fun BoundedHeader(maxHeight: Dp, modifier: Modifier = Modifier, onContentHeight: ((Int) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val overflow = scroll.maxValue > 0
    // Derived, so scrolling recomposes only when the label flips, not on every pixel.
    val atEnd by remember { derivedStateOf { scroll.value >= scroll.maxValue } }
    val colors = ChitChatTheme.colors
    // When it overflows, More is its own 48dp band below the scrolling viewport, inside the same
    // cap, so content never draws under the band or its fade; a control at the viewport's clean
    // edge is ordinary scrolling (F2, P-216). When it fits there is no band, fade or reserve.
    Column(modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("bounded_header")) {
        Box(Modifier.weight(1f, fill = false)) {
            // #364: the content's full height (measured unbounded inside the scroll), reported when it changes, so a caller
            // can know the header's natural height without changing its cap (no restore, nothing drawn twice).
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                .then(if (onContentHeight != null) Modifier.onSizeChanged { onContentHeight(it.height) } else Modifier)
                .padding(horizontal = 16.dp), content = content)
            if (overflow && !atEnd) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, colors.ground))))
        }
        if (overflow) Row(Modifier.fillMaxWidth().height(Lantern.target), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            LanternTextButton(onClick = { scope.launch {
                if (atEnd) scroll.animateScrollTo(0)
                else scroll.animateScrollTo((scroll.value + scroll.viewportSize).coerceAtMost(scroll.maxValue))
            } }, modifier = Modifier.heightIn(min = Lantern.target).testTag("header_more")) {
                Text(stringResource(if (atEnd) R.string.header_back_to_top else R.string.header_more), color = colors.signatureText)
            }
        }
    }
}
