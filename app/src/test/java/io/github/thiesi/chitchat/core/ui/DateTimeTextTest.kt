package io.github.thiesi.chitchat.core.ui

import io.github.thiesi.chitchat.feature.account.approximateDeadline
import io.github.thiesi.chitchat.feature.account.closureDeadline
import io.github.thiesi.chitchat.feature.account.recoveryKeyDate
import io.github.thiesi.chitchat.feature.push.pushDate
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #400 (PL spec issuecomment-7293423926 §4): a displayed date or time never holds a breakable space inside itself. */
class DateTimeTextTest {
    private val nb = ' '
    private val locales = listOf(Locale.US, Locale.GERMANY)
    private val zone = ZoneId.of("Europe/Berlin")
    // An afternoon, a morning and midnight, so 12-hour output shows both AM and PM.
    private val instants = listOf("2026-12-02T14:05:00Z", "2026-12-02T08:30:00Z", "2026-12-31T23:00:00Z").map(Instant::parse)

    private fun breakable(s: String) = s.filter { Character.getType(it) == Character.SPACE_SEPARATOR.toInt() && it != nb }

    @Test fun noBreakTurnsEverySpaceSeparatorIntoANoBreakSpaceAndNothingElse() {
        val zs = "              　"
        assertEquals(nb.toString().repeat(zs.length), zs.noBreak())
        assertEquals("No-break stays", "a${nb}b", "a${nb}b".noBreak())
        assertEquals("U+202F before AM/PM comes out as U+00A0", "10:05${nb}PM", "10:05 PM".noBreak())
        assertEquals("Other characters stay", "12/2/26,\t10:05\nPM", "12/2/26,\t10:05\nPM".noBreak())
    }

    @Test fun theMessageTimeKeepsDateAndTimeWholeWithOneBreakBetween() {
        for (locale in locales) for (twentyFour in listOf(false, true)) for (instant in instants) {
            val at = instant.atZone(zone)
            val shown = messageTimeText(at, locale, twentyFour)
            val case = "$locale twentyFour=$twentyFour $instant: \"$shown\""
            assertEquals("Exactly one U+0020, between date and time: $case", 1, shown.count { it == ' ' })
            assertEquals("No other breakable space: $case", " ", breakable(shown))
            val (date, time) = shown.split(' ')
            assertEquals(case, DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(at).noBreak(), date)
            assertEquals(case, DateTimeFormatter.ofPattern(if (twentyFour) "HH:mm" else "h:mm a", locale).format(at).noBreak(), time)
            if (!twentyFour && locale == Locale.US) assertTrue("AM/PM stays with the time: $case", time.contains("${nb}AM") || time.contains("${nb}PM"))
        }
    }

    @Test fun theDateAndTimeFunctionFindsBothPartsForTheTestedLocales() {
        val styles = listOf(FormatStyle.SHORT to FormatStyle.SHORT, FormatStyle.MEDIUM to FormatStyle.SHORT)
        for (locale in locales) for ((dateStyle, timeStyle) in styles) for (instant in instants) {
            val at = instant.atZone(zone)
            val whole = DateTimeFormatter.ofLocalizedDateTime(dateStyle, timeStyle).withLocale(locale).format(at)
            val date = DateTimeFormatter.ofLocalizedDate(dateStyle).withLocale(locale).format(at)
            val time = DateTimeFormatter.ofLocalizedTime(timeStyle).withLocale(locale).format(at)
            val case = "$locale $dateStyle/$timeStyle $instant: \"$whole\""
            val parts = noBreakParts(whole, date, time)
            assertNotNull("Both parts found, so the fallback doesn't fire: $case", parts)
            val shown = noBreakDateTime(at, dateStyle, timeStyle, locale)
            assertEquals(case, parts, shown)
            assertTrue("The date is whole: $case", shown.contains(date.noBreak()))
            assertTrue("The time is whole: $case", shown.contains(time.noBreak()))
            // Only the locale's own joiner stays breakable; it sits between the two parts.
            val joiner = shown.substringAfter(date.noBreak()).substringBefore(time.noBreak())
            assertEquals("Breakable spaces only in the joiner: $case", breakable(joiner), breakable(shown))
        }
    }

