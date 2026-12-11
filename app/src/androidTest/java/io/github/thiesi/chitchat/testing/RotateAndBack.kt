package io.github.thiesi.chitchat.testing

import android.app.Activity
import android.app.UiAutomation
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Turns the display and back: two real configuration changes, each a new Activity in a new window. The caller installs its
 * content on the last one, as after `recreate()`.
 *
 * Use this, not `ActivityScenario.recreate()`, when the journey opens the keyboard afterwards. `Activity.recreate()` keeps
 * the old window's decor view, and on API 35 that decor then takes the system bar and keyboard insets as its own padding, so
 * Compose reads an IME inset of 0 with the keyboard up. Rotation, dark mode and text size build a new decor and don't do
 * this (measured 2026-12-11, docs/milestones/recreated-composer-insets-observation.md).
 */
internal fun <A : Activity> ActivityScenario<A>.rotateAndBack() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val resolver = instrumentation.targetContext.contentResolver
    val automatic = Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    val locked = Settings.System.getInt(resolver, Settings.System.USER_ROTATION, UiAutomation.ROTATION_FREEZE_0)
    var start = UiAutomation.ROTATION_FREEZE_0
    @Suppress("DEPRECATION") // Activity.getDisplay() needs API 30.
    onActivity { start = it.windowManager.defaultDisplay.rotation }
    val turned = if (start % 2 == 0) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0
    try {
        turn(instrumentation.uiAutomation, turned)
        turn(instrumentation.uiAutomation, start)
    } finally {
        // The policy as it was, not an assumed default (docs/build-test-release.md).
        instrumentation.uiAutomation.setRotation(if (automatic) UiAutomation.ROTATION_UNFREEZE else locked)
    }
}

private fun <A : Activity> ActivityScenario<A>.turn(automation: UiAutomation, rotation: Int) {
    var before: Activity? = null
    onActivity { before = it }
    val old = checkNotNull(before)
    check(automation.setRotation(rotation)) { "The display refused rotation $rotation" }
    val end = SystemClock.uptimeMillis() + 10_000
    while (SystemClock.uptimeMillis() < end) {
        var now: Activity? = null
        // Between the old instance and the new one there is none to run on.
        if (state == Lifecycle.State.RESUMED) runCatching { onActivity { now = it } }
        val current = now
        if (current != null && current !== old) {
            check(current.window.decorView !== old.window.decorView) { "A configuration change keeps no decor view" }
            return
        }
        SystemClock.sleep(50)
    }
    throw AssertionError("No new Activity after turning the display to $rotation")
}
