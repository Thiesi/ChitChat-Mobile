package io.github.thiesi.chitchat.core.ui

/**
 * DIAGNOSTIC (never merged), #415: log-only probe to logcat (tag CCMSlideProbe), for the drawn-frame proof. Each line has
 * the uptime and the frame's animation time (f=), so it lines up with the recording's sync strip.
 */
internal object SlideProbe {
    fun log(event: String) {
        // JVM unit tests have no android.os (the stub throws): the probe logs nothing there.
        try {
            android.util.Log.i("CCMSlideProbe",
                "${android.os.SystemClock.uptimeMillis()} f=${android.view.animation.AnimationUtils.currentAnimationTimeMillis()} $event")
        } catch (_: RuntimeException) { }
    }

    /** The restore's raw (heightTarget at this frame's viewport) beside the target it returns, with the slide or none. */
    inline fun restore(raw: Int, v: Float, pinned: Boolean, boxTop: Float, boxBottom: Float, value: Int, max: Int,
        slide: KeyboardSlide?, target: () -> Int): Int {
        val t = target()
        val where = if (slide == null) "SETTLE" else
            "SLIDE ime=${slide.ime} tgt=${slide.target} nav=${slide.navBottom} arriving=${slide.arriving}"
        log("$where pinned=$pinned v=$v raw=$raw target=$t value=$value max=$max box=$boxTop..$boxBottom")
        return t
    }
}
