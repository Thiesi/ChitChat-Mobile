package io.github.thiesi.chitchat.core.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.conversation.serverInstant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit

/** How a list row names a time (lists-restyle.md), by the device's own calendar day. */
internal enum class ListTimeKind { TODAY, YESTERDAY, WEEKDAY, DATE, DATE_WITH_YEAR }

internal fun listTimeKind(day: LocalDate, today: LocalDate): ListTimeKind = when (ChronoUnit.DAYS.between(day, today)) {
    0L -> ListTimeKind.TODAY
    1L -> ListTimeKind.YESTERDAY
    in 2L..6L -> ListTimeKind.WEEKDAY
    // A clock ahead of or behind the server's still gets a true date.
    else -> if (day.year == today.year) ListTimeKind.DATE else ListTimeKind.DATE_WITH_YEAR
}

/**
 * A row's short time: the clock time today, then "Yesterday", the weekday, and a short date. [spoken] gives the weekday in
 * full. Null when the server sent no readable time.
 */
@Composable
internal fun listTime(value: String?, preferences: DisplayPreferences?, spoken: Boolean = false): String? {
    val at = value?.let(::serverInstant)?.atZone(ZoneId.systemDefault()) ?: return null
    val locale = displayLocale(preferences)
    fun date(skeleton: String) =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(at).noBreak()
    return when (listTimeKind(at.toLocalDate(), LocalDate.now())) {
        ListTimeKind.TODAY -> messageClock(value, preferences)
        ListTimeKind.YESTERDAY -> stringResource(R.string.transcript_yesterday)
        ListTimeKind.WEEKDAY -> at.dayOfWeek.getDisplayName(if (spoken) TextStyle.FULL_STANDALONE else TextStyle.SHORT_STANDALONE, locale)
        ListTimeKind.DATE -> date("dMMM")
        ListTimeKind.DATE_WITH_YEAR -> date("dMMMy")
    }
}
