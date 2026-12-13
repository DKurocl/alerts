package ua.olex.alerts.model

import java.io.File
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OblastsTest {
    private val square = "# width 100 height 100\nO|7|Left|0,0 50,0 50,100 0,100\nO|8|Right|50,0 100,0 100,100 50,100\nR|8|Small район|60,40 80,40 80,60 60,60\n"

    @Test fun parsesAndFindsTheRaionOrOblastUnderAPoint() {
        val map = UkraineMap.parse(square)
        assertEquals(100, map.width)
        assertEquals("7", map.at(10f, 10f)?.uid); assertEquals("8", map.at(90f, 50f)?.uid)
        assertEquals("8/Small район", map.at(70f, 50f)?.key) // the raion wins over the oblast under it
        assertNull(map.at(150f, 10f))
        assertEquals(listOf("Small район"), map.raionNames("8"))
    }

    @Test fun theBundledMapHasAllTwentySevenOblastsAndTheRaionsOfTheAlertFeed() {
        val map = UkraineMap.parse(File("src/main/assets/map.txt").takeIf { it.exists() }?.readText() ?: File("../../apps/alerts/src/main/assets/map.txt").readText())
        val uids = map.oblasts.map { it.uid }.toSet()
        assertEquals(setOf("29", "8", "4", "9", "28", "10", "11", "12", "13", "31", "14", "15", "16", "27", "17", "18", "19", "5", "30", "20", "21", "22", "23", "3", "24", "26", "25"), uids)
        assertEquals(126, map.raions.map { it.key }.toSet().size)
        assertEquals(listOf("Кам'янець-Подільський район", "Хмельницький район", "Шепетівський район"), map.raionNames("3"))
        val kh = map.oblasts.first { it.uid == "3" }
        assertTrue("Khmelnytskyi is left of centre", kh.xs.average() < map.width / 2.0)
        assertEquals("3", map.at(kh.xs.average().toFloat(), kh.ys.average().toFloat())?.uid)
        val crimea = map.oblasts.first { it.uid == "29" }
        assertTrue("Crimea is south", crimea.ys.average() > map.height / 2.0)
        val kyiv = map.oblasts.first { it.uid == "31" }
        assertEquals("31", map.at(kyiv.xs.average().toFloat(), kyiv.ys.average().toFloat())?.uid)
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

    @Test fun durationBinsClipBothEndsAndCountOverlappingTimeOnce() {
        val now = Instant.parse("2026-11-30T12:15:00Z")
        val stats = AlertStats.of(listOf(
            period("2026-11-30T11:55:00Z", null),
            period("2026-11-30T11:40:00Z", "2026-11-30T12:20:00Z"),
            period("2026-11-30T11:43:00Z", "2026-11-30T11:46:00Z"),
            period("2026-11-23T10:00:00Z", "2026-11-23T12:20:00Z"),
            period("2026-11-30T12:16:00Z", null),
            period("2026-11-30T10:00:00Z", "2026-11-30T10:00:00Z"),
        ), now, 7)
        assertEquals(4, stats.count)
        assertEquals(Duration.ofMinutes(40), stats.total)
        assertEquals(Duration.ofMinutes(35), stats.longest)
        assertEquals(Duration.ofMinutes(20), stats.timeByHour[13])
        assertEquals(Duration.ofMinutes(20), stats.timeByHour[14])
    }

    @Test fun localClockChangeSkipsOrRepeatsAnHourWithoutLosingMinutes() {
        fun transition(date: String) = AlertStats.of(
            listOf(period("${date}T00:30:00Z", null)), Instant.parse("${date}T01:30:00Z")
        )
        val spring = transition("2024-03-31")
        assertEquals(Duration.ZERO, spring.timeByHour[3])
        assertEquals(Duration.ofMinutes(30), spring.timeByHour[2])
        assertEquals(Duration.ofMinutes(30), spring.timeByHour[4])
        val autumn = transition("2024-10-27")
        assertEquals(Duration.ofHours(1), autumn.timeByHour[3])
        assertEquals(autumn.total, spring.total)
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
