package io.github.thiesi.chitchat.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import kotlinx.coroutines.launch

/**
 * The app's one kind of bottom sheet (modals-restyle.md): pick one of several things about one subject. It opens fully,
 * scrolls inside when it's tall, and closes with its Close button, Back, a swipe down or a tap outside. Presentation
 * only: the caller keeps every guard and passes the dismissal bound to its own original request.
 *
 * [busy] refuses every way of closing. A dismissal the caller refuses on its own brings the sheet back, so a hidden sheet
 * never covers the screen. Sheets never hold a text field; those stay form dialogs. [subtitleLines] clamps an excerpt;
 * facts such as a role and a date pass Int.MAX_VALUE, so they wrap and are never cut off.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceSheet(title: String, tag: String, onDismiss: () -> Unit, modifier: Modifier = Modifier, busy: Boolean = false,
    /** One quiet line under the title: what the sheet is about. */
    subtitle: String? = null, subtitleLines: Int = 2, titleTag: String? = null, closeTag: String = "sheet_close",
    /** A view inside the sheet, such as the people who reacted: the button then goes back instead of closing. */
    onBack: (() -> Unit)? = null, backLabel: String? = null,
    /** The subject's picture or tile, before the title. */
    leading: (@Composable () -> Unit)? = null,
    /** False for content that scrolls itself (a lazy list). */
    scrolls: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val colors = ChitChatTheme.colors
    val held by rememberUpdatedState(busy)
    val dismiss by rememberUpdatedState(onDismiss)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !held })
    val scope = rememberCoroutineScope()
    val tallest = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * SHEET_SHARE - SheetHandle
    val edge = colors.line.takeIf { colors === Lantern.amoledBlack } // Black on black: an edge instead of a shadow.
    ModalBottomSheet(onDismissRequest = {
            if (!held) dismiss()
            // Still here after two frames: the caller kept it, so it must be seen.
            scope.launch { repeat(2) { withFrameNanos { } }; sheet.show() }
        }, sheetState = sheet, sheetGesturesEnabled = !busy, shape = Lantern.sheet, containerColor = colors.surface,
        contentColor = colors.text, tonalElevation = 0.dp, scrimColor = BottomSheetDefaults.ScrimColor,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.fieldLine) },
        contentWindowInsets = { WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) }) {
        Column(modifier.fillMaxWidth().then(if (edge == null) Modifier else Modifier.drawBehind {
            val radius = Lantern.sheetCorner.toPx(); val width = Lantern.quietEdge.toPx(); val up = -SheetHandle.toPx() + width / 2
            val arc = Size(2 * radius, 2 * radius); val stroke = Stroke(width)
            drawArc(edge, 180f, 90f, false, Offset(width / 2, up), arc, style = stroke)
            drawLine(edge, Offset(radius, up), Offset(size.width - radius, up), width)
            drawArc(edge, 270f, 90f, false, Offset(size.width - 2 * radius - width / 2, up), arc, style = stroke)
        }).heightIn(max = tallest.coerceAtLeast(SheetHandle)).testTag(tag)) {
            Row(Modifier.fillMaxWidth().padding(start = SheetEdge, end = 12.dp), verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                leading?.invoke()
                Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, (if (titleTag == null) Modifier else Modifier.testTag(titleTag)).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted,
                        maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { if (onBack != null) onBack() else dismiss() }, enabled = !busy, modifier = Modifier.testTag(closeTag)) {
                    Icon(painterResource(if (onBack != null) R.drawable.ic_back else R.drawable.ic_close),
                        contentDescription = if (onBack != null && backLabel != null) backLabel else stringResource(R.string.rooms_close))
                }
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth()
                .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(bottom = 12.dp), content = content)
        }
    }
}

/**
 * One choice in a [ChoiceSheet]: an icon, then what it does in words. [destructive] uses the error color. A row that asks
 * again before anything happens ends its label with "…".
 */
@Composable
internal fun SheetRow(@DrawableRes icon: Int, label: String, onClick: () -> Unit, tag: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, destructive: Boolean = false, iconTint: Color? = null) {
    val colors = ChitChatTheme.colors
    Row(modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = SheetEdge, vertical = 8.dp).alpha(if (enabled) 1f else 0.38f),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        val tint: Color = if (destructive) colors.error else iconTint ?: colors.textMuted
        Icon(painterResource(icon), contentDescription = null, Modifier.size(24.dp), tint = tint)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = if (destructive) colors.error else colors.text)
    }
}

/** A line of explanation between a sheet's rows. */
@Composable
internal fun SheetNote(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Text(text, modifier.padding(horizontal = SheetEdge, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium,
        color = if (error) ChitChatTheme.colors.error else ChitChatTheme.colors.textMuted)
}

/** A sheet's side margin, for content that isn't a [SheetRow]. */
internal val SheetEdge = 24.dp

/** Material's drag handle: 4dp between 22dp margins. The header starts right below it. */
private val SheetHandle = 48.dp

/** A tall sheet stops short of the top, so it still reads as a sheet (modals-restyle.md). */
private const val SHEET_SHARE = 0.9f
