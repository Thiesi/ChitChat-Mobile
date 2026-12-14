package io.github.thiesi.chitchat.feature.invite

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.server.displayHost
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.QrCode
import io.github.thiesi.chitchat.core.ui.qrSquares

/** Whether someone new can make an account right now, as far as this session knows. */
internal fun SessionState.signUpClosed(): Boolean = public?.let { !it.registrationEnabled || it.lockdown.enabled } == true

/**
 * Invite someone (invite-codes.md): the server's address as a QR code and a link, and nothing else. No token, no name of
 * the person inviting, no request and no file. [server] is the normalized origin: it opens the
 * website on a phone without the app, and the app's address field takes it as it is.
 */
@Composable
internal fun InviteScreen(session: SessionState, server: ServerAddress) {
    val context = LocalContext.current
    val name = session.installationName
    val link = server.value
    val host = server.displayHost()
    val message = if (name != null) stringResource(R.string.invite_message, name, link) else stringResource(R.string.invite_message_unnamed, link)
    val label = stringResource(R.string.app_name)
    var copied by rememberSaveable { mutableStateOf(false) }
    var unshared by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name ?: host, Modifier.testTag("invite_name").semantics { heading() }, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(stringResource(R.string.invite_lead), textAlign = TextAlign.Center)
        remember(link) { qrSquares(link) }?.let { QrCode(it, stringResource(R.string.invite_qr, host), 240.dp, Modifier.testTag("invite_qr")) }
        SelectionContainer { Text(link, Modifier.testTag("invite_link"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        PrimaryButton(onClick = {
            copied = false
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
            unshared = try { context.startActivity(Intent.createChooser(send, null)); false } catch (_: ActivityNotFoundException) { true }
        }, modifier = Modifier.fillMaxWidth().testTag("invite_share")) { Text(stringResource(R.string.invite_share)) }
        LanternOutlinedButton(onClick = {
            unshared = false
            copied = try { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, link)) != null }
                catch (_: SecurityException) { false }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("invite_copy")) { Text(stringResource(R.string.invite_copy)) }
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            if (copied) Text(stringResource(R.string.invite_copied), Modifier.testTag("invite_copied"))
            if (unshared) InlineError(stringResource(R.string.invite_no_app))
        }
        Text(stringResource(if (session.signUpClosed()) R.string.invite_closed else R.string.invite_scope), Modifier.fillMaxWidth().testTag("invite_scope"),
            style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted, textAlign = TextAlign.Center)
    }
}
