package io.github.thiesi.chitchat.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The confirming button's label when it deletes something or affects others (modals-restyle.md P-113); dimmed while it's off. */
@Composable
internal fun DestructiveLabel(text: String, enabled: Boolean = true) =
    Text(text, color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
