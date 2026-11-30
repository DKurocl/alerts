package ua.olex.alerts.model

import java.io.File
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OblastsTest {
    private val square = "# width 100 height 100\n7|Left|0,0 50,0 50,100 0,100\n8|Right|50,0 100,0 100,100 50,100\n9|Small|40,40 60,40 60,60 40,60\n"

    @Test fun parsesAndFindsTheOblastUnderAPoint() {
        val map = OblastMap.parse(square)
        assertEquals(100, map.width)
        assertEquals("7", map.at(10f, 10f)?.uid); assertEquals("8", map.at(90f, 50f)?.uid)
        assertEquals("9", map.at(55f, 55f)?.uid) // the later, smaller shape wins over what is under it
        assertNull(map.at(150f, 10f))
    }

    @Test fun theBundledOutlinesCoverAllTwentySevenUidsAndKhmelnytskaSitsInTheWest() {
        val map = OblastMap.parse(File("src/main/assets/oblasts.txt").takeIf { it.exists() }?.readText() ?: File("../../apps/alerts/src/main/assets/oblasts.txt").readText())
        val uids = map.outlines.map { it.uid }.toSet()
        assertEquals(setOf("29", "8", "4", "9", "28", "10", "11", "12", "13", "31", "14", "15", "16", "27", "17", "18", "19", "5", "30", "20", "21", "22", "23", "3", "24", "26", "25"), uids)
        val kh = map.outlines.first { it.uid == "3" }
        val cx = kh.points.map { it.first }.average(); val cy = kh.points.map { it.second }.average()
        assertTrue("Khmelnytska is left of centre", cx < map.width / 2.0)
        assertEquals("3", map.at(cx.toFloat(), cy.toFloat())?.uid)
        val crimea = map.outlines.first { it.uid == "29" }
        assertTrue("Crimea is south", crimea.points.map { it.second }.average() > map.height / 2.0)
        assertNotNull(map.at(map.outlines.first { it.uid == "31" }.points.map { it.first }.average().toFloat(), map.outlines.first { it.uid == "31" }.points.map { it.second }.average().toFloat()))
    }

    private fun period(start: String, end: String?) = AirAlertPeriod("x", "3", "3", Instant.parse(start), end?.let(Instant::parse), null)

    @Test fun statsCountTheWindowAndLeaveOutWhatEndedBeforeIt() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        val stats = AlertStats.of(listOf(
            period("2026-11-29T10:00:00Z", "2026-11-29T12:30:00Z"),
            period("2026-11-30T11:00:00Z", null),
            period("2026-10-25T00:00:00Z", "2026-10-31T10:00:00Z"),
            period("2026-10-01T00:00:00Z", "2026-10-01T05:00:00Z"),
        ), now)
        assertEquals(2, stats.count)
        assertEquals(Duration.ofMinutes(210), stats.total)
        assertEquals(Duration.ofMinutes(150), stats.longest)
        assertEquals(Instant.parse("2026-11-29T10:00:00Z"), stats.longestStart)
    }

    @Test fun anAlertThatBeganBeforeTheWindowCountsFromTheWindowStart() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        val stats = AlertStats.of(listOf(period("2026-10-30T12:00:00Z", "2026-11-01T00:00:00Z")), now)
        assertEquals(1, stats.count); assertEquals(Duration.ofHours(12), stats.total)
        assertEquals(0, AlertStats.of(emptyList(), now).count)
    }

    @Test fun stateSinceUsesTheOpenAlertOrTheLastEnd() {
        val periods = listOf(period("2026-11-29T10:00:00Z", "2026-11-29T12:30:00Z"), period("2026-11-30T11:00:00Z", null))
        assertEquals(Instant.parse("2026-11-30T11:00:00Z"), stateSince(periods, active = true))
        assertEquals(Instant.parse("2026-11-29T12:30:00Z"), stateSince(periods, active = false))
        assertNull(stateSince(emptyList(), active = true))
    }

    @Test fun hoursOfTheDayCountEveryHourAnAlertTouched() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        // 19:30 to 21:10 UTC in November is 21:30 to 23:10 in Kyiv: hours 21, 22 and 23.
        val counts = alertsByHour(listOf(period("2026-11-20T19:30:00Z", "2026-11-20T21:10:00Z"), period("2026-11-21T19:00:00Z", "2026-11-21T19:20:00Z")), now)
        assertEquals(listOf(21, 22, 23), counts.indices.filter { counts[it] > 0 })
        assertEquals(2, counts[21]); assertEquals(1, counts[22])
        assertEquals(0, alertsByHour(listOf(period("2026-09-01T10:00:00Z", "2026-09-01T11:00:00Z")), now).sum())
    }

    @Test fun aScheduleNoticeOnlyWhenADayAppearsOrReallyChanges() {
        val a = OutageInterval(Instant.parse("2026-12-01T04:00:00Z"), Instant.parse("2026-12-01T07:00:00Z"), OutageKind.PLANNED)
        val b = OutageInterval(Instant.parse("2026-12-01T07:00:00Z"), Instant.parse("2026-12-01T08:00:00Z"), OutageKind.PLANNED)
        assertEquals(ScheduleChange.PUBLISHED, scheduleChange(null, listOf(a)))
        assertNull(scheduleChange(listOf(a), null))
        assertNull(scheduleChange(listOf(a.copy(end = b.end)), listOf(b, a))) // the same window, split differently
        assertEquals(ScheduleChange.CHANGED, scheduleChange(listOf(a), listOf(a, b)))
    }
}
