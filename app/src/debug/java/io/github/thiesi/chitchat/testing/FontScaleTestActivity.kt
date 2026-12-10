package io.github.thiesi.chitchat.testing

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/**
 * Debug-only presentation host: applies a real [Configuration.fontScale] the way a person's system setting does,
 * so dialog windows (created from this context) inherit it too. Instrumented captures only; never in release.
 *
 * #401: content shown through [show] survives a configuration relaunch. The system can relaunch this activity after a
 * test has set its content (measured on sima01: a display change left over from a landscape test relaunched the next
 * portrait test's activity 5 ms after its content was set), and the replacement instance then had no Compose root. The
 * content is held in a [ViewModel], which the platform keeps across exactly that relaunch and clears when the activity
 * finishes, so a new launch never inherits the previous test's content and nothing is static. A relaunch before any
 * content was shown re-shows nothing. Every re-show is reported to the shower's callback (the test's record, #401).
 */
class FontScaleTestActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        // Copy the real configuration and change only the font scale: a bare Configuration() also carries default
        // fields that changed the density (48dp measured as 36dp on CI).
        applyOverrideConfiguration(Configuration(newBase.resources.configuration).apply { fontScale = requestedFontScale })
    }

    private val held: HeldContent by lazy { ViewModelProvider(this)[HeldContent::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val body = held.content ?: return
        val from = held.instance
        val to = instanceId()
        held.instance = to
        held.setUp?.invoke(this)
        setContent(content = body)
        held.onReshow?.invoke(from, to, SystemClock.elapsedRealtime() - held.shownAt)
    }

    /**
     * Runs [setUp] on this instance, sets [content] and keeps both for a relaunch, where [setUp] runs again on the new
     * instance before the content is set (instance state such as edge-to-edge doesn't carry over). [onReshow] gets the
     * old and new instance ids and the milliseconds since this call each time the content is set again on a relaunched
     * instance.
     */
    fun show(
        onReshow: ((from: String, to: String, sinceShownMs: Long) -> Unit)?,
        setUp: ((ComponentActivity) -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        held.content = content
        held.setUp = setUp
        held.instance = instanceId()
        held.shownAt = SystemClock.elapsedRealtime()
        held.onReshow = onReshow
        setUp?.invoke(this)
        setContent(content = content)
    }

    /**
     * Drops the held content, so a later relaunch re-shows nothing. For a test's own teardown relaunch (FormDialogGeometryTest
     * resets its landscape request after its assertions), which would otherwise be recorded as a re-show: with it, an
     * ordinary run records none, and any re-show line is a real sighting (#401 follow-up, TL and PL). This instance keeps
     * what it shows.
     */
    fun clearContent() {
        held.content = null
        held.setUp = null
        held.onReshow = null
    }

    private fun instanceId() = "FontScaleTestActivity@${Integer.toHexString(System.identityHashCode(this))}"

    /** Kept across a configuration relaunch, cleared when the activity finishes. Never static. */
    class HeldContent : ViewModel() {
        var content: (@Composable () -> Unit)? = null
        var setUp: ((ComponentActivity) -> Unit)? = null
        var instance: String = ""
        var shownAt = 0L
        var onReshow: ((from: String, to: String, sinceShownMs: Long) -> Unit)? = null
    }

    companion object {
        /** Set before launching; read once as the activity attaches. */
        @Volatile var requestedFontScale = 1f
    }
}
