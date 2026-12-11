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
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.session.BrowserPage
import io.github.thiesi.chitchat.core.session.BrowserSignIn
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton

/** One button per service the server offers, in its order and with its names. Nothing when the app can't use them there. */
@Composable
internal fun ProviderButtons(public: PublicSession?, enabled: Boolean, onProvider: (String) -> Unit) {
    if (public?.browserSignIn != true || public.providers.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        public.providers.forEach { provider ->
            LanternOutlinedButton(onClick = { onProvider(provider.id) }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("provider_${provider.id}")) {
                Text(stringResource(R.string.continue_with_provider, provider.label))
            }
        }
    }
}

/** Takes the form's place while the person is in the browser. */
@Composable
internal fun BrowserWaiting(browser: BrowserSignIn, busy: Boolean, model: AuthViewModel) {
    Column(Modifier.testTag("browser_waiting"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.browser_waiting_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(when {
            browser.finishing -> stringResource(if (browser.restore) R.string.browser_finishing_restore else R.string.browser_finishing)
            browser.page == null -> stringResource(R.string.browser_opening, browser.provider.label)
            else -> stringResource(R.string.browser_waiting_body, browser.provider.label)
        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("browser_line"))
        if (browser.page != null && !browser.finishing) {
            LanternOutlinedButton(onClick = model::openBrowserAgain, enabled = !busy,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("browser_open_again")) {
                Text(stringResource(R.string.browser_open_again))
            }
            LanternTextButton(onClick = model::cancelBrowser, Modifier.heightIn(min = 48.dp).testTag("browser_cancel"), enabled = !busy) {
                Text(stringResource(R.string.cancel_sign_in))
            }
        }
    }
}

/** Opens the prepared page once, while the app is in front. */
@Composable
internal fun OpenBrowserPage(model: AuthViewModel) {
    val page by model.browserPage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(page) {
        val current = page ?: return@LaunchedEffect
        lifecycle.withResumed { if (model.takeBrowserPage(current)) openInBrowser(context, current) }
    }
}

/**
 * The person's own browser, where they may already be signed in, as a tab over the app when it can (the Custom Tabs
 * extra; a browser that doesn't know it opens a normal tab). The app never sees what they type there.
 */
internal fun browserIntent(page: BrowserPage): Intent = Intent(Intent.ACTION_VIEW, page.url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    .putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })

private fun openInBrowser(context: Context, page: BrowserPage) {
    try { context.startActivity(browserIntent(page)) }
    catch (_: ActivityNotFoundException) { Toast.makeText(context, R.string.a11y_feedback_failed, Toast.LENGTH_LONG).show() }
    catch (_: SecurityException) { Toast.makeText(context, R.string.a11y_feedback_failed, Toast.LENGTH_LONG).show() }
}
