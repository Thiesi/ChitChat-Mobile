package io.github.thiesi.chitchat.feature.auth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.session.BrowserPage
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.BrowserSignIn
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton

/** One button per service the server offers, in its order and with its names. Nothing when the app can't use them there. */
@Composable
internal fun ProviderButtons(public: PublicSession?, enabled: Boolean, onProvider: (String) -> Unit) {
    if (public?.browserSignIn == true && public.providers.isNotEmpty()) ProviderButtons(public.providers, enabled, onProvider)
}

@Composable
internal fun ProviderButtons(providers: List<SignInProvider>, enabled: Boolean, onProvider: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        providers.forEach { provider ->
            LanternOutlinedButton(onClick = { onProvider(provider.id) }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("provider_${provider.id}")) {
                Text(stringResource(R.string.continue_with_provider, provider.label))
            }
        }
    }
}

/** Takes the form's place while the person is in the browser. Without [onCancel], the dialog around it has its own Cancel. */
@Composable
internal fun BrowserWaiting(browser: BrowserSignIn, busy: Boolean, onCancel: (() -> Unit)?, cancel: Int = R.string.cancel_sign_in) {
    val context = LocalContext.current
    Column(Modifier.testTag("browser_waiting"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.browser_waiting_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(when {
            browser.finishing -> browserFinishing(browser)
            browser.page == null -> stringResource(R.string.browser_opening, browser.provider.label)
            else -> stringResource(R.string.browser_waiting_body, browser.provider.label)
        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("browser_line"))
        if (browser.page != null && !browser.finishing) {
            LanternOutlinedButton(onClick = { openInBrowser(context, browser.page) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("browser_open_again")) {
                Text(stringResource(R.string.browser_open_again))
            }
            if (onCancel != null) LanternTextButton(onClick = onCancel, Modifier.heightIn(min = 48.dp).testTag("browser_cancel"), enabled = !busy) {
                Text(stringResource(cancel))
            }
        }
    }
}

@Composable
private fun browserFinishing(browser: BrowserSignIn): String = when (browser.purpose) {
    BrowserPurpose.SIGN_IN -> stringResource(R.string.browser_finishing)
    BrowserPurpose.RESTORE -> stringResource(R.string.browser_finishing_restore)
    BrowserPurpose.CONNECT -> stringResource(R.string.browser_finishing_connect, browser.provider.label)
    BrowserPurpose.CONFIRM -> stringResource(R.string.browser_finishing_confirm)
}

/** The confirmation that waits in the person's browser, for [StepUpDialog]; null when none does. */
internal val LocalBrowserConfirmation = compositionLocalOf<BrowserSignIn?> { null }

/** Opens the prepared page once, while the app is in front. One for the whole app, whatever the page is for. */
@Composable
internal fun OpenBrowserPage(page: BrowserPage?) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(page) {
        val current = page ?: return@LaunchedEffect
        lifecycle.withResumed { if (current.openOnce()) openInBrowser(context, current) }
    }
}

/**
 * The person's own browser, where they may already be signed in, as a tab over the app when it can (the Custom Tabs
 * extra; a browser that doesn't know it opens a normal tab). The app never sees what they type there.
 */
internal fun browserIntent(page: BrowserPage): Intent = Intent(Intent.ACTION_VIEW, page.url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    .putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })

internal fun openInBrowser(context: Context, page: BrowserPage) {
    try { context.startActivity(browserIntent(page)) }
    catch (_: ActivityNotFoundException) { Toast.makeText(context, R.string.a11y_feedback_failed, Toast.LENGTH_LONG).show() }
    catch (_: SecurityException) { Toast.makeText(context, R.string.a11y_feedback_failed, Toast.LENGTH_LONG).show() }
}
