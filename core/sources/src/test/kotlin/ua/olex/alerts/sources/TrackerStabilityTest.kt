package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import java.time.Instant

/** Cases measured on live data on 2026-12-22: marks that jumped between two groups and courses that pointed backwards. */
class TrackerStabilityTest {
    private val t0 = Instant.parse("2026-12-22T02:30:00Z")
    private val a = MonitorChannel("channelA", SourceKind.REGIONAL, setOf("22"))
    private val b = MonitorChannel("channelB", SourceKind.REGIONAL, setOf("22"))

    private fun report(channel: MonitorChannel, post: Int, lat: Double, lon: Double, seconds: Long, heading: Double? = null) =
        Report(channel, Threat("${channel.name}/$post", t0.plusSeconds(seconds), ThreatType.JET_DRONE,
            listOf(ThreatPoint("P$post", lon, lat, null, false)), "", heading), ThreatType.JET_DRONE, null, "${channel.name}$post")

    @Test fun twoGroupsReportedInTurnStayTwoAndNeitherJumps() {
        val tracker = Tracker()
        // Two groups 20 km apart, each reported every minute by its own channel, as near Kharkiv that night.
        for (minute in 0L..6L) {
            tracker.add(report(a, (minute * 2).toInt(), 49.51, 36.56 + minute * 0.01, minute * 60))
            tracker.add(report(b, (minute * 2 + 1).toInt(), 49.46, 36.84 + minute * 0.01, minute * 60 + 20))
        }
        val shown = tracker.snapshot(t0.plusSeconds(400))
        assertEquals(2, shown.size)
        // Each route stays on its own side: no step back and forth between the groups.
        for (target in shown) {
            val lons = target.trail.map { it.second }
            assertTrue(lons.max() - lons.min() < 0.15)
        }
    }

    @Test fun aLateReportOfAnEarlierPlaceNeitherMovesTheMarkNorTurnsTheCourse() {
        val tracker = Tracker()
        tracker.add(report(a, 1, 49.0, 30.0, 0))
        tracker.add(report(a, 2, 49.0, 30.2, 120))
        tracker.add(report(a, 3, 49.0, 30.4, 240))
        // A slower channel posts the first place again a minute later.
        tracker.add(report(b, 4, 49.0, 30.0, 300))
        val target = tracker.snapshot(t0.plusSeconds(310)).single()
        assertEquals(30.4, target.lon, 0.001)
        val course = requireNotNull(target.heading)
        assertTrue(course in 60.0..120.0)
        assertTrue(Gazetteer.km(30.0, 49.0, target.lon, target.lat) > 25)
    }

    @Test fun aRepeatedOriginDoesNotPullTheMarkBack() {
        val tracker = Tracker()
        fun leg(post: Int, seconds: Long) =
            Report(a, Threat("channelA/$post", t0.plusSeconds(seconds), ThreatType.JET_DRONE, listOf(
                ThreatPoint("From", 31.55, 46.62, null, true),
                ThreatPoint("To", 31.10, 46.28, null, false, role = ua.olex.alerts.model.PointRole.TO)), ""), ThreatType.JET_DRONE, null, "leg$post")
        tracker.add(leg(1, 0))
        tracker.add(report(b, 2, 46.45, 31.32, 180))
        // The same "from A to B" again: the target has flown on, A is behind it.
        tracker.add(leg(3, 240))
        val target = tracker.snapshot(t0.plusSeconds(250)).single()
        assertTrue(target.lat < 46.5)
    }

    @Test fun bombsAtTwoTownsAreTwoBombs() {
        val tracker = Tracker()
        fun bomb(post: Int, lat: Double, lon: Double, seconds: Long) = Report(a, Threat("channelA/$post", t0.plusSeconds(seconds), ThreatType.BOMB,
            listOf(ThreatPoint("B$post", lon, lat, null, false)), ""), ThreatType.BOMB, null, "bomb$post")
        tracker.add(bomb(1, 47.71, 35.62, 0))
        tracker.add(bomb(2, 47.57, 35.78, 60))
        assertEquals(2, tracker.snapshot(t0.plusSeconds(70)).size)
    }
}
