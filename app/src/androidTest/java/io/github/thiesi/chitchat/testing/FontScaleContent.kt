package io.github.thiesi.chitchat.testing

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/**
 * #401: every test sets FontScaleTestActivity's content through this, never `setContent`, so the content survives a
 * configuration relaunch (see FontScaleTestActivity). Each re-show is recorded: the test is then listed with the run, and
 * a moved capture in it is attributed to the re-show before it's accepted (PL, TL condition 5). Call it on the main
 * thread inside `scenario.onActivity`, as `setContent` was. Instance setup the content needs (edge-to-edge) goes in
 * [setUp], never on the activity beforehand, so a relaunched instance gets it too.
 */
fun FontScaleTestActivity.showContent(setUp: ((ComponentActivity) -> Unit)? = null, content: @Composable () -> Unit) {
    val test = FontScaleReshow.currentTest()
    show({ from, to, since -> FontScaleReshow.record(test, from, to, since) }, setUp, content)
}

/**
 * The scenario's current instance, read at the point of use (#401, TL): after a re-show an instance taken earlier is the
 * destroyed one, and its window would give silently wrong numbers. Call from the instrumentation thread.
 */
fun ActivityScenario<FontScaleTestActivity>.current(): FontScaleTestActivity {
    var activity: FontScaleTestActivity? = null
    onActivity { activity = it }
    return checkNotNull(activity)
}

/**
 * The re-show record: one line per re-show in a small per-test file in the instrumentation's additional output (logcat
 * alone can rotate past an early line), collected and validated by native_presentation.py into
 * `device/fontscale-reshow`, and the same line in logcat under [TAG]. Scalars only: the test, two instance ids and a
 * duration. An ordinary run writes nothing.
 */
internal object FontScaleReshow {
    const val TAG = "CCMFontScaleReshow"
    const val FOLDER = "ccm-fontscale-reshow"
    const val MAX_FILES = 64
    const val MAX_LINES = 8
    private val IDENTITY = Regex("[A-Za-z][A-Za-z0-9_]{0,63}\\.[A-Za-z][A-Za-z0-9_]{0,127}")
    private val INSTANCE = Regex("FontScaleTestActivity@[0-9a-f]{1,8}")
    /** Stands in when no running test method is found, so the re-show is still recorded, never dropped. */
    const val UNKNOWN = "Unknown.unknown"

    /** The record's line, or null when a field is outside its allowlist. */
    fun line(test: String, from: String, to: String, sinceShownMs: Long): String? {
        if (!IDENTITY.matches(test) || !INSTANCE.matches(from) || !INSTANCE.matches(to) ||
            sinceShownMs !in 0..86_400_000L) return null
        return "test=$test from=$from to=$to sinceShownMs=$sinceShownMs"
    }

    /**
     * Logs the line and appends it to the test's file (up to [MAX_LINES] per file and [MAX_FILES] files); returns the
     * line, or null when the allowlist refuses it. Never throws: a record must not change a test's result.
     */
    fun record(test: String, from: String, to: String, sinceShownMs: Long, folder: File? = null): String? = try {
        line(test, from, to, sinceShownMs)?.also { text ->
            Log.i(TAG, text)
            val target = folder ?: defaultFolder()
            if (!target.isDirectory && !target.mkdirs()) return@also
            val file = File(target, "$test.txt")
            if (!file.exists() && (target.listFiles()?.size ?: 0) >= MAX_FILES) return@also
            if (file.exists() && file.readLines().size >= MAX_LINES) return@also
            file.appendText(text + "\n")
        }
    } catch (_: Exception) { null }

    /**
     * The running JUnit test as `SimpleClass.method`: the frame annotated with @Test on the instrumentation thread, which
     * is blocked in `onActivity` while this runs on the main thread. [UNKNOWN] if none is found.
     */
    fun currentTest(): String {
        val loader = FontScaleReshow::class.java.classLoader
        for ((_, frames) in Thread.getAllStackTraces()) for (frame in frames) {
            if (!frame.className.startsWith("io.github.thiesi.chitchat.")) continue
            val type = try { Class.forName(frame.className, false, loader) } catch (_: Throwable) { continue }
            if (type.declaredMethods.any { it.name == frame.methodName && it.isAnnotationPresent(org.junit.Test::class.java) }) {
                return "${type.simpleName}.${frame.methodName}".takeIf { IDENTITY.matches(it) } ?: UNKNOWN
            }
        }
        return UNKNOWN
    }

    private fun defaultFolder(): File {
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { File(it) }
            ?: checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null))
        return File(output, FOLDER)
    }
}
