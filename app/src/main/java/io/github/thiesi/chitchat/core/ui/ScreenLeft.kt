package io.github.thiesi.chitchat.core.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Runs [left] when the person leaves this screen inside the app. Rotation doesn't count, and neither does switching to
 * another app: that's how someone fetches a code from an authenticator app on the same phone. It can run twice (the stop,
 * then the disposal), so [left] must not mind.
 */
@Composable
internal fun OnScreenLeft(left: () -> Unit) {
    val activity = LocalActivity.current
    val current by rememberUpdatedState(left)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        // The whole Activity stopping is a background or a rotation; a screen that stops under a running one was left.
        if ((activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true) current()
    }
    DisposableEffect(activity) { onDispose { if (activity?.isChangingConfigurations != true) current() } }
}
