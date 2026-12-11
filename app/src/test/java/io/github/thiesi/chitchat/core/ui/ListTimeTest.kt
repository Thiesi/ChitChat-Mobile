package io.github.thiesi.chitchat.core.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ListTimeTest {
    private val today = LocalDate.of(2026, 1, 3)
    private fun kind(day: String) = listTimeKind(LocalDate.parse(day), today)

    @Test fun theLastWeekIsNamedByItsDayAndEverythingElseByItsDate() {
        assertEquals(ListTimeKind.TODAY, kind("2026-01-03"))
        assertEquals(ListTimeKind.YESTERDAY, kind("2026-01-02"))
        assertEquals(ListTimeKind.WEEKDAY, kind("2026-01-01"))
        assertEquals("Six days back is still a weekday, across the new year", ListTimeKind.WEEKDAY, kind("2025-12-28"))
        assertEquals("The same weekday a week ago would be ambiguous", ListTimeKind.DATE_WITH_YEAR, kind("2025-12-27"))
        assertEquals("A server clock ahead of the phone's still gets a true date", ListTimeKind.DATE, kind("2026-01-04"))
    }

    @Test fun theUnreadCountStopsWhereTheServerStopsCounting() {
        assertEquals("99", unreadText(99)); assertEquals("99+", unreadText(100))
    }
}
