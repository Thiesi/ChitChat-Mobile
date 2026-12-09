package io.github.thiesi.chitchat.feature.auth

import java.util.concurrent.atomic.AtomicBoolean

/**
 * #448: the foreground revalidation belongs to a genuine return, not a configuration recreation (rotation, dark mode,
 * locale, a multi-window resize). An Activity ON_STOP that is a configuration change arms one skipped refresh, which the
 * recreated Activity's ON_START consumes; any other ON_STOP disarms it. A genuine app background (the process
 * lifecycle's ON_STOP) also disarms it, so a recreation whose ON_START never comes can't make the next real return
 * skip its bootstrap (TL condition). App-scoped: the Activity ViewModel holding it survives the recreation, and the
 * application's process observer reaches the same instance.
 */
class ConfigurationReturn {
    private val armed = AtomicBoolean(false)
    /** Every Activity ON_STOP: only a configuration change arms the skip. */
    fun stopped(changingConfigurations: Boolean) = armed.set(changingConfigurations)
    /** The process lifecycle's ON_STOP: the app genuinely left the foreground. */
    fun backgrounded() = armed.set(false)
    /** The next Activity ON_START: true exactly once after a configuration stop with no genuine background since. */
    fun consume(): Boolean = armed.getAndSet(false)
}
