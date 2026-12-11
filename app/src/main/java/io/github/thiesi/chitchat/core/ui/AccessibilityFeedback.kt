package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.LanternTextButton

/**
 * P-221: "Accessibility feedback" for a validated https or mailto [url]; nothing when null (presence gating).
 * Opening is an explicit choice that names the destination; nothing from the session is added. [row] is the You tab's list
 * form; the forms' footer is a text button.
 */
@Composable
internal fun AccessibilityFeedbackLink(url: String?, modifier: Modifier = Modifier, row: Boolean = false) {
    if (url == null) return
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (row) OpenRow(stringResource(R.string.a11y_feedback), "a11y_feedback", modifier, external = true) { choosing = true }
    else LanternTextButton(onClick = { choosing = true }, modifier = modifier.heightIn(min = 48.dp).testTag("a11y_feedback")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // The label may wrap; the icon always keeps its 24dp (J1 on PR258: without weight it collapsed at 200%).
            Text(stringResource(R.string.a11y_feedback), Modifier.weight(1f, fill = false))
            Icon(painterResource(R.drawable.ic_open_external), contentDescription = null, Modifier.testTag("a11y_feedback_icon"))
        }
    }
    if (choosing) AccessibilityFeedbackChoice(url) { choosing = false }
}

@Composable
private fun AccessibilityFeedbackChoice(url: String, onDismiss: () -> Unit) =
    ExternalLinkChoice(url, stringResource(R.string.a11y_feedback), "a11y_feedback", onDismiss) // Validated https or mailto.
