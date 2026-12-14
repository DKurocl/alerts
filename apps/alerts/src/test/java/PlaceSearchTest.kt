package ua.olex.alerts

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceSearchTest {
    @Test fun mixedSearchRanksByMatchBeforePlaceKind() {
        val index = listOf(
            PlaceHit("Staryi Lviv", 0, false), PlaceHit("Lvivska", 1, true),
            PlaceHit("Lviv", 2, true), PlaceHit("Lviv", 3, false)
        )
        for (query in listOf(" Львів ", "LVIV", "lviv")) {
            assertEquals(listOf(3, 2, 1, 0), findPlaces(index, query).map { it.index })
        }
        assertEquals(emptyList<PlaceHit>(), findPlaces(index, " "))
    }

    @Test fun aWeekOrLongerUsesTheLocalStartDate() {
        val start = Instant.parse("2025-12-31T23:20:00Z")
        assertEquals("since 1 Jan 2026", civilDuration(start, start.plusSeconds(7 * 86400L)))
    }
}
