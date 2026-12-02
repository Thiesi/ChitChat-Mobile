package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** #391's field shapes: the report form's separate label, and outlined fields with a wrapped or a one-line floating label. */
internal enum class ShowField { SEPARATE, WRAPPED_FLOATING, ONE_LINE_FLOATING }

/** The report form's question (titleSmall above the field), also the wrapped floating label at 200%. */
internal const val ShowLongLabel = "Anything else moderators should know? (optional)"

/** Step-up's one-line floating label. */
internal const val ShowOneLineLabel = "Current password"

/**
 * #391: a form dialog with one field for SHOW_ON_SCREEN and scroll-to. The body is a lead block, the field with its label
 * (published to the dialog as the product fields publish theirs), then a tail block. The test sets the heights in px from
 * the measured viewport; null keeps a default. The defaults are tall, so the body overflows and the viewport is the space
 * the layout leaves it, whatever the field's height. [oneColumn] puts a block taller than any window in the buttons slot,
 * so FormDialog lays out as one column without a keyboard. [lineHeight] reports bodySmall's line height in px (an
 * outlined field's minimized label line and its top padding's twice).
 */
@Composable
internal fun ShowOnScreenDialog(field: ShowField, oneColumn: Boolean, lead: () -> Int?, fieldHeight: () -> Int?,
    tail: () -> Int?,
    labelMeasure: (androidx.compose.ui.text.TextMeasurer, androidx.compose.ui.text.TextStyle) -> Unit = { _, _ -> },
    lineHeight: (Float) -> Unit = {}) {
    val density = LocalDensity.current
    // #415: the measurer and style FormDialog uses for a floating label's height, for the H assert.
    val labelMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.bodySmall
    androidx.compose.runtime.SideEffect { labelMeasure(labelMeasurer, labelStyle) }
    fun height(px: Int?, default: Dp): Dp = px?.let { with(density) { it.toDp() } } ?: default
    lineHeight(with(density) { MaterialTheme.typography.bodySmall.lineHeight.toPx() })
    FormDialog(onDismissRequest = {}, title = { Text("Show on screen") }, modifier = Modifier.testTag("sos_dialog"),
        confirmButton = {
            if (oneColumn) Box(Modifier.size(120.dp, 4000.dp).testTag("sos_tall_buttons")) else Text("Done", Modifier.testTag("sos_done"))
        }) {
        val caret = LocalFormDialogCaret.current
        DisposableEffect(caret) { onDispose { caret?.publishLabel(null); caret?.publishShowField(null); caret?.publishFloatingLabel(null)
            caret?.publishFloatingLabelText(null) } }
        Box(Modifier.fillMaxWidth().height(height(lead(), 16.dp)).testTag("sos_lead"))
        when (field) {
            ShowField.SEPARATE -> {
                Text(ShowLongLabel, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.testTag("sos_label").onGloballyPositioned { caret?.publishLabel(it) })
                Spacer(Modifier.height(8.dp))
                BasicTextField("Posted the same link", {}, Modifier.onGloballyPositioned { caret?.publishShowField(it) }
                    .fillMaxWidth().height(height(fieldHeight(), 2000.dp)).testTag("sos_field"))
            }
            ShowField.WRAPPED_FLOATING, ShowField.ONE_LINE_FLOATING -> {
                val wrapped = field == ShowField.WRAPPED_FLOATING
                // #415: the label's text, as StepUp publishes it.
                androidx.compose.runtime.SideEffect { caret?.publishFloatingLabelText(if (wrapped) ShowLongLabel else ShowOneLineLabel) }
                // Filled, so the label is minimized on the outline, as a focused or typed-in field's is.
                OutlinedTextField(if (wrapped) "Posted the same link" else "secret", {},
                    Modifier.onGloballyPositioned { caret?.publishShowField(it) }.fillMaxWidth().testTag("sos_field"),
                    singleLine = !wrapped,
                    label = { Text(if (wrapped) ShowLongLabel else ShowOneLineLabel, Modifier.testTag("sos_floating_label")
                        .onGloballyPositioned { caret?.publishFloatingLabel(it) }) })
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(height(tail(), 2000.dp)).testTag("sos_tail"))
    }
}
