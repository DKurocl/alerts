package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

/** One oblast outline in a 0..10000 square-ish space (see scripts/make_oblasts.py); Crimea or an oblast with islands can have several. */
class OblastOutline(val uid: String, val name: String, val points: List<Pair<Int, Int>>) {
    /** True when the point is inside the outline (even-odd rule). */
    fun contains(x: Float, y: Float): Boolean {
        var inside = false
        var j = points.lastIndex
        for (i in points.indices) {
            val (xi, yi) = points[i]; val (xj, yj) = points[j]
            if ((yi > y) != (yj > y) && x < (xj - xi).toFloat() * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

class OblastMap(val width: Int, val height: Int, val outlines: List<OblastOutline>) {
    /** The oblast under a point; later outlines win, so the small city shapes of Kyiv sit above the oblast around them. */
    fun at(x: Float, y: Float): OblastOutline? = outlines.lastOrNull { it.contains(x, y) }

    companion object {
        fun parse(text: String): OblastMap {
            var width = 0; var height = 0
            val outlines = mutableListOf<OblastOutline>()
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                if (line.startsWith("#")) {
                    val parts = line.removePrefix("#").trim().split(' ')
                    width = parts[parts.indexOf("width") + 1].toInt(); height = parts[parts.indexOf("height") + 1].toInt()
                    continue
                }
                val (uid, name, points) = line.split('|', limit = 3)
                outlines += OblastOutline(uid, name, points.split(' ').map { p -> p.split(',').let { it[0].toInt() to it[1].toInt() } })
            }
            require(width > 0 && height > 0 && outlines.isNotEmpty()) { "Oblast outlines are missing their size or shapes" }
            return OblastMap(width, height, outlines)
        }
    }
}

/** The last 30 days of alerts in one oblast, as the History screen counts them. */
data class AlertStats(val count: Int, val total: Duration, val longest: Duration, val longestStart: Instant?) {
    companion object {
        /** [periods] of the oblast; an alert still active counts until [now]. Alerts that began before the window count from its start. */
        fun of(periods: List<AirAlertPeriod>, now: Instant, days: Long = 30): AlertStats {
            val from = now.minus(Duration.ofDays(days))
            var total = Duration.ZERO; var longest = Duration.ZERO; var longestStart: Instant? = null; var count = 0
            for (p in periods) {
                val end = p.finishedAt ?: now
                if (end <= from) continue
                val start = maxOf(p.startedAt, from)
                val length = Duration.between(start, end).coerceAtLeast(Duration.ZERO)
                count++; total += length
                if (length > longest) { longest = length; longestStart = start }
            }
            return AlertStats(count, total, longest, longestStart)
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
