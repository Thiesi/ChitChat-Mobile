package io.github.thiesi.chitchat.app

import io.github.thiesi.chitchat.core.ui.ConversationBarTitle
import io.github.thiesi.chitchat.core.ui.ConversationBar
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import kotlin.math.ceil

/**
 * How far a wrapped [BarTitle] grows its bar below the 64dp minimum, in pixels (#459, P-222). A plain holder, never
 * snapshot state: [BarTitle] writes it while it's measured and [onBarFirstLine] reads it only while placing, so it
 * causes no recomposition and no second layout pass.
 */
internal class BarTitleExtra {
    var px = 0
}

/**
 * Keeps a bar slot (the back icon, an action) centred on the title's first line rather than on the whole bar
 * (#459, the PL's condition): a wrapped title doesn't move them.
 *
 * Material 1.4.0's TopAppBarMeasurePolicy centres every slot on the bar's height, which is max(64dp, the title's
 * height), and it measures the title before it places any slot. So [BarTitleExtra.px] is current when this placement
 * lambda reads it. And any change in the title's extra height changes the bar's height, hence the slot's position,
 * which places the slot again and reruns this lambda. A Material upgrade that changes that order fails
 * TopBarContractTest's first-line check instead of moving the controls silently.
 */
internal fun Modifier.onBarFirstLine(extra: BarTitleExtra) = offset { IntOffset(0, -extra.px / 2) }

/**
 * The app's top bar: Material's TopAppBar with a [BarTitle] whose back icon and actions stay on the title's first line
 * (#459). [navigationIcon] and [actions] get the modifier that does that; apply it to each control. The measure-order
 * dependency this relies on is described at [onBarFirstLine].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitledTopBar(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    navigationIcon: @Composable (Modifier) -> Unit = {},
    actions: @Composable RowScope.(Modifier) -> Unit = {},
) {
    val extra = remember { BarTitleExtra() }
    TopAppBar(title = { BarTitle(title, large, extra) }, modifier,
        navigationIcon = { navigationIcon(Modifier.onBarFirstLine(extra)) },
        actions = { actions(Modifier.onBarFirstLine(extra)) })
}

/**
 * Top-bar titles (A-04, P-222). The wordmark is a logotype: one line at the display face's 1.0 size, independent of
 * the font scale. Every other title keeps its role style and follows the font scale: one line when it fits, otherwise
 * at most two lines broken at word boundaries (LineBreak.Heading, no hyphenation), never ellipsized or set smaller.
 * Its full text is the heading in semantics.
 *
 * It's padded to the bar's 64dp minimum around its first line, so a one-line title sits exactly where Material
 * centres it, and a wrapped one keeps its first line there while the bar grows by the further lines. With [extra],
 * that growth is recorded for [onBarFirstLine] (see there for the Material 1.4.0 measure order this relies on).
 */
@Composable
internal fun BarTitle(@StringRes title: Int, large: Boolean = false, extra: BarTitleExtra? = null) {
    val text = stringResource(title)
    if (title == R.string.app_name) {
        val size = with(LocalDensity.current) { 22.dp.toSp() }
        Text(text, Modifier.layout { measurable, constraints ->
                // One line, never taller than the bar: no growth to record.
                val placeable = measurable.measure(constraints)
                extra?.px = 0
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }.testTag("bar_wordmark").semantics { heading(); contentDescription = text },
            style = MaterialTheme.typography.titleLarge.copy(fontSize = size, lineHeight = size * 1.27f),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
    } else {
        val result = remember { arrayOfNulls<TextLayoutResult>(1) } // Plain, like [BarTitleExtra].
        val style = if (large) MaterialTheme.typography.headlineSmall else LocalTextStyle.current
        Text(text, Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val firstLine = result[0]?.let { ceil(it.getLineBottom(0)).toInt() } ?: placeable.height
                val bar = TopAppBarDefaults.TopAppBarExpandedHeight.roundToPx()
                val room = (bar - firstLine).coerceAtLeast(0)
                val height = placeable.height + room
                extra?.px = (height - bar).coerceAtLeast(0)
                layout(placeable.width, height) { placeable.place(0, room / 2) }
            }.testTag("bar_title").semantics { heading() },
            maxLines = 2, overflow = TextOverflow.Clip, onTextLayout = { result[0] = it },
            style = style.copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.None))
    }
}

/** The Rooms and Direct roots' bar action: visible label "Search", accessible name "Search messages" (#459, label in name). */
@Composable
internal fun BarSearchAction(modifier: Modifier, onClick: () -> Unit) {
    val name = stringResource(R.string.message_search_title)
    LanternTextButton(onClick = onClick, modifier = modifier.testTag("message_search_open").semantics { contentDescription = name }) {
        Text(stringResource(R.string.message_search_action))
    }
}

/** Settings, on the signed-out home bar beside the wordmark. */
@Composable
internal fun BarSettingsAction(modifier: Modifier, onClick: () -> Unit) {
    LanternTextButton(onClick = onClick, modifier = modifier) { Text(stringResource(R.string.settings)) }
}

/**
 * The shell's top bar for [route] (#459): its title ([barTitleFor]), its icon Back ([barHasBack], P-76) and, when
 * given, the Search and Settings actions, or a loaded [conversation]'s own title. TopBarContractTest renders this same composable for every route.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShellTopBar(route: String?, tabRoot: Boolean, search: (() -> Unit)?, settings: (() -> Unit)?,
    conversation: ConversationBar? = null, onBack: () -> Unit) {
    // A loaded conversation names itself. The bar grows with it, and Back is centred beside the whole title.
    if (conversation != null) {
        TopAppBar(title = { ConversationBarTitle(conversation) },
            navigationIcon = { if (barHasBack(route, tabRoot)) NavBackButton(Modifier, onBack) })
        return
    }
    // Find your people is the P-76 exception (O2b): its single exit is Start chatting; system Back does the same.
    TitledTopBar(barTitleFor(route, tabRoot), large = tabRoot,
        navigationIcon = { firstLine -> if (barHasBack(route, tabRoot)) NavBackButton(firstLine, onBack) },
        actions = { firstLine ->
            search?.let { BarSearchAction(firstLine, it) }
            settings?.let { BarSettingsAction(firstLine, it) }
        })
}
