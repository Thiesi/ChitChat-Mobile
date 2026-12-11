package io.github.thiesi.chitchat.core.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

/** How many composed screens keep each window out of screenshots, recordings and the recents thumbnail. Main thread only. */
private val secured = WeakHashMap<Window, Int>()

/**
 * FLAG_SECURE while composed. Counted per window: when one secret screen replaces another, the old one's later disposal
 * must not uncover the new one.
 */
@Composable
internal fun SecureWindow() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        if (window != null) {
            secured[window] = (secured[window] ?: 0) + 1
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (window != null) {
                val left = (secured[window] ?: 1) - 1
                if (left > 0) secured[window] = left else {
                    secured.remove(window)
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
    }
}
