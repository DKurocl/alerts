package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

/**
 * One outer ring of an oblast or a raion in a 0..10000 space (see scripts/make_map.py). [raion] is null for an oblast outline.
 * Crimea, or an oblast with islands, has several rings.
 */
class MapOutline(val uid: String, val name: String, val raion: String?, val xs: IntArray, val ys: IntArray) {
    val key: String get() = if (raion == null) uid else "$uid/$raion"

    /** True when the point is inside the ring (even-odd rule). */
    fun contains(x: Float, y: Float): Boolean {
        var inside = false
        var j = xs.lastIndex
        for (i in xs.indices) {
            if ((ys[i] > y) != (ys[j] > y) && x < (xs[j] - xs[i]).toFloat() * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) inside = !inside
            j = i
        }
        return inside
    }
}

/** Ukraine as oblast outlines with the raions drawn over them; Kyiv and Sevastopol are oblasts with no raions. */
class UkraineMap(
    val width: Int, val height: Int, val oblasts: List<MapOutline>, val raions: List<MapOutline>,
    /** Longitude of the left edge, latitude of the top edge, map units per degree of latitude, and the longitude scale (cos 48.5 deg). */
    private val lon0: Double = 0.0, private val lat1: Double = 0.0, private val scale: Double = 1.0, private val k: Double = 1.0,
) {
    /** Where a place is on this map, from its longitude and latitude. */
    fun project(lon: Double, lat: Double): Pair<Float, Float> = (((lon - lon0) * k * scale).toFloat()) to (((lat1 - lat) * scale).toFloat())

    /** Map units in one kilometre on the ground (a degree of latitude is 111.2 km). */
    val unitsPerKm: Float get() = (scale / 111.2).toFloat()

    /** What is under a point: its raion, or else its oblast. */
    fun at(x: Float, y: Float): MapOutline? = raions.firstOrNull { it.contains(x, y) } ?: oblasts.lastOrNull { it.contains(x, y) }

    /** The oblast name for a uid (the first ring has it). */
    fun oblastName(uid: String): String? = oblasts.firstOrNull { it.uid == uid }?.name

    fun raionNames(uid: String): List<String> = raions.filter { it.uid == uid }.mapNotNull { it.raion }.distinct().sorted()

    companion object {
        fun parse(text: String): UkraineMap {
            var width = 0; var height = 0
            var lon0 = 0.0; var lat1 = 0.0; var scale = 1.0; var k = 1.0
            val oblasts = mutableListOf<MapOutline>(); val raions = mutableListOf<MapOutline>()
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                if (line.startsWith("#")) {
                    val parts = line.removePrefix("#").trim().split(' ')
                    width = parts[parts.indexOf("width") + 1].toInt(); height = parts[parts.indexOf("height") + 1].toInt()
                    fun number(name: String) = parts.indexOf(name).takeIf { it >= 0 }?.let { parts[it + 1].toDouble() }
                    lon0 = number("lon0") ?: lon0; lat1 = number("lat1") ?: lat1; scale = number("scale") ?: scale; k = number("k") ?: k
                    continue
                }
                val (kind, uid, name, points) = line.split('|', limit = 4)
                val pairs = points.split(' ')
                val xs = IntArray(pairs.size); val ys = IntArray(pairs.size)
                pairs.forEachIndexed { i, p -> val c = p.indexOf(','); xs[i] = p.substring(0, c).toInt(); ys[i] = p.substring(c + 1).toInt() }
                if (kind == "R") raions += MapOutline(uid, name, name, xs, ys) else oblasts += MapOutline(uid, name, null, xs, ys)
            }
            require(width > 0 && height > 0 && oblasts.isNotEmpty()) { "The map is missing its size or shapes" }
            return UkraineMap(width, height, oblasts, raions, lon0, lat1, scale, k)
        }
    }
}

/** Count individual records, but count each instant under alert only once, even across districts. */
data class AlertStats(
    val count: Int,
    val longest: Duration,
    val longestStart: Instant?,
    val timeByHour: List<Duration>,
) {
    val total: Duration = timeByHour.fold(Duration.ZERO, Duration::plus)

    companion object {
        fun of(periods: List<AirAlertPeriod>, now: Instant, days: Long = 30): AlertStats {
            val from = now.minus(Duration.ofDays(days))
            val hours = MutableList(24) { Duration.ZERO }
            var coveredUntil = from
            var longest = Duration.ZERO
            var longestStart: Instant? = null
            var count = 0
            for (p in periods.sortedBy { it.startedAt }) {
                val start = maxOf(p.startedAt, from)
                val end = minOf(p.finishedAt ?: now, now)
                if (start >= end) continue
                count++
                val length = Duration.between(start, end)
                if (length > longest) {
                    longest = length
                    longestStart = start
                }
                var cursor = maxOf(start, coveredUntil)
                while (cursor < end) {
                    // Advance in real time. Both occurrences of a repeated local hour share a bin.
                    val hour = cursor.atZone(outageZone).truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                    val next = minOf(end, hour.plusHours(1).toInstant())
                    hours[hour.hour] += Duration.between(cursor, next)
                    cursor = next
                }
                coveredUntil = maxOf(coveredUntil, end)
            }
            return AlertStats(count, longest, longestStart, hours)
        }
    }
}

/** How long the oblast's present state has lasted, from its alert history: since the open alert began, or since the last one ended. Null when history cannot say. */
fun stateSince(periods: List<AirAlertPeriod>, active: Boolean): Instant? =
    if (active) periods.filter { it.finishedAt == null }.minOfOrNull { it.startedAt }
    else periods.mapNotNull { it.finishedAt }.maxOrNull()

/** For each local hour of the day, how many alerts of the last [days] days were running during it. */
fun alertsByHour(periods: List<AirAlertPeriod>, now: Instant, zone: java.time.ZoneId = outageZone, days: Long = 30): IntArray {
    val counts = IntArray(24)
    val windowStart = now.minus(Duration.ofDays(days))
    for (p in periods) {
        val end = p.finishedAt ?: now
        if (end <= windowStart) continue
        var hour = maxOf(p.startedAt, windowStart).atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS)
        while (hour.toInstant() < end) { counts[hour.hour]++; hour = hour.plusHours(1) }
    }
    return counts
}
