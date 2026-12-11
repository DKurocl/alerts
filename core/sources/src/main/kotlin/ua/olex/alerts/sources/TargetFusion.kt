package ua.olex.alerts.sources

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.position
import java.time.Duration
import java.time.Instant

/**
 * One target (or one group flying together) as every channel that saw it describes it. [lat] and [lon] are where it was last placed:
 * the place a report says it is at, or, for a report that only names where it heads ([approaching]), that place. [region] when the reports
 * name only an oblast. [score] adds the weight of each channel that reported it in its own words in the last [Tracker.WINDOW].
 */
class FusedTarget(
    val id: String,
    val type: ThreatType,
    /** True when no report said what flies and the kind is a guess from the channels' context. */
    val typeGuessed: Boolean,
    val count: Int?,
    val lat: Double, val lon: Double,
    val place: String,
    val approaching: Boolean,
    val region: Boolean,
    /** The oblast's uid when the reports name only an oblast. */
    val oblast: String?,
    /** Degrees clockwise from north, from the reports or from the way it moved; null when nothing says. */
    val heading: Double?,
    val destination: ThreatPoint?,
    val firstSeen: Instant,
    val updated: Instant,
    val sources: List<String>,
    val score: Double,
    val official: Boolean,
    /** The places it was reported at, oldest first: (lat, lon, when). */
    val trail: List<Triple<Double, Double, Instant>>,
)

/** How sure the fused picture is of a target: the Air Force or several independent channels; one good channel; a hint. */
enum class FusedConfidence { HIGH, MEDIUM, LOW }

fun FusedTarget.confidence(): FusedConfidence = when {
    official || score >= 4.0 -> FusedConfidence.HIGH
    score >= 2.0 -> FusedConfidence.MEDIUM
    else -> FusedConfidence.LOW
}

/**
 * Folds the reports of many channels into targets, the way the people who watch these channels do: a report near where a known target of the
 * same kind could be by now is that target again; a copy of another channel's line adds nothing; a target nobody mentions for as long as its
 * kind flies is gone. A national aggregator alone is not shown: it is usually a copy, and counts only beside someone else.
 */
class Tracker(private val gazetteer: Gazetteer? = null) {
    private class Point(val lat: Double, val lon: Double, val at: Instant, val approaching: Boolean, val region: Boolean, val name: String, val oblast: String? = null)

    private class Track(val id: String, var type: ThreatType, var typed: Boolean, val first: Instant) {
        var count: Int? = null
        var countWeight = 0.0
        val points = ArrayList<Point>()
        var heading: Double? = null
        var destination: ThreatPoint? = null
        /** Every report that placed it: which channel, how weighty, the line's letters (a copy has the same) and when. */
        val reports = ArrayList<Contribution>()
        var updated: Instant = first
        /** The post that last placed it: two lines of one post are two targets ("1х на Петруші", "1х на Клубівку"). */
        var post = ""
        val last: Point get() = points.last()
    }

    private class Contribution(val channel: String, val kind: SourceKind, val fingerprint: String, val at: Instant)

    private val tracks = ArrayList<Track>()
    private var serial = 0

    /** Where a report puts its target, or null when it names no place on the map. */
    private fun placeOf(r: Report): Point? {
        val p = r.threat.position() ?: return null
        val lat = p.lat; val lon = p.lon
        if (lat != null && lon != null) return Point(lat, lon, r.at, p.role == PointRole.TO, false, p.name, p.oblast)
        val uid = p.uid ?: return null
        val c = gazetteer?.centreOf(uid) ?: return null
        return Point(c.second, c.first, r.at, p.role == PointRole.TO, true, p.name, uid)
    }

    private fun compatible(a: ThreatType, aTyped: Boolean, b: ThreatType?): Boolean = b == null || !aTyped || a == b ||
        // A drone and a jet drone are often told apart only later, and channels differ; missiles and bombs are not drones.
        (a in DRONES && b in DRONES)

    /** How far a target of this kind can be from where it was [since] ago, with room for how loosely places are named. */
    private fun reach(type: ThreatType, since: Duration, region: Boolean): Double {
        val kmh = when (type) { ThreatType.BALLISTIC, ThreatType.BOMB, ThreatType.AIRCRAFT -> 250; else -> type.kmh }
        return kmh * since.toMillis().coerceAtLeast(0) / 3_600_000.0 * 1.2 + (if (region) 140.0 else 30.0)
    }

