package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.BubbleShape
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import kotlinx.coroutines.delay

/*
 * What stands where a conversation or a list will be while it loads for the first time (P-34). Nothing moves, and after two
 * seconds a line says that it's still loading. Only a first load shows these: a refresh keeps what's on screen. The one
 * timer lives in the composition and requests nothing.
 */

/** A conversation's first load. */
@Composable
internal fun LoadingBubbles(modifier: Modifier = Modifier) = Loading("loading_bubbles", modifier) {
    val fill = ChitChatTheme.colors.raised
    for ((width, height) in listOf(0.62f to 48.dp, 0.44f to 68.dp)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.size(32.dp).background(fill, Lantern.person))
        Box(Modifier.padding(start = (TRANSCRIPT_GUTTER_DP - 32).dp).fillMaxWidth(width).height(height).background(fill, BubbleShape))
    }
    Box(Modifier.align(Alignment.End).fillMaxWidth(0.5f).height(48.dp).background(fill, BubbleShape))
}

/** A list's first load: a room's tile or a person's circle, a name and the line under it. */
@Composable
internal fun LoadingRows(identity: Shape, modifier: Modifier = Modifier) = Loading("loading_rows", modifier) {
    val fill = ChitChatTheme.colors.raised
    for (width in listOf(0.5f, 0.7f, 0.4f)) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(fill, identity))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(width).height(14.dp).background(fill, MaterialTheme.shapes.extraSmall))
            Box(Modifier.fillMaxWidth(0.85f).height(12.dp).background(fill, MaterialTheme.shapes.extraSmall))
        }
    }
}

@Composable
private fun Loading(tag: String, modifier: Modifier, shapes: @Composable ColumnScope.() -> Unit) {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(STILL_LOADING_MILLIS); long = true }
    val spoken = stringResource(if (long) R.string.still_loading else R.string.loading)
    Column(modifier.fillMaxWidth().testTag(tag).clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        shapes()
        if (long) Text(spoken, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
            color = ChitChatTheme.colors.textMuted)
    }
}

private const val STILL_LOADING_MILLIS = 2_000L