    @Test fun aMissingOrOverlappingPartLeavesTheFormatterOutputUnchanged() {
        assertNull(noBreakParts("Dec 2, 2026, 3:04 PM", "Dec 3, 2026", "3:04 PM"))
        assertNull(noBreakParts("Dec 2, 2026, 3:04 PM", "Dec 2, 2026", "4:04 PM"))
        assertNull("Overlapping parts", noBreakParts("12 12", "12 12", "2 1"))
        assertNull(noBreakParts("x", "", "x"))
        assertEquals("Time first is found too", "3:04${nb}PM, Dec${nb}2", noBreakParts("3:04 PM, Dec 2", "Dec 2", "3:04 PM"))
        assertEquals("U+202F inside the time", "Dec${nb}2, 3:04${nb}PM", noBreakParts("Dec 2, 3:04 PM", "Dec 2", "3:04 PM"))
    }

    /** Today's account-deletion implementation (before #400), kept here as the regression reference. */
    private fun String.oldNoBreak() = replace(' ', nb).replace(' ', nb)
    private fun oldClosureDeadline(finalizesAt: String, zone: ZoneId): String? = runCatching {
        val at = OffsetDateTime.parse(finalizesAt).atZoneSameInstant(zone)
        val whole = at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
        val date = at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        val time = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        if (date in whole && time in whole) whole.replace(date, date.oldNoBreak()).replace(time, time.oldNoBreak()) else whole
    }.getOrNull()
    private fun oldApproximateDeadline(now: Instant, zone: ZoneId) =
        now.plus(14, ChronoUnit.DAYS).atZone(zone).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)).oldNoBreak()

    @Test fun theDeletionDatesAreByteIdenticalToTodays() {
        val previous = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.UK, Locale.GERMANY)) {
                Locale.setDefault(locale)
                for (raw in listOf("2026-12-02T22:05:00+00:00", "2026-12-02T10:00:00+00:00", "2026-12-31T23:30:00+01:00"))
                    for (z in listOf(ZoneId.of("UTC"), zone, ZoneId.of("America/New_York")))
                        assertEquals("$locale $raw $z", oldClosureDeadline(raw, z), closureDeadline(raw, z))
                for (now in instants) for (z in listOf(ZoneId.of("UTC"), zone))
                    assertEquals("$locale $now $z", oldApproximateDeadline(now, z), approximateDeadline(now, z))
            }
            assertNull("Never a guessed date", closureDeadline("not a date"))
        } finally { Locale.setDefault(previous) }
    }

    @Test fun everyDateOnlySiteShowsNoBreakableSpace() {
        val previous = Locale.getDefault()
        try {
            for (locale in locales + Locale.UK) {
                Locale.setDefault(locale)
                for (instant in instants) {
                    val at = instant.atZone(zone)
                    // Guidelines, RulesUpdated, the document screen and the profile card format through noBreakDate.
                    val shown = noBreakDate(at, locale)
                    assertEquals("$locale: \"$shown\"", "", breakable(shown))
                    assertEquals(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(at).noBreak(), shown)
                    assertEquals("The default locale is the device's", noBreakDate(at, locale), noBreakDate(OffsetDateTime.ofInstant(instant, zone)))
                }
                for (raw in listOf("2026-12-02T10:00:00+00:00", "2026-12-02 10:00:00", "2026-12-02"))
                    assertEquals("Recovery key $locale $raw", "", breakable(recoveryKeyDate(raw, locale)!!))
                val push = pushDate("2026-12-02T10:00:00+00:00", locale)
                assertEquals("Push device $locale: \"$push\"", "", breakable(push))
                assertEquals(noBreakDate(LocalDate.of(2026, 12, 2), locale), push)
            }
            assertEquals("An unreadable push date stays as sent", "not a date", pushDate("not a date", Locale.UK))
        } finally { Locale.setDefault(previous) }
    }

    @Test fun theResetDeadlineTimeAndTheAnnouncementTimeHaveNoBreakableSpaceInside() {
        for (locale in locales) for (instant in instants) {
            val at: ZonedDateTime = instant.atZone(zone)
            val reset = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at).noBreak()
            assertEquals("Reset deadline $locale: \"$reset\"", "", breakable(reset))
            val notice = noBreakDateTime(at, FormatStyle.SHORT, FormatStyle.SHORT, locale)
            val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(at).noBreak()
            val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at).noBreak()
            assertTrue("Announcement $locale: \"$notice\"", notice.startsWith(date) && notice.endsWith(time))
        }
    }
}
