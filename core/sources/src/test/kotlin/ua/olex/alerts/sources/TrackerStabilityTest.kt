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

    private fun at(channel: MonitorChannel, post: Int, type: ThreatType, seconds: Long, vararg points: ThreatPoint) =
        Report(channel, Threat("${channel.name}/$post", t0.plusSeconds(seconds), type, points.toList(), ""), type, null, "${channel.name}x$post")

    private fun to(lat: Double, lon: Double) = ThreatPoint("To", lon, lat, null, false, role = ua.olex.alerts.model.PointRole.TO)
    private fun town(lat: Double, lon: Double) = ThreatPoint("Town", lon, lat, null, false)
    private fun from(lat: Double, lon: Double) = ThreatPoint("From", lon, lat, null, true)

    @Test fun aDroneBehindAndADroneFlyingTowardsItToOneTownStayTwo() {
        // As near Novoukrainka and Bratske: one drone placed at A heading to C, another 50 km south flying north to C 10 minutes later.
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.DRONE, 0, from(48.317, 31.524), to(48.244, 31.409)))
        tracker.add(at(b, 3, ThreatType.JET_DRONE, 0, town(47.694, 31.851)))
        tracker.add(at(b, 4, ThreatType.JET_DRONE, 600, from(47.864, 31.579), to(48.244, 31.409)))
        val shown = tracker.snapshot(t0.plusSeconds(840))
        assertEquals(2, shown.size)
        // Neither route steps from the northern town down to the southern one.
        for (target in shown) assertTrue(target.trail.zipWithNext().none { (p, q) -> p.first > 48.2 && q.first < 47.9 })
    }

    @Test fun aTownBehindWhereADroneWasSaidToFlyIsAnotherDrone() {
        // As near Zaporizhzhia: a drone placed at Z heading north to D, then a drone at O, 55 km south-east of Z.
        val tracker = Tracker()
        // A jet drone could fly there in the time, so only the way it was said to fly tells them apart.
        tracker.add(at(a, 1, ThreatType.JET_DRONE, 0, from(47.843, 35.168), to(48.466, 35.007)))
        tracker.add(at(b, 3, ThreatType.JET_DRONE, 600, town(47.568, 35.784)))
        assertEquals(2, tracker.snapshot(t0.plusSeconds(620)).size)
    }

    @Test fun anOldGuessStaysAheadInsteadOfFallingBackToTheLastTown() {
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.DRONE, 0, from(49.0, 30.0), to(49.0, 31.5)))
        val early = requireNotNull(tracker.snapshot(t0.plusSeconds(600)).single().estimate)
        // Past 12 minutes and still shown (a report counts for 15).
        val late = requireNotNull(tracker.snapshot(t0.plusSeconds(840)).single().estimate)
        assertTrue(early.second > 30.2)
        assertTrue(late.second >= early.second)
    }

    @Test fun aTargetPlacedOnlyInOneOblastDoesNotTakeATownInAnother() {
        // As near Zaporizhzhia and Kharkiv: a target placed only by an oblast-wide post in the Donetsk oblast, then a post about a town in
        // the Kharkiv oblast 100 km from that oblast's middle. Two targets.
        val t = Tracker(Gazetteer(listOf(ua.olex.alerts.model.Place("Centre", 37.6887, 48.1345, "28"))))
        t.add(at(a, 1, ThreatType.JET_DRONE, 0, ThreatPoint("Oblast", null, null, "28", false)))
        t.add(at(b, 2, ThreatType.JET_DRONE, 60, ThreatPoint("Town", 37.0, 48.9, null, false, oblast = "22")))
        assertEquals(2, t.snapshot(t0.plusSeconds(90)).size)
    }

    @Test fun anOblastWidePostNeitherMovesNorKeepsAliveATargetPlacedAtATown() {
        // As over the Kharkiv oblast on 2026-12-19: "drones over the oblast" every few minutes kept a mark at a town it had left.
        val t = Tracker(Gazetteer(listOf(ua.olex.alerts.model.Place("Centre", 36.49, 49.69, "22"))))
        t.add(at(a, 1, ThreatType.DRONE, 0, ThreatPoint("Town", 36.55, 48.86, null, false, oblast = "22")))
        for (k in 1..5) t.add(at(b, 1 + k, ThreatType.DRONE, k * 600L, ThreatPoint("Oblast", null, null, "22", false)))
        val shown = t.snapshot(t0.plusSeconds(3000))
        // The town mark ended with its life (40 minutes for a drone): no shown target still carries the town on its route.
        assertTrue(shown.none { it.trail.isNotEmpty() })
    }

    @Test fun aPostAboutWhereATargetHeadsDoesNotJoinATargetLastPlacedLongAgo() {
        // As on 2026-12-19: a drone placed once and then twenty minutes of "heading to Dnipro" posts from every channel.
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.DRONE, 0, from(49.718, 36.934), to(48.531, 34.876)))
        for (k in 1..5) tracker.add(at(b, 1 + k, ThreatType.DRONE, k * 600L, to(48.466, 35.007)))
        // Fifty minutes after its only place, the old mark is not kept on the map by the posts: what is shown is a target known only by
        // where it heads.
        assertTrue(tracker.snapshot(t0.plusSeconds(3010)).none { it.trail.isNotEmpty() })
    }

    @Test fun aGuessedPassIsStampedWhenTheTargetCouldHaveGotThere() {
        // As near Berezna: "heading to B", then two minutes later "heading to C"; the pass at B was when a jet drone could reach it.
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.JET_DRONE, 0, from(51.571, 31.784), to(51.526, 31.712)))
        tracker.add(at(a, 2, ThreatType.JET_DRONE, 600, to(51.328, 31.681)))
        val pass = tracker.snapshot(t0.plusSeconds(610)).single().trail.single { it.first == 51.526 }
        assertTrue(pass.third < t0.plusSeconds(120))
    }

    @Test fun aJetDroneReportedAgainFurtherAlongItsWayAfterAQuietStretchStaysOneTarget() {
        // As on the night to Dec 21: a jet drone flying west, no report for 25 minutes (longer than its 20-minute life), then a post 120 km
        // further west. Joining it keeps one mark with one route; a new mark would count the drone twice.
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.JET_DRONE, 0, town(49.0, 34.0)))
        tracker.add(at(a, 2, ThreatType.JET_DRONE, 120, town(49.0, 33.8)))
        tracker.snapshot(t0.plusSeconds(1500))
        tracker.add(at(b, 3, ThreatType.JET_DRONE, 1620, town(49.0, 32.2)))
        val shown = tracker.snapshot(t0.plusSeconds(1630))
        assertEquals(1, shown.size)
        assertEquals(3, shown.single().trail.size)
    }

    @Test fun aJetDroneReportedBehindItsWayAfterAQuietStretchIsAnotherTarget() {
        val tracker = Tracker()
        tracker.add(at(a, 1, ThreatType.JET_DRONE, 0, town(49.0, 34.0)))
        tracker.add(at(a, 2, ThreatType.JET_DRONE, 120, town(49.0, 33.8)))
        tracker.snapshot(t0.plusSeconds(1500))
        tracker.add(at(b, 3, ThreatType.JET_DRONE, 1620, town(49.0, 35.0)))
        assertEquals(1, tracker.snapshot(t0.plusSeconds(1630)).single().trail.size)
    }
}
