package io.github.thiesi.chitchat.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.ExternalLinkChoice

/**
 * The app's own privacy policy (P-174, O3b2's "left out" note; TL, PL 2026-11-24): a fixed page, never a server value.
 * It opens only through the explicit [ExternalLinkChoice] naming its host, like the legal notice. The label is always
 * "The app's privacy policy" (never "ChitChat's": an installation can be called ChitChat), "Privacy policy" on Welcome.
 */
internal const val APP_PRIVACY_URL = "https://ChitChat.NetWorkXXIII.de/app/privacy"

/**
 * The app maker's legal notice (owner, 2026-11-28; PL): a fixed page, never a server value, opened only through the
 * explicit [ExternalLinkChoice] naming its host. Labelled "The app's legal notice (Impressum)" so it can't be taken for
 * the server's legal notice row below it.
 */
internal const val APP_IMPRESSUM_URL = "https://NetWorkXXIII.de/impressum/"

/** About and privacy (PL): a row with the open-external icon, after the app's own items and before the server's. */
@Composable
internal fun AppPrivacyRow(modifier: Modifier = Modifier) =
    AppDocumentRow(APP_PRIVACY_URL, stringResource(R.string.app_privacy_policy), "app_privacy_row", "app_privacy", modifier)

/** About and privacy (PL): directly after [AppPrivacyRow], always shown, the same row style and 48dp target. */
@Composable
internal fun AppImpressumRow(modifier: Modifier = Modifier) =
    AppDocumentRow(APP_IMPRESSUM_URL, stringResource(R.string.app_legal_notice), "app_impressum_row", "app_impressum", modifier)

@Composable
private fun AppDocumentRow(url: String, title: String, tag: String, choiceTag: String, modifier: Modifier) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    // PL J 2026-11-29: a 24dp corner, not the full pill. At one line and 48dp it's the same pill; a label wrapped at
    // 200% keeps its glyphs inside the corners (the pill's height/2 radius cut the "T" and "(" of the legal notice).
    LanternTextButton(onClick = { choosing = true }, shape = Lantern.wrappingButton,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false))
            Icon(painterResource(R.drawable.ic_open_external), contentDescription = null)
        }
    }
    if (choosing) ExternalLinkChoice(url, title, choiceTag) { choosing = false }
}

/**
 * "Before you chat" and the Welcome footer (PL): a plain text link (link colour, underlined, Body, no icon) with a 48dp
 * target. [label] is the shown text; the choice is titled the same.
 */
@Composable
internal fun AppPrivacyTextLink(label: String, tag: String, modifier: Modifier = Modifier) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { choosing = true }.testTag(tag),
        contentAlignment = Alignment.CenterStart) {
        Text(label, color = ChitChatTheme.colors.steward, textDecoration = TextDecoration.Underline,
            style = MaterialTheme.typography.bodyLarge)
    }
    if (choosing) ExternalLinkChoice(APP_PRIVACY_URL, label, "app_privacy") { choosing = false }
}
