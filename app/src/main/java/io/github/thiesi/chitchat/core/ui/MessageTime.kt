package io.github.thiesi.chitchat.core.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.conversation.serverInstant
import java.time.ZoneId
import java.util.Locale

/** Shared room/DM rendering: account date/clock preference, device locale/timezone otherwise. */
@Composable
fun messageTime(value: String, preferences: DisplayPreferences?): String {
    val instant = serverInstant(value) ?: return stringResource(R.string.conversation_time_unknown)
    return messageTimeText(instant.atZone(ZoneId.systemDefault()), displayLocale(preferences), twentyFourHours(preferences))
}

/** The clock time alone, for a bubble: the day separator above it already names the date. */
@Composable
internal fun messageClock(value: String, preferences: DisplayPreferences?): String {
    val instant = serverInstant(value) ?: return stringResource(R.string.conversation_time_unknown)
    return messageClockText(instant.atZone(ZoneId.systemDefault()), displayLocale(preferences), twentyFourHours(preferences))
}

/** A time ahead of us: the clock time today, with the date on any other day. */
@Composable
internal fun untilTime(at: java.time.Instant, preferences: DisplayPreferences?): String {
    val local = at.atZone(ZoneId.systemDefault())
    return if (local.toLocalDate() == java.time.LocalDate.now(local.zone)) messageClockText(local, displayLocale(preferences), twentyFourHours(preferences))
        else messageTimeText(local, displayLocale(preferences), twentyFourHours(preferences))
}

/** The signed-in account's choice, for dates outside a conversation (date-format.md); null while nobody is signed in. */
internal val LocalDisplayPreferences = compositionLocalOf<DisplayPreferences?> { null }

/** The locale every shown date uses. */
@Composable
internal fun shownLocale(): Locale = displayLocale(LocalDisplayPreferences.current)

@Composable
internal fun displayLocale(preferences: DisplayPreferences?): Locale =
    preferences?.dateLocale?.let(Locale::forLanguageTag) ?: LocalConfiguration.current.locales[0]

@Composable
internal fun twentyFourHours(preferences: DisplayPreferences?): Boolean =
    when (preferences?.hourCycle) { "h23" -> true; "h12" -> false; else -> DateFormat.is24HourFormat(LocalContext.current) }
