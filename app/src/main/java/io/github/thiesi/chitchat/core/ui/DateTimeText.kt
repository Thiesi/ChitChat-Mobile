package io.github.thiesi.chitchat.core.ui

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.TemporalAccessor
import java.util.Locale

/*
 * Displayed dates and times never break inside themselves (#400, PL spec issuecomment-7293423926): the date stays
 * together and the time stays together, and a line breaks only between them or around them. A no-break space reads
 * as a space, so TalkBack output doesn't change. Only the date or time itself is no-break; sentence text around it
 * keeps its ordinary spaces. Everything here is pure (locale, zone and hour cycle are parameters) so the JVM tests reach it.
 */

private const val NO_BREAK = ' '

/** Every Unicode space separator (category Zs: U+0020, U+2000–U+200A, U+202F, …) becomes U+00A0; U+00A0 itself stays. */
fun String.noBreak(): String = buildString(length) {
    for (c in this@noBreak) append(if (Character.getType(c) == Character.SPACE_SEPARATOR.toInt()) NO_BREAK else c)
}

/**
 * The locale's whole date-time pattern, with [noBreak] applied only inside the date part and inside the time part; the
 * locale's own joiner (a space, or en-US's ", ") stays breakable. When either part can't be found inside the whole, the
 * formatter's output comes back unchanged: no crash and no partial rewrite (TL condition).
 */
fun noBreakDateTime(
    at: ZonedDateTime,
    dateStyle: FormatStyle,
    timeStyle: FormatStyle,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
): String {
    val whole = DateTimeFormatter.ofLocalizedDateTime(dateStyle, timeStyle).withLocale(locale).format(at)
    val date = DateTimeFormatter.ofLocalizedDate(dateStyle).withLocale(locale).format(at)
    val time = DateTimeFormatter.ofLocalizedTime(timeStyle).withLocale(locale).format(at)
    return noBreakParts(whole, date, time) ?: whole
}

/**
 * [whole] with [date] and [time] made no-break where each occurs once, without overlapping; null when either is missing
 * or the two overlap, so the caller keeps the formatter's output.
 */
internal fun noBreakParts(whole: String, date: String, time: String): String? {
    if (date.isEmpty() || time.isEmpty()) return null
    val d = whole.indexOf(date).takeIf { it >= 0 } ?: return null
    val t = whole.indexOf(time, d + date.length).takeIf { it >= 0 }
        ?: whole.indexOf(time).takeIf { it >= 0 && it + time.length <= d }
        ?: return null
    val (a, b) = listOf(d to date, t to time).sortedBy { it.first }
    return whole.substring(0, a.first) + a.second.noBreak() + whole.substring(a.first + a.second.length, b.first) +
        b.second.noBreak() + whole.substring(b.first + b.second.length)
}

/** A displayed date alone in the medium style (Guidelines, RulesUpdated, document screen, recovery key, profile, push). */
fun noBreakDate(at: TemporalAccessor, locale: Locale = Locale.getDefault(Locale.Category.FORMAT)): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(at).noBreak()

/**
 * The shared room/DM meta time ([messageTime]'s text): the short date and the clock time, each no-break, joined by exactly
 * one U+0020, the only break point inside the timestamp. The 12-hour pattern's space before AM/PM becomes U+00A0.
 */
fun messageTimeText(at: ZonedDateTime, locale: Locale, twentyFour: Boolean): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(at).noBreak() + " " +
        messageClockText(at, locale, twentyFour)

/** The clock time of [messageTimeText] on its own. */
internal fun messageClockText(at: ZonedDateTime, locale: Locale, twentyFour: Boolean): String =
    DateTimeFormatter.ofPattern(if (twentyFour) "HH:mm" else "h:mm a", locale).format(at).noBreak()
