package io.github.thiesi.chitchat.testing

import androidx.test.platform.app.InstrumentationRegistry

/**
 * DIAGNOSTIC (never merged), #415: #383's recording helper, trimmed. A case runs with animations on or off (scales read,
 * set, restored and logged), recorded to /data/local/tmp/<name>.mp4, with a one-frame sync strip before its first tap.
 */
object ProofRecording {
    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val scales = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
    private var current: String? = null

    fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
        .use { it.readBytes().toString(Charsets.UTF_8).trim() }

    private fun log(event: String) = android.util.Log.i("CCMSlideProbe",
        "${android.os.SystemClock.uptimeMillis()} f=${android.view.animation.AnimationUtils.currentAnimationTimeMillis()} $event")

    fun run(name: String, animations: Boolean, body: () -> Unit) {
        current = name
        log("CASE start $name animations=$animations")
        try {
            val before = scales.associateWith { shell("settings get global $it") }
            android.util.Log.i("CCMDiagScales", "before $name: $before")
            try {
                scales.forEach { shell("settings put global $it ${if (animations) 1 else 0}") }
                android.util.Log.i("CCMDiagScales", "during $name: ${scales.associateWith { shell("settings get global $it") }}")
                val video = ui.executeShellCommand("screenrecord --time-limit 60 --bit-rate 6000000 /data/local/tmp/$name.mp4")
                val done = java.util.concurrent.CountDownLatch(1)
                Thread { android.os.ParcelFileDescriptor.AutoCloseInputStream(video).use { it.readBytes() }; done.countDown() }.start()
                try {
                    body()
                    log("CASE body done $name")
                } finally {
                    shell("pkill -INT screenrecord")
                    if (!done.await(30, java.util.concurrent.TimeUnit.SECONDS)) log("CASE screenrecord did not end $name")
                }
            } finally {
                before.forEach { (key, value) -> shell("settings put global $key ${value.ifEmpty { "0" }}") }
                android.util.Log.i("CCMDiagScales", "after restoring $name: ${scales.associateWith { shell("settings get global $it") }}")
            }
        } finally {
            current = null
            log("CASE end $name")
        }
    }

    /**
     * The sync strip: a magenta ColorDrawable (x 0..12, y 300..340 of the focused window) on that window's decor-view
     * ViewOverlay for one drawn frame. No View is added. The frame that drew it logs its uptime.
     */
    fun flash() {
        val name = current ?: return
        val latch = java.util.concurrent.CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val decor = android.view.inspector.WindowInspector.getGlobalWindowViews().last { it.hasWindowFocus() }
            val strip = android.graphics.drawable.ColorDrawable(android.graphics.Color.MAGENTA).apply { setBounds(0, 300, 12, 340) }
            decor.overlay.add(strip)
            decor.invalidate()
            decor.viewTreeObserver.registerFrameCommitCallback {
                log("SYNC shown $name window=${decor.javaClass.simpleName} w=${decor.width} h=${decor.height}")
                decor.overlay.remove(strip)
                decor.invalidate()
                decor.viewTreeObserver.registerFrameCommitCallback { log("SYNC removed $name"); latch.countDown() }
            }
        }
        check(latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "the sync strip wasn't drawn" }
    }

    /** A hold that keeps Compose's test clock running (each poll synchronises): [ms] of real time. */
    fun hold(compose: androidx.compose.ui.test.junit4.ComposeTestRule, ms: Long) {
        val start = android.os.SystemClock.uptimeMillis()
        compose.waitUntil(ms + 2_000) { android.os.SystemClock.uptimeMillis() - start >= ms }
    }

    /** The hide: the focused window's token, without Espresso's idle wait, so the slide's frames are recorded. */
    fun hideImeNow() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val decor = android.view.inspector.WindowInspector.getGlobalWindowViews().last { it.hasWindowFocus() }
            val imm = decor.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            log("STEP hideSoftInputFromWindow sent=${imm.hideSoftInputFromWindow(decor.windowToken, 0)}")
        }
    }

    /** A screencap of the settled state, after the main thread is idle. */
    fun capture(point: String) {
        val name = current ?: return
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        log("CAPTURE $name $point")
        shell("screencap -p /data/local/tmp/ccm-cap-$name-$point.png")
    }
}
