package io.github.thiesi.chitchat.core.realtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/** Process lifecycle, not Activity recreation. No foreground service or background connection. */
internal class AndroidRealtimeRuntime(
    context: Context,
    private val lifecycle: Lifecycle,
    private val onForeground: (Boolean) -> Unit,
    private val onNetworkAvailable: (Boolean) -> Unit,
    /** #432: a handover to a different default network (see [DefaultNetworkTracker]). */
    private val onNetworkChanged: () -> Unit = {},
) : DefaultLifecycleObserver {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null

    init { lifecycle.addObserver(this) }

    override fun onStart(owner: LifecycleOwner) {
        if (callback != null) return
        // Availability is not Internet validation: private self-hosted HTTPS may be LAN-only.
        // TLS/HTTP remain authoritative for whether the selected installation is reachable.
        var current = connectivity.activeNetwork
        val tracker = DefaultNetworkTracker(current)
        onNetworkAvailable(current != null)
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (callback !== this) return
                current = network
                val changed = tracker.available(network)
                onNetworkAvailable(true)
                if (changed) onNetworkChanged()
            }
            override fun onLost(network: Network) {
                if (callback !== this || current != network) return
                current = null
                onNetworkAvailable(false)
            }
        }
        callback = listener
        connectivity.registerDefaultNetworkCallback(listener, handler)
        onForeground(true)
    }

    override fun onStop(owner: LifecycleOwner) = stop()

    private fun stop() {
        onForeground(false)
        callback?.let {
            callback = null // Already queued callbacks cannot restart a background connection.
            connectivity.unregisterNetworkCallback(it)
        }
    }

    fun close() {
        stop()
        lifecycle.removeObserver(this)
    }
}

/**
 * #432: a Wi-Fi to mobile handover never reaches onNetworkAvailable as a change: the new network's onAvailable arrives
 * while one is still in use, and the old one's onLost is then ignored. [available] is true when the default network that
 * became available differs from the last one that did (kept across a loss), so a handover reads as a change; the same
 * network returning, or the first network after none, does not.
 */
internal class DefaultNetworkTracker<N : Any>(private var last: N?) {
    fun available(network: N): Boolean {
        val changed = last != null && last != network
        last = network
        return changed
    }
}
