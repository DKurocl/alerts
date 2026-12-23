package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.OblastRoute
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.RelayTargets
import java.time.Instant

class HomeRouteTest {
    private val now = Instant.parse("2026-12-23T18:00:00Z")
    private val oblast = Outline.load("3")
    private val berdychiv = 49.899 to 28.602

    private fun target(
        at: Pair<Double, Double> = berdychiv, heading: Double? = null, to: Pair<Double, Double>? = null, approaching: Boolean = false,
        type: ThreatType = ThreatType.JET_DRONE, score: Double = 3.0, minutes: Long = 2, region: Boolean = false,
        trail: List<Triple<Double, Double, Instant>> = if (approaching) emptyList() else listOf(Triple(at.first, at.second, now.minusSeconds(minutes * 60))),
        estimate: Pair<Double, Double>? = null,
    ) = FusedTarget("f1", type, false, null, at.first, at.second, "Place", approaching, region, null, heading,
        to?.let { ThreatPoint("Ahead", it.second, it.first, null, false, role = PointRole.TO) }, now.minusSeconds(600), now.minusSeconds(minutes * 60),
        listOf("a"), score, false, trail, estimate)

    @Test fun theOutlineIsKhmelnytskyiOblast() {
        assertTrue(oblast.inside(49.4229, 26.9871))
        assertTrue(oblast.inside(50.1822, 27.0636))
        assertFalse(oblast.inside(49.2331, 28.4682))
        assertFalse(oblast.inside(49.5535, 25.5948))
        assertEquals(0.0, Outline.load("4").distance(49.2331, 28.4682).coerceAtMost(0.0), 0.0)
        assertTrue(oblast.distance(berdychiv.first, berdychiv.second) in 20.0..90.0)
    }

    @Test fun aMissIsTheAngleToTheNearestEdgeAllTheWayRound() {
        // From the east the oblast lies west.
        assertTrue(oblast.miss(berdychiv.first, berdychiv.second, 265.0) < 0)
        assertTrue(oblast.miss(berdychiv.first, berdychiv.second, 85.0) > 90)
        for (course in 0..359) assertTrue(oblast.miss(berdychiv.first, berdychiv.second, course.toDouble()) <= 180)
        // North of it, its bearings straddle south, and a course past north stays away from both edges.
        assertTrue(oblast.miss(51.2, 27.0, 359.0) > 60 && oblast.miss(51.2, 27.0, 1.0) > 60)
        assertTrue(oblast.miss(51.2, 27.0, 180.0) < 0)
    }

    @Test fun onlyANamedPlaceSaysInto() {
        val shepetivka = 50.1822 to 27.0636
        assertEquals(HomeRoute.INTO, HomeRoute.of(target(to = shepetivka), now, oblast))
        // A place it is only said to head to, with no known position.
        assertEquals(HomeRoute.INTO, HomeRoute.of(target(at = shepetivka, approaching = true), now, oblast))
        // A course that points at the oblast came true every second time: not enough.
        assertEquals(HomeRoute.UNCLEAR, HomeRoute.of(target(heading = 265.0), now, oblast))
        assertEquals(HomeRoute.UNCLEAR, HomeRoute.of(target(), now, oblast))
        assertEquals(HomeRoute.AWAY, HomeRoute.of(target(heading = 85.0), now, oblast))
        // A named place in the oblast outranks a course away from it.
        assertEquals(HomeRoute.INTO, HomeRoute.of(target(heading = 85.0, to = shepetivka), now, oblast))
    }

    @Test fun nothingIsSaidInsideFarAwayOldWeakOrStill() {
        assertNull(HomeRoute.of(target(at = 49.4229 to 26.9871, heading = 90.0), now, oblast))
        assertNull(HomeRoute.of(target(heading = 265.0, estimate = 49.6 to 27.2), now, oblast))
        assertNull(HomeRoute.of(target(at = 49.99 to 36.23, heading = 270.0), now, oblast))
        assertNull(HomeRoute.of(target(heading = 85.0, minutes = 16), now, oblast))
        assertNull(HomeRoute.of(target(heading = 85.0, score = 1.0), now, oblast))
        assertNull(HomeRoute.of(target(heading = 85.0, type = ThreatType.BOMB), now, oblast))
        assertNull(HomeRoute.of(target(heading = 85.0, region = true), now, oblast))
        assertNull(HomeRoute.of(target(at = 49.99 to 36.23, approaching = true), now, oblast))
    }

    @Test fun thePhoneReadsTheWord() {
        val feed = RelayTargets.parse(json(listOf(target(heading = 85.0)), 92, 90, now))
        assertEquals(OblastRoute.AWAY, feed.threats.single().relay?.route)
        assertNull(RelayTargets.parse(json(listOf(target(at = 49.99 to 36.23, heading = 270.0)), 92, 90, now)).threats.single().relay?.route)
        assertEquals(HomeRoute.entries.map { it.name }, OblastRoute.entries.map { it.name })
        val newer = json(listOf(target(heading = 85.0)), 92, 90, now).replace("\"AWAY\"", "\"SIDEWAYS\"")
        assertNull(RelayTargets.parse(newer).threats.single().relay?.route)
    }
}
