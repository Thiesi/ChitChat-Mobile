package io.github.thiesi.chitchat.core.ui

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs, day separators and bubble width (transcript-restyle.md, P-80 and A-12). */
class TranscriptRunsTest {
    private fun item(sender: Long?, at: String, alone: Boolean = false, section: Boolean = false) =
        TranscriptItem(sender, at, alone, section)
    private fun places(vararg items: TranscriptItem, zone: ZoneId = ZoneOffset.UTC) = transcriptPlaces(items.toList(), zone)
    /** "[" starts a run, "]" ends it, "-" is inside one. */
    private fun shape(places: List<TranscriptPlace>) = places.joinToString(" ") {
        when { it.first && it.last -> "[]"; it.first -> "["; it.last -> "]"; else -> "-" }
    }

    @Test fun oneSenderWithinFiveMinutesIsOneRun() {
        assertEquals("[ - ]", shape(places(item(8, "2026-12-11T10:00:00Z"), item(8, "2026-12-11T10:05:00Z"), item(8, "2026-12-11T10:10:00Z"))))
    }
    @Test fun anotherSenderOrALongerGapStartsARun() {
        assertEquals("[] [] []", shape(places(item(8, "2026-12-11T10:00:00Z"), item(7, "2026-12-11T10:00:01Z"), item(8, "2026-12-11T10:00:02Z"))))
        assertEquals("[] []", shape(places(item(8, "2026-12-11T10:00:00Z"), item(8, "2026-12-11T10:05:01Z"))))
    }
    @Test fun aMessageThatStandsAloneSplitsTheRunOnBothSides() {
        assertEquals("[ ] [] [ ]", shape(places(item(8, "2026-12-11T10:00:00Z"), item(8, "2026-12-11T10:00:10Z"),
            item(8, "2026-12-11T10:00:20Z", alone = true), item(8, "2026-12-11T10:00:30Z"), item(8, "2026-12-11T10:00:40Z"))))
    }
    @Test fun theNewLineStartsARun() {
        assertEquals("[] []", shape(places(item(8, "2026-12-11T10:00:00Z"), item(8, "2026-12-11T10:00:10Z", section = true))))
    }
    @Test fun anUnknownSenderOrAnUnreadableTimeStandsAlone() {
        assertEquals("[] []", shape(places(item(null, "2026-12-11T10:00:00Z"), item(null, "2026-12-11T10:00:10Z"))))
        val unreadable = places(item(8, "2026-12-11T10:00:00Z"), item(8, "soon"), item(8, "2026-12-11T10:00:10Z"))
        assertEquals("[] [] []", shape(unreadable))
        // The same day isn't named twice around it.
        assertEquals(listOf(LocalDate.of(2026, 12, 11), null, null), unreadable.map { it.day })
    }
    @Test fun eachDayIsNamedOnceInTheDevicesZoneAndSplitsARun() {
        val items = arrayOf(item(8, "2026-12-10T22:58:00Z"), item(8, "2026-12-10T23:01:00Z"), item(8, "2026-12-10T23:02:00Z"))
        val utc = places(*items)
        assertEquals("[ - ]", shape(utc)); assertEquals(listOf(LocalDate.of(2026, 12, 10), null, null), utc.map { it.day })
        val berlin = places(*items, zone = ZoneId.of("Europe/Berlin"))
        assertEquals("[] [ ]", shape(berlin))
        assertEquals(listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11), null), berlin.map { it.day })
    }
    @Test fun noMessagesHaveNoPlaces() = assertTrue(places().isEmpty())

    @Test fun aBubbleLeavesTheOtherSideFreeUntilTheTextIsLarge() {
        assertEquals(288f, bubbleMaxWidthDp(360f, gutter = true, fontScale = 1f), 0.01f)
        assertEquals(288f, bubbleMaxWidthDp(360f, gutter = false, fontScale = 1.3f), 0.01f)
        assertEquals("The gutter and side padding come first", 248f, bubbleMaxWidthDp(320f, gutter = true, fontScale = 1f), 0.01f)
        assertEquals("Large text gets the whole width", 328f, bubbleMaxWidthDp(360f, gutter = false, fontScale = 2f), 0.01f)
        assertEquals("Tablets stop at 600dp", 600f, bubbleMaxWidthDp(1000f, gutter = false, fontScale = 2f), 0.01f)
    }
}
