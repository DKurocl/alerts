package ua.olex.alerts.relay

import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.FusedConfidence
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.confidence
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * What a target's route says about the home oblast, for a target outside it and at most [NEAR_KM] from its border: a report names a place
 * in the oblast ahead of it ([INTO]), its course misses the whole oblast by at least [AWAY_DEGREES] ([AWAY]), or neither ([UNCLEAR]).
 * Worked out here once per write of targets.json, so the phone only shows a word of the file it reads anyway.
 *
 * Checked on 76 recorded hours (2026-12-19 to 23, channels only, scripts/map/route_check.py; the table is in docs/map-handoff.md). Of the
 * targets whose end was seen, in the home oblast and four neighbouring ones, 67 of 76 with a named place ahead came in, 16 of 151 flying away
 * did all the same, and 52 of 183 unclear ones. More than half were never reported again, so no word is a promise. A course that merely
 * points at the oblast came true about every second time, so it stays [UNCLEAR].
 */
internal enum class HomeRoute {
    INTO, AWAY, UNCLEAR;

    companion object {
        const val NEAR_KM = 150.0
        const val AWAY_DEGREES = 60.0
        val FRESH: Duration = Duration.ofMinutes(15)
        private val moving = setOf(ThreatType.DRONE, ThreatType.JET_DRONE, ThreatType.MISSILE, ThreatType.RECON)

        /** Khmelnytskyi oblast. ROUTE_OBLAST measures the same rule on another oblast in a replay. */
        private val home by lazy { Outline.load(System.getenv("ROUTE_OBLAST") ?: "3") }

        fun of(target: FusedTarget, now: Instant, oblast: Outline = home): HomeRoute? {
            if (target.region || target.type !in moving || target.confidence() == FusedConfidence.LOW) return null
            if (Duration.between(target.updated, now) > FRESH) return null
            val fix = target.trail.lastOrNull()?.let { (lat, lon, _) -> lat to lon } ?: (target.lat to target.lon).takeIf { !target.approaching }
            val at = target.estimate ?: fix
            if ((at != null && oblast.inside(at.first, at.second)) || (fix != null && oblast.inside(fix.first, fix.second))) return null
            if (at != null && oblast.distance(at.first, at.second) > NEAR_KM) return null
            val ahead = if (target.approaching) target.lat to target.lon else target.destination?.let { d -> d.lat?.let { lat -> d.lon?.let { lon -> lat to lon } } }
            if (ahead != null && oblast.inside(ahead.first, ahead.second)) return INTO
            if (at == null) return null
            val course = target.heading ?: return UNCLEAR
            return if (oblast.miss(at.first, at.second, course) >= AWAY_DEGREES) AWAY else UNCLEAR
        }
    }
}

/** The outline of one oblast from the app's map (map.txt), on a flat plane of kilometres around its middle. */
internal class Outline(points: List<Pair<Double, Double>>) {
    private val lat0 = points.sumOf { it.first } / points.size
    private val lon0 = points.sumOf { it.second } / points.size
    private val kmPerLon = 111.32 * cos(Math.toRadians(lat0))
    private val xs = DoubleArray(points.size) { (points[it].second - lon0) * kmPerLon }
    private val ys = DoubleArray(points.size) { (points[it].first - lat0) * KM_PER_LAT }

    private inline fun edges(use: (x1: Double, y1: Double, x2: Double, y2: Double) -> Unit) {
        var last = xs.lastIndex
        for (i in xs.indices) { use(xs[last], ys[last], xs[i], ys[i]); last = i }
    }

    fun inside(lat: Double, lon: Double): Boolean {
        val x = (lon - lon0) * kmPerLon; val y = (lat - lat0) * KM_PER_LAT
        var within = false
        edges { x1, y1, x2, y2 -> if ((y1 > y) != (y2 > y) && x < (x2 - x1) * (y - y1) / (y2 - y1) + x1) within = !within }
        return within
    }

    /** Kilometres to the border. */
    fun distance(lat: Double, lon: Double): Double {
        val x = (lon - lon0) * kmPerLon; val y = (lat - lat0) * KM_PER_LAT
        var least = Double.MAX_VALUE
        edges { x1, y1, x2, y2 ->
            val dx = x2 - x1; val dy = y2 - y1; val length = dx * dx + dy * dy
            val t = if (length == 0.0) 0.0 else (((x - x1) * dx + (y - y1) * dy) / length).coerceIn(0.0, 1.0)
            least = minOf(least, hypot(x - x1 - t * dx, y - y1 - t * dy))
        }
        return least
    }

    /** By how many degrees a course from a point outside misses the oblast: negative when it points at it. */
    fun miss(lat: Double, lon: Double, course: Double): Double {
        val x = (lon - lon0) * kmPerLon; val y = (lat - lat0) * KM_PER_LAT
        val middle = Math.toDegrees(atan2(-x, -y))
        var low = 180.0; var high = -180.0
        for (i in xs.indices) {
            val side = turn(Math.toDegrees(atan2(xs[i] - x, ys[i] - y)) - middle)
            low = minOf(low, side); high = maxOf(high, side)
        }
        val way = turn(course - middle)
        return if (way in low..high) maxOf(low - way, way - high) else minOf(abs(turn(way - low)), abs(turn(way - high)))
    }

    private fun turn(degrees: Double): Double = ((degrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

    companion object {
        private const val KM_PER_LAT = 110.57

        /** The largest ring of the oblast with this alerts.in.ua uid; map.txt's first line says how its x and y were made (scripts/make_map.py). */
        fun load(uid: String): Outline = checkNotNull(Outline::class.java.getResourceAsStream("/map.txt")) { "Missing map.txt" }.bufferedReader().useLines { lines ->
            var scale = emptyMap<String, Double>()
            var ring = ""
            for (line in lines) {
                if (scale.isEmpty()) { scale = line.split(' ').drop(1).chunked(2).associate { it[0] to it[1].toDouble() }; continue }
                if (line.startsWith("O|$uid|")) line.substringAfterLast('|').let { if (it.length > ring.length) ring = it }
            }
            check(ring.isNotEmpty()) { "No outline of oblast $uid" }
            Outline(ring.split(' ').map { point ->
                val (x, y) = point.split(',').map(String::toDouble)
                scale.getValue("lat1") - y / scale.getValue("scale") to x / (scale.getValue("k") * scale.getValue("scale")) + scale.getValue("lon0")
            })
        }
    }
}