    fun add(r: Report) {
        val place = placeOf(r) ?: return
        val life = Duration.ofMinutes(lifeOf(r.type ?: ThreatType.DRONE))
        val origin = r.threat.points.firstOrNull { it.role == PointRole.FROM && it.lat != null }
        fun near(lat: Double?, lon: Double?, km: Double) = lat != null && lon != null && Gazetteer.km(lon, lat, place.lon, place.lat) <= km
        // The same target when the report puts it where the target was (or anywhere in the oblast, for an oblast-wide report), where it was
        // heading, or names the target's last place as where it came from; or, within a few minutes, where it can have flown since.
        val candidates = tracks.filter { t ->
            if (Duration.between(t.updated, r.at) > life || !compatible(t.type, t.typed, r.type) || t.post == postOf(r)) return@filter false
            val since = Duration.between(t.last.at, r.at)
            val wide = t.last.region || place.region
            near(t.last.lat, t.last.lon, if (wide) 150.0 else SAME_KM) ||
                near(t.destination?.lat, t.destination?.lon, SAME_KM) ||
                (origin != null && Gazetteer.km(origin.lon!!, origin.lat!!, t.last.lon, t.last.lat) <= SAME_KM) ||
                (since <= Duration.ofMinutes(6) && near(t.last.lat, t.last.lon, minOf(reach(t.type, since, wide), 70.0)))
        }
        // The same place again, or the place it was heading to: the nearest such target. A region-wide report joins the newest one in it.
        val track = candidates.minByOrNull { t ->
            val d = Gazetteer.km(t.last.lon, t.last.lat, place.lon, place.lat)
            val dest = t.destination?.let { dp -> if (dp.lat != null && dp.lon != null) Gazetteer.km(dp.lon!!, dp.lat!!, place.lon, place.lat) else null }
            minOf(d, dest ?: d)
        } ?: Track("f" + (++serial), r.type ?: ThreatType.DRONE, r.type != null, r.at).also { tracks += it }
        if (!track.typed && r.type != null) { track.type = r.type; track.typed = true }
        // A region-wide report does not move a target already placed at a town in that region.
        val keepPlace = place.region && track.points.isNotEmpty() && !track.last.region && Duration.between(track.last.at, r.at) < Duration.ofMinutes(10)
        if (!keepPlace && (track.points.isEmpty() || r.at >= track.last.at)) {
            val before = track.points.lastOrNull()
            track.points += place
            if (before != null && !before.region && !place.region) bearing(before, place)?.let { track.heading = it }
        }
        r.threat.heading?.let { track.heading = it }
        r.threat.position()?.let { p -> r.threat.points.drop(r.threat.points.indexOf(p) + 1).firstOrNull { it.role == PointRole.TO && it.lat != null }?.let { track.destination = it } }
        if (place.approaching) track.destination = null
        track.reports += Contribution(r.channel.name, r.channel.kind, r.fingerprint, r.at)
        // The count from the weightiest channel that gave one.
        r.count?.let { c -> if (r.channel.kind.weight >= track.countWeight) { track.count = c; track.countWeight = r.channel.kind.weight } }
        if (r.at > track.updated) track.updated = r.at
        track.post = postOf(r)
    }

    private fun postOf(r: Report) = r.channel.name + "/" + r.threat.id.substringBefore('#')

    /**
     * The Air Force's all-clear for some kinds ("Відбій загрози балістики", "Відбій загрози БпЛА на Сумщині"): every target of those kinds
     * last reported before it, in the oblasts it names or anywhere when it names none, is gone.
     */
    fun standDown(s: ua.olex.alerts.model.StandDown) {
        tracks.removeAll { t -> t.type in s.types && t.updated < s.at && (s.oblasts.isEmpty() || t.last.oblast == null || t.last.oblast in s.oblasts) }
    }

    /** What the map should show at [now]: every target still alive and reported strongly enough. */
    fun snapshot(now: Instant): List<FusedTarget> {
        tracks.removeAll { Duration.between(it.updated, now) > Duration.ofMinutes(lifeOf(it.type)) }
        return tracks.mapNotNull { t ->
            t.reports.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(60) }
            // A line copied word for word by other channels is one source: the weightiest channel that posted it. A channel counts once.
            val recent = t.reports.filter { Duration.between(it.at, now) <= WINDOW }.groupBy { it.fingerprint }.values
                .map { copies -> copies.maxBy { it.kind.weight } }.associateBy { it.channel }
            val score = recent.values.sumOf { it.kind.weight }
            if (score < SHOWN) return@mapNotNull null
            val last = t.last
            FusedTarget(t.id, t.type, !t.typed, t.count, last.lat, last.lon, last.name, last.approaching, last.region, last.oblast, t.heading, t.destination,
                t.first, t.updated, recent.keys.sorted(), score, recent.values.any { it.kind == SourceKind.OFFICIAL },
                t.points.takeLast(6).map { Triple(it.lat, it.lon, it.at) })
        }.sortedByDescending { it.updated }
    }

    companion object {
        /** Two places within this distance are one place for a report written by a person watching a radar. */
        private const val SAME_KM = 30.0
        private val DRONES = setOf(ThreatType.DRONE, ThreatType.JET_DRONE, ThreatType.RECON)
        /** The sources that count toward a target's weight are those of the last quarter of an hour. */
        val WINDOW: Duration = Duration.ofMinutes(15)
        /** Below this a target is a hint, not shown: one aggregator alone (0.5). */
        const val SHOWN = 1.0

        /** How long a target lives without a new report: as [ThreatType.minutes], but a jet drone is tracked for longer than the channel's line lasts. */
        fun lifeOf(type: ThreatType): Long = when (type) { ThreatType.JET_DRONE -> 20; else -> type.minutes }

        private fun bearing(a: Point, b: Point): Double? {
            val dx = (b.lon - a.lon) * Math.cos(Math.toRadians((a.lat + b.lat) / 2)); val dy = b.lat - a.lat
            if (Math.hypot(dx, dy) < 0.05) return null
            return (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360
        }
    }
}
