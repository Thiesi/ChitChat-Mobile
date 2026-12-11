package io.github.thiesi.chitchat.feature.targets

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R

/**
 * The quoted message inside a bubble: its author, then up to three lines. Untrusted plain text, never HTML or
 * identity-by-username. No content enters saved state. A tap opens the original; with no [onOpen] it's only text.
 */
@Composable
internal fun ReplyPreview(author: String?, text: String, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    val spoken = if (author != null) stringResource(R.string.conversation_reply, author, text) else text
    val shown = buildAnnotatedString {
        if (author != null) { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(author) }; append("\n") }
        append(text)
    }
    val open = stringResource(R.string.message_target_open_quote)
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Box(modifier.then(if (onOpen != null) Modifier.heightIn(min = 48.dp)
            .clickable(onClickLabel = open, role = Role.Button, onClick = onOpen) else Modifier.semantics(mergeDescendants = true) { })
            .padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
            Text(shown, Modifier.semantics { contentDescription = spoken }, style = MaterialTheme.typography.bodySmall,
                fontStyle = if (author == null) FontStyle.Italic else null, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun RequestedMessageMarker(id: Long) {
    Text(stringResource(R.string.message_target_marker), Modifier.testTag("requested_message:$id")
        .semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
}
