package io.github.thiesi.chitchat.core.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

/**
 * The app's only TextButton: M3's TextButton with [Lantern.wrappingButton] as its default shape, so a label that wraps at
 * 200% is never cut by a full-pill corner (#397, P-78). The parameters match TextButton's; a one-line control that must
 * stay a pill passes its own shape. It is 48dp tall itself: M3 draws 40dp inside the same 48dp of layout space.
 */
@Composable
internal fun LanternTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = Lantern.wrappingButton,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = TextButton(onClick = onClick, modifier = modifier.heightIn(min = Lantern.target), enabled = enabled, shape = shape, colors = colors,
    elevation = elevation, border = border, contentPadding = contentPadding, interactionSource = interactionSource,
    content = content)
