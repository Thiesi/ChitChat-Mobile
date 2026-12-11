package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme

/**
 * A row that opens something: a title and, when there's something to say, a muted line. [external] adds the icon for what
 * opens outside the app; the label may wrap, the icon always keeps its 24dp.
 */
@Composable
internal fun OpenRow(title: String, tag: String, modifier: Modifier = Modifier, supporting: String? = null, external: Boolean = false,
    onOpen: () -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).padding(vertical = 8.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            supporting?.let { Text(it, color = ChitChatTheme.colors.textMuted) }
        }
        if (external) Icon(painterResource(R.drawable.ic_open_external), contentDescription = null, Modifier.testTag("${tag}_icon"),
            tint = ChitChatTheme.colors.textMuted)
    }
}
