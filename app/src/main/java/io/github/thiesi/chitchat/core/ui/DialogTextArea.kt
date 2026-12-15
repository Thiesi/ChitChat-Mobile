package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.core.theme.ChitChatTheme

/**
 * A longer text in a [FormDialog], three lines tall at first. Its label stands above it as a text of its own.
 *
 * #369 (TL, PL): the MessageInput pattern, a BasicTextField with M3's outlined decoration, exactly what OutlinedTextField
 * composes with these parameters (same colours, text style, cursor, minimum size, container and keyboard defaults), so the
 * field looks and behaves as that one. What it adds is onTextLayout: the field publishes its caret's line to the form
 * dialog from its own selection and layout, so the dialog can keep that line in view after any change, including text an
 * accessibility service sets through semantics (which doesn't bring the caret into view by itself).
 */
@Composable
internal fun DialogTextArea(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, enabled: Boolean, tag: String,
    modifier: Modifier = Modifier) {
    val caret = LocalFormDialogCaret.current
    // #391: the field's whole node, for SHOW_ON_SCREEN's label rule.
    DisposableEffect(caret) { onDispose { caret?.publishShowField(null) } }
    val interaction = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    val focused by interaction.collectIsFocusedAsState()
    val style = LocalTextStyle.current
    val textColor = style.color.takeOrElse {
        when { !enabled -> colors.disabledTextColor; focused -> colors.focusedTextColor; else -> colors.unfocusedTextColor }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textArea by remember { mutableStateOf<LayoutCoordinates?>(null) }
    LaunchedEffect(layout, value.selection, textArea) {
        val result = layout ?: return@LaunchedEffect
        val area = textArea ?: return@LaunchedEffect
        val end = value.selection.end.coerceIn(0, result.layoutInput.text.length)
        // A2: whether the caret is on the last line, by line index (an empty field is on its last line).
        caret?.publish(area, result.getCursorRect(end), lastLine = result.getLineForOffset(end) == result.lineCount - 1)
    }
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        BasicTextField(value, onValueChange,
            modifier = Modifier.onGloballyPositioned { caret?.publishShowField(it) }.fillMaxWidth().heightIn(min = 48.dp)
                .then(modifier).testTag(tag)
                .defaultMinSize(minWidth = OutlinedTextFieldDefaults.MinWidth, minHeight = OutlinedTextFieldDefaults.MinHeight),
            enabled = enabled, textStyle = style.merge(TextStyle(color = textColor)),
            cursorBrush = SolidColor(colors.cursorColor), interactionSource = interaction,
            minLines = 3, onTextLayout = { layout = it },
            decorationBox = { inner ->
                OutlinedTextFieldDefaults.DecorationBox(value = value.text,
                    innerTextField = {
                        // Transparent to layout (the child keeps its constraints); only reports where the text area is.
                        Box(Modifier.onGloballyPositioned { textArea = it }, propagateMinConstraints = true) { inner() }
                    },
                    enabled = enabled, singleLine = false, visualTransformation = VisualTransformation.None,
                    interactionSource = interaction, colors = colors,
                    container = {
                        OutlinedTextFieldDefaults.Container(enabled = enabled, isError = false,
                            interactionSource = interaction, colors = colors, shape = OutlinedTextFieldDefaults.shape)
                    })
            })
    }
}

/**
 * [within] ("0 / 1000"), or [over] ("Too long: 1012 / 1000") in error (words and colour, PL). Brought into view when it
 * changes state with the keyboard up (TL). TalkBack hears it only at the crossing: a live node whose text changes only then.
 */
@Composable
internal fun DialogTextCounter(within: String, over: String, tooLong: Boolean, tag: String) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(tooLong) { if (tooLong) requester.bringIntoView() }
    val visible = if (tooLong) over else within
    // A2 (PL): the counter is the field's trailing line, kept in view with the caret's line while the caret is on the
    // last line; it unpublishes when it leaves composition.
    val caret = LocalFormDialogCaret.current
    DisposableEffect(caret) { onDispose { caret?.publishTrailing(null) } }
    Text(visible, style = MaterialTheme.typography.bodySmall,
        color = if (tooLong) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(requester).onGloballyPositioned { caret?.publishTrailing(it) }
            .testTag(tag))
    val crossing = remember(tooLong) { if (tooLong) visible else "" }
    if (tooLong) Text("", modifier = Modifier.semantics {
        contentDescription = crossing; liveRegion = LiveRegionMode.Polite; testTag = "${tag}_crossing"
    })
}
