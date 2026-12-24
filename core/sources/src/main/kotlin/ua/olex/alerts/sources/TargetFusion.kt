package ua.olex.alerts.sources

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.position
import java.time.Duration
import java.time.Instant

/**
 * One target (or one group flying together) followed from report to report. [lat] and [lon] are where the last report placed it: a place it
 * was at or passed, or, when the newest report only names where it heads ([approaching]), that place. [region] when the reports name only
 * an oblast. [score] adds the weight of each channel that reported it in its own words in the last [Tracker.WINDOW]. [trail] is its route:
 * every place a report put it, oldest first.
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
    /** Where it can be by now (lat, lon): flown on from its last place along its way at its speed; null when nothing says where it goes. */
    val estimate: Pair<Double, Double>? = null,
    /** The speed a provider measured, km/h; null when only the kind's usual speed is known. */
    val speedKmh: Double? = null,
)

/** How sure the fused picture is of a target: the Air Force or several independent channels; one good channel; a hint. */
enum class FusedConfidence { HIGH, MEDIUM, LOW }

fun FusedTarget.confidence(): FusedConfidence = when {
    // One channel and no word of what flies: on four recorded nights (2026-12-19 to 23) 16 of 18 such marks were news (a road accident
    // on Stepan Bandera avenue, the weather in Nizhyn, a record set in Chortkiv). A second channel or a named kind shows it.
    typeGuessed && sources.size <= 1 && !official -> FusedConfidence.LOW
    official || score >= 4.0 -> FusedConfidence.HIGH
    score >= 2.0 -> FusedConfidence.MEDIUM
    else -> FusedConfidence.LOW
}

/**
 * Follows targets from report to report, as the people who watch these channels do. Each target keeps its route (the places reports put it
 * at) and where it heads. A new report is the same target when it puts it where the target can be by now (flown on from its last place
 * towards where it heads, at its kind's speed), where it already was a few minutes ago (a channel that posts late), where it was heading,
 * or names its last place as where it came from; then it adds a source and, if it is news, a step of the route. Two targets that turn out to
 * fly together (close, the same way or to the same place, reported by different posts) become one, keeping both routes and the larger count.
 * Lines of one post are never one target: a list names each target once. A copy of another channel's line adds no weight; a national
 * aggregator alone is not shown; a target nobody mentions for as long as its kind flies is gone.
 */
class Tracker(private val gazetteer: Gazetteer? = null) {
    /** Each decision in words, for the offline replay that checks the tracker against recorded posts; null in the relay. */
    var trace: ((String) -> Unit)? = null
    private var lastWhy = ""
    private var why = ""
    /** A place a report put the target at ([approaching] false), or the place a report said it heads to ([approaching] true). */
    private class Point(val lat: Double, val lon: Double, val at: Instant, val approaching: Boolean, val region: Boolean, val name: String, val oblast: String? = null)

    private class Contribution(val channel: String, val kind: SourceKind, val fingerprint: String, val at: Instant)

    private class Track(val id: String, var type: ThreatType, var typed: Boolean, var first: Instant) {
        var count: Int? = null
        var countWeight = 0.0
        /** The places it was at or passed, oldest first. */
        val fixes = ArrayList<Point>()
        /** Where the newest report on its way said it heads. */
        var destination: Point? = null
        var heading: Double? = null
        /** Provider track ids that follow this target ("neptun:trk_1a2b"). */
        val keys = HashSet<String>()
        /** The speed a provider measured, km/h. */
        var speedKmh: Double? = null
        /** The course a provider measured, and when. */
        var providerHeading: Double? = null
        var providerAt: Instant? = null
        val reports = ArrayList<Contribution>()
        /** The posts that placed it, with where: two lines of one post at two places are two targets. */
        val posts = HashMap<String, Point>()
        var updated: Instant = first
        val lastFix: Point? get() = fixes.lastOrNull()
        /** What the map shows: the newer of its last place and the place it heads to. */
        val shown: Point get() = listOfNotNull(lastFix, destination).maxBy { it.at }
    }

    /** How the tracker decided, for the relay's log and the lab: new targets, reports that confirmed a place passed, targets joined. */
    class Stats {
        var created = 0; var moved = 0; var confirmedLate = 0; var joined = 0
        override fun toString() = "created=$created moved=$moved confirmedLate=$confirmedLate joined=$joined"
    }
    val stats = Stats()

    private val tracks = ArrayList<Track>()
    /** Tracks that ended in the last two lives of their kind, for a report further along their way. */
    private val ended = ArrayList<Track>()
    private var serial = 0

    private fun pointOf(p: ThreatPoint, at: Instant): Point? {
        val lat = p.lat; val lon = p.lon
        if (lat != null && lon != null) return Point(lat, lon, at, p.role == PointRole.TO, false, p.name, p.oblast)
        val uid = p.uid ?: return null
        val c = gazetteer?.centreOf(uid) ?: return null
        return Point(c.second, c.first, at, p.role == PointRole.TO, true, p.name, uid)
    }

    private fun compatible(a: ThreatType, aTyped: Boolean, b: ThreatType?, bTyped: Boolean = true): Boolean =
        b == null || !aTyped || !bTyped || a == b ||
            // A drone and a jet drone are often told apart only later, and channels differ; missiles and bombs are not drones.
            (a in DRONES && b in DRONES)

    private fun speedOf(type: ThreatType): Double = when (type) { ThreatType.BALLISTIC, ThreatType.BOMB, ThreatType.AIRCRAFT -> 250.0; else -> type.kmh.toDouble() }

    /** A measured speed wins over the kind's usual one, within what the kind can fly. */
    private fun speedOf(t: Track): Double = t.speedKmh?.takeIf { it > 0 && t.type in MOVING }?.coerceAtMost(speedOf(t.type) * 1.5) ?: speedOf(t.type)

    /**
     * Where the target can be at [at]: its last place, flown on towards where it heads (or along its heading) at its kind's speed, for at most
     * 20 minutes and never past the place it heads to; the place it heads to when no report placed it yet.
     */
    private fun predicted(t: Track, at: Instant): Pair<Double, Double> {
        val fix = t.lastFix ?: return t.destination!!.let { it.lat to it.lon }
        // Guided bombs fall where they are dropped: measured on a recorded night (2026-12-19), flying a bomb on along its course put the
        // next bomb at the same town 4 km away out of reach, and the map showed two marks at one place.
        if (t.type == ThreatType.BOMB) return fix.lat to fix.lon
        val minutes = (Duration.between(fix.at, at).toMillis() / 60_000.0).coerceIn(0.0, 20.0)
        val reach = speedOf(t) * minutes / 60.0
        val dest = t.destination?.takeIf { it.at >= fix.at }
        if (dest != null) {
            val total = Gazetteer.km(fix.lon, fix.lat, dest.lon, dest.lat)
            if (total < 1) return dest.lat to dest.lon
            val f = minOf(1.0, reach / total)
            return (fix.lat + (dest.lat - fix.lat) * f) to (fix.lon + (dest.lon - fix.lon) * f)
        }
        val h = t.heading ?: return fix.lat to fix.lon
        val dLat = reach * Math.cos(Math.toRadians(h)) / 111.0
        val dLon = reach * Math.sin(Math.toRadians(h)) / (111.0 * Math.cos(Math.toRadians(fix.lat)))
        return (fix.lat + dLat) to (fix.lon + dLon)
    }

    private fun km(a: Pair<Double, Double>, lat: Double, lon: Double) = Gazetteer.km(a.second, a.first, lon, lat)

    /** How badly a report fits a target, in kilometres; null when it does not fit at all. Also whether it only confirms a place passed. */
    private fun fit(t: Track, place: Point, origin: Point?, heading: Double?, r: Report): Pair<Double, Boolean>? {
        val life = Duration.ofMinutes(lifeOf(t.type))
        if (Duration.between(t.updated, r.at) > life || !compatible(t.type, t.typed, r.type)) return null
        // Two tracks a provider keeps apart stay apart.
        if (r.key != null && t.keys.any { it != r.key && it.substringBefore(':') == r.key.substringBefore(':') }) return null
        if (t.posts[postOf(r)]?.let { Gazetteer.km(it.lon, it.lat, place.lon, place.lat) > POST_KM } == true) return null
        // A target last placed only by an oblast-wide post may be anywhere in that oblast, but not in another one. Measured on live data
        // (2026-12-22): a drone near Zaporizhzhia, said to head to the Donetsk oblast, took a town in the Kharkiv oblast 130 km away.
        // Measured on a recorded night (2026-12-19): a target with an oblast-wide place took every post within 150 km of the oblast's
        // middle, and one mark carried drones across the Kharkiv and Dnipro oblasts for four hours. So an oblast-wide post fits a target
        // placed in that oblast, and a target placed at a town keeps the usual reach from its town.
        val town = t.fixes.lastOrNull { !it.region }
        val wide = if (place.region) town?.oblast == null || place.oblast == null || town.oblast == place.oblast
            else town == null && t.shown.region && (place.oblast == null || t.shown.oblast == null || place.oblast == t.shown.oblast)
        if (place.region && !wide) return null
        // Guided bombs fall near where they are dropped: reports of bombs at two towns are two bombs, not one flying between them.
        val gate = if (wide) 150.0 else if (t.type == ThreatType.BOMB) BOMB_KM else SAME_KM
        val now = predicted(t, r.at)
        val costs = ArrayList<Pair<Double, Boolean>>()
        val labels = ArrayList<String>()
        fun cost(km: Double, late: Boolean, label: String) { costs += km to late; labels += label }
        if (!place.approaching) {
            cost(km(now, place.lat, place.lon), false, "near")
            // The place it was last reported at, again: measured on a recorded night (2026-12-19), a channel posting the same village
            // four minutes later started a second mark there, because the first had been flown on towards the place it heads to.
            t.lastFix?.takeIf { !it.region && Duration.between(it.at, r.at) <= WINDOW }?.let { f ->
                Gazetteer.km(f.lon, f.lat, place.lon, place.lat).takeIf { it <= 3 }?.let { cost(it, false, "same-place") } }
            // A channel that posts late puts it where it already was: a source, not a step back.
            t.fixes.filter { Duration.between(it.at, r.at) <= LATE }.dropLast(1).forEach { f ->
                cost(Gazetteer.km(f.lon, f.lat, place.lon, place.lat), true, "passed")
            }
            t.destination?.let { d -> cost(Gazetteer.km(d.lon, d.lat, place.lon, place.lat), false, "at-destination") }
        } else {
            // Where a target heads says nothing of which target it is once its last place is old. Measured on a recorded night (2026-12-19):
            // a drone last placed 20 to 120 minutes earlier took every "heading to Dnipro" post of the night, and its mark stayed at that
            // place for two hours. Such posts go to a target placed recently, or to one known only by where it heads.
            // Old means past the kind's life (40 minutes for a drone, 20 for a jet drone): a quarter of an hour split one drone into
            // several marks on the same night.
            val stale = t.lastFix?.let { Duration.between(it.at, r.at) > Duration.ofMinutes(lifeOf(t.type)) } == true
            if (stale) return null
            t.destination?.let { d -> cost(Gazetteer.km(d.lon, d.lat, place.lon, place.lat), false, "same-destination") }
            // Heading to where it already is: a channel a step behind.
            cost(km(now, place.lat, place.lon) + 5, false, "heading-to-here")
            // A new place it heads to that lies ahead on its way.
            val bearingTo = bearing(now.first, now.second, place.lat, place.lon)
            val along = t.heading ?: t.destination?.let { d -> bearing(now.first, now.second, d.lat, d.lon) }
            if (bearingTo != null && along != null && angle(bearingTo, along) <= 45 && km(now, place.lat, place.lon) <= 150)
                cost(20.0 + angle(bearingTo, along) / 3, false, "ahead")
        }
        origin?.let { o -> cost(km(now, o.lat, o.lon), false, "origin-near"); t.lastFix?.let { f -> cost(Gazetteer.km(f.lon, f.lat, o.lon, o.lat), false, "origin-at-fix") } }
        // No way known yet: it may have flown anywhere within its reach since its last place, at a cost for the guess.
        val fix = t.lastFix
        if (fix != null && t.heading == null && t.destination == null && !wide) {
            val minutes = Duration.between(fix.at, r.at).toMillis() / 60_000.0
            if (minutes in 0.0..15.0) {
                val d = Gazetteer.km(fix.lon, fix.lat, place.lon, place.lat)
                if (d <= 90) cost(maxOf(0.0, d - speedOf(t) * minutes / 60.0) + 15.0, false, "reach")
            }
        }
        // A report's own heading that points another way makes the fit worse.
        val penalty = if (heading != null && t.heading != null && angle(heading, t.heading!!) > 90) 15.0 else 0.0
        // A move it cannot have flown since its last place is another target, or a late channel confirming a place it passed.
        val last = t.lastFix
        val reachable = last == null || wide || place.approaching || Gazetteer.km(last.lon, last.lat, place.lon, place.lat) <=
            speedOf(t) * maxOf(0.0, Duration.between(last.at, r.at).toMillis() / 3_600_000.0) * 1.3 + 15
        // A town behind the way it flies, well back from its last town, is another target (or a place it passed, which a late post confirms).
        // Measured on live data (2026-12-22): a drone flying from Zaporizhzhia to Dnipro, last placed by an oblast-wide post, took a new
        // drone at Orikhiv 40 minutes later, and its mark turned around and flew east.
        // The way it was last said to fly: towards the newest place it heads to, else its course.
        val way = town?.let { f -> t.destination?.takeIf { it.at >= f.at && !it.region }?.let { d -> bearing(f.lat, f.lon, d.lat, d.lon) } } ?: t.heading
        val behind = !place.approaching && !place.region && town != null && way != null &&
            Gazetteer.km(town.lon, town.lat, place.lon, place.lat) > 20 &&
            bearing(town.lat, town.lon, place.lat, place.lon)?.let { angle(it, way) > 120 } == true
        val allowed = costs.indices.filter { (reachable && !behind) || costs[it].second }
        val pick = allowed.minByOrNull { costs[it].first } ?: return null
        val best = costs[pick]
        if (trace != null) lastWhy = labels[pick] + (if (wide) " wide" else "")
        return if (best.first + penalty <= gate) (best.first + penalty) to best.second else null
    }

    fun add(r: Report) {
        val p = r.threat.position() ?: return
        val place = pointOf(p, r.at) ?: return
        val origin = r.threat.points.firstOrNull { it.role == PointRole.FROM && it.lat != null && it !== p }?.let { pointOf(it, r.at) }
        val ahead = r.threat.points.drop(r.threat.points.indexOf(p) + 1).firstOrNull { it.role == PointRole.TO && it.lat != null }?.let { pointOf(it, r.at) }
        // A provider's later report of its own track is that track, however far it moved.
        val keyed = r.key?.let { k -> tracks.firstOrNull { k in it.keys && Duration.between(it.updated, r.at) <= Duration.ofMinutes(lifeOf(it.type)) } }
        val chosen = if (keyed != null) keyed to (0.0 to false)
            else tracks.mapNotNull { t -> fit(t, place, origin, r.threat.heading, r)?.let { t to (it to lastWhy) } }.minByOrNull { it.second.first.first }
                ?.let { (t, fw) -> why = fw.second; t to fw.first }
            ?: if (place.region || r.key != null) null else revive(place, r)?.let { it to (0.0 to false) }
        val headingBefore = chosen?.first?.heading
        val track = chosen?.first ?: Track("f" + (++serial), r.type ?: ThreatType.DRONE, r.type != null, r.at).also { tracks += it; stats.created++ }
        val late = chosen?.second?.second == true
        if (!track.typed && r.type != null) { track.type = r.type; track.typed = true }
        if (late) stats.confirmedLate++
        else {
            if (place.approaching) {
                if (track.destination?.let { r.at >= it.at } != false) {
                    // A new place ahead: the old one, if it can be there by now, was on the way.
                    track.destination?.let { old ->
                        // Not an oblast: its centre is no place the target passed.
                        // And only where it can have flown since its last place: measured on a recorded night (2026-12-19), a guessed pass
                        // put a drone 28 km on in four minutes, and the next guess put it back.
                        val last = track.lastFix
                        val reachable = last == null || last.region || Gazetteer.km(last.lon, last.lat, old.lon, old.lat) <=
                            speedOf(track) * maxOf(0.0, Duration.between(last.at, r.at).toMillis() / 3_600_000.0) * 1.3 + 15
                        if (!old.region && reachable && Gazetteer.km(old.lon, old.lat, place.lon, place.lat) > 15 && km(predicted(track, r.at), old.lat, old.lon) <= SAME_KM)
                            // Passed when it could have got there, not when the next place was named: measured on a recorded night
                            // (2026-12-19), stamping the pass with the post's time put a jet drone 20 km on in under two minutes.
                            addFix(track, Point(old.lat, old.lon, passedAt(track, old, r.at), false, old.region, old.name, old.oblast))
                    }
                    track.destination = place
                }
                // "Від Новокиївки на Томаківку": it was at the place it came from, unless a report placed it since.
                // Only where it can be now: measured on live data (2026-12-22), a post repeating "від A на B" put the mark back at A each
                // time, and it jumped between A and where it had flown since.
                if (origin != null && track.lastFix?.let { it.at < r.at && km(predicted(track, r.at), origin.lat, origin.lon) <= 15 } != false &&
                    !origin.region) addFix(track, Point(origin.lat, origin.lon, r.at, false, false, origin.name, origin.oblast))
            } else {
                // A region-wide report does not move a target already placed at a town: the oblast's middle is no place it was at.
                val keep = place.region && track.fixes.any { !it.region }
                if (!keep) addFix(track, place)
                ahead?.let { if (track.destination?.let { d -> r.at >= d.at } != false) track.destination = it }
                // Arrived where it was heading: the next report will say where next.
                track.destination?.let { d -> if (d.at <= r.at && Gazetteer.km(d.lon, d.lat, place.lon, place.lat) <= 15 && ahead == null) track.destination = null }
            }
            if (chosen != null) stats.moved++
        }
        trace?.invoke("${r.at} ${r.channel.name} ${r.key ?: ""} ${r.type} ${place.name} (${"%.3f".format(place.lat)}, ${"%.3f".format(place.lon)})" +
            "${if (place.approaching) " heading to" else ""} -> ${track.id}${if (chosen == null) " new" else ""}${if (late) " late" else ""}${headingBefore?.let { " (course was ${it.toInt()})" } ?: ""}${if (keyed == null) chosen?.second?.first?.let { " cost ${it.toInt()}" } ?: "" else ""}${if (chosen != null) " ${why}" else ""}")
        r.key?.let { track.keys += it }
        if (!late) r.speedKmh?.let { track.speedKmh = it }
        // A compass word in a post ("курс на захід") is coarse and often about another target of the same post. Measured on live data
        // (2026-12-22), channel courses were wrong where they disagreed with the target's own route. A provider's measured course stands;
        // a stated one stands only when the route does not point another way.
        val stated = r.threat.heading
        if (stated != null && r.channel.kind == SourceKind.PROVIDER) { track.providerHeading = stated; track.providerAt = r.at }
        track.heading = courseOf(track, r.at, stated)
        track.reports += Contribution(r.channel.name, r.channel.kind, r.fingerprint, r.at)
        track.posts[postOf(r)] = place
        // The count from the weightiest channel that gave one.
        r.count?.let { c -> if (r.channel.kind.weight >= track.countWeight) { track.count = c; track.countWeight = r.channel.kind.weight } }
        // Nor does it keep such a target alive: "drones over the Kharkiv oblast" every 20 minutes kept a mark at a town it had left hours ago.
        if (r.at > track.updated && !(place.region && track.fixes.any { !it.region })) track.updated = r.at
    }

    /**
     * A track that ended (no report for its kind's life) and that this report continues: further along its way (within 30 degrees),
     * within its reach since its last place, of a kind it can be, at most two lives after that place. Measured on a recorded night
     * (2026-12-20 to 21): the Air Force counted 113 jet drones, the tracker started 232 jet drone tracks, and 104 of them ended where
     * another started within 100 km and 40 minutes further along the way: one drone, reported again after a quiet stretch, became two.
     */
    private fun revive(place: Point, r: Report): Track? {
        // Only a report that names what flies takes up a quiet track further along its way. Measured on a recorded night (2026-12-23): a
        // news post naming no target ("У Чорткові встановили рекорд") took up a jet drone last heading to Romaniv and drew it 200 km west.
        if (r.type == null) return null
        ended.removeAll { t -> t.lastFix?.let { Duration.between(it.at, r.at) > Duration.ofMinutes(2 * lifeOf(t.type)) } != false }
        // A jet drone keeps its track 30 minutes, but past 20 quiet minutes it is taken up only as one that ended: further along its way.
        val hidden = tracks.filter { t -> t.type == ThreatType.JET_DRONE && t.lastFix?.let { Duration.between(it.at, r.at) > QUIET_JET } == true }
        val best = (ended + hidden).mapNotNull { t ->
            val fix = t.lastFix?.takeIf { !it.region && it.at < r.at } ?: return@mapNotNull null
            if (!compatible(t.type, t.typed, r.type)) return@mapNotNull null
            val way = t.destination?.takeIf { it.at >= fix.at && !it.region }?.let { d -> bearing(fix.lat, fix.lon, d.lat, d.lon) } ?: t.heading
                ?: return@mapNotNull null
            val d = Gazetteer.km(fix.lon, fix.lat, place.lon, place.lat)
            // A place it heads to is ahead of it, so only the way it flies can be checked, and more strictly.
            val reach = speedOf(t) * Duration.between(fix.at, r.at).toMillis() / 3_600_000.0 * 1.3 + 15
            if (d < 10 || (!place.approaching && d > reach) || (place.approaching && d > 200)) return@mapNotNull null
            // A place it was heading to after its last fix bounds where it can be: it was between the fix and that place then. Measured on
            // a recorded night (2026-12-23): a jet drone last fixed near Chernihiv and heading to Dovbysh two minutes before was taken up at
            // Vorokhta, 290 km on, from a Mykolaiv channel's post, and drawn in the Carpathians while it flew on near Zhytomyr.
            val dest = t.destination?.takeIf { it.at > fix.at && !it.region }
            if (dest != null && Gazetteer.km(dest.lon, dest.lat, place.lon, place.lat) >
                Gazetteer.km(fix.lon, fix.lat, dest.lon, dest.lat) + speedOf(t) * Duration.between(dest.at, r.at).toMillis() / 3_600_000.0 * 1.3 + 15) return@mapNotNull null
            val off = bearing(fix.lat, fix.lon, place.lat, place.lon)?.let { angle(it, way) } ?: return@mapNotNull null
            if (off > (if (place.approaching) 20 else 30)) null else t to off
        }.minByOrNull { it.second }?.first ?: return null
        if (ended.remove(best)) tracks += best
        // Its way now is the way it flew across the quiet stretch.
        if (!place.approaching) best.lastFix?.let { f -> bearing(f.lat, f.lon, place.lat, place.lon)?.let { best.heading = it } }
        best.providerAt = null
        if (trace != null) why = "revived"
        return best
    }

    /** When a target that flies at its speed from its last place reaches [p], at the latest [by]. */
    private fun passedAt(t: Track, p: Point, by: Instant): Instant {
        val last = t.lastFix?.takeIf { !it.region } ?: return by
        val hours = Gazetteer.km(last.lon, last.lat, p.lon, p.lat) / speedOf(t)
        return last.at.plusMillis((hours * 3_600_000).toLong()).takeIf { it < by } ?: by
    }

    private fun addFix(t: Track, p: Point) {
        val last = t.lastFix
        if (last != null && p.at < last.at) return
        // The same place again moves nothing: it is a confirmation.
        if (last != null && Gazetteer.km(last.lon, last.lat, p.lon, p.lat) < 3) return
        t.fixes += p
        if (t.fixes.size > MAX_ROUTE) t.fixes.removeAt(0)
    }

    /**
     * The course shown, best evidence first: a provider's measured course of the last 3 minutes, the target's own recent route, the way
     * from its last place to where a report says it heads, then a compass word from a post.
     */
    private fun courseOf(t: Track, at: Instant, stated: Double?): Double? {
        t.providerAt?.takeIf { Duration.between(it, at) <= Duration.ofMinutes(3) }?.let { return t.providerHeading }
        routeWay(t)?.let { return it }
        val fix = t.lastFix
        val dest = t.destination
        if (fix != null && dest != null && dest.at >= fix.at) bearing(fix.lat, fix.lon, dest.lat, dest.lon)?.let { return it }
        return stated ?: t.heading
    }

    /** The way its recent route goes: from a place at least 8 km before its last one, both in the last quarter of an hour. */
    private fun routeWay(t: Track): Double? {
        val last = t.lastFix ?: return null
        if (last.region) return null
        val before = t.fixes.dropLast(1).lastOrNull {
            !it.region && Duration.between(it.at, last.at) <= WINDOW && Gazetteer.km(it.lon, it.lat, last.lon, last.lat) >= 8
        } ?: return null
        return bearing(before.lat, before.lon, last.lat, last.lon)
    }

    /** The way it flies: from the place before to the last one (at least 8 km apart), else from its last place to where it heads. */
    private fun headingOf(t: Track): Double? {
        val last = t.lastFix
        val dest = t.destination
        if (last != null && dest != null && dest.at >= last.at) bearing(last.lat, last.lon, dest.lat, dest.lon)?.let { return it }
        if (last == null) return null
        val before = t.fixes.dropLast(1).lastOrNull { !it.region && Gazetteer.km(it.lon, it.lat, last.lon, last.lat) >= 8 } ?: return null
        return bearing(before.lat, before.lon, last.lat, last.lon)
    }

    /**
     * Two targets that fly together are one: both alive and of one kind, within [TOGETHER_KM] of each other
     * where they are by now, and heading the same way (within 40 degrees) or to the same place, or sitting at the same place with no way known.
     */
    private fun join(now: Instant) {
        var i = 0
        while (i < tracks.size) {
            val a = tracks[i]
            var j = i + 1
            while (j < tracks.size) {
                val b = tracks[j]
                if (together(a, b, now)) {
                    trace?.invoke("$now join ${b.id} into ${a.id}")
                    absorb(a, b, distinct(a, b))
                    tracks.removeAt(j)
                    stats.joined++
                } else j++
            }
            i++
        }
    }

    private fun together(a: Track, b: Track, now: Instant): Boolean {
        if (!compatible(a.type, a.typed, b.type, b.typed)) return false
        if (Duration.between(a.updated, now) > Duration.ofMinutes(10) || Duration.between(b.updated, now) > Duration.ofMinutes(10)) return false
        if (a.shown.region || b.shown.region) return false
        // A provider that keeps two tracks apart knows they are two.
        if (a.keys.any { ka -> b.keys.any { kb -> ka != kb && ka.substringBefore(':') == kb.substringBefore(':') } }) return false
        // Both seen in the last 3 minutes at places more than 10 km apart: two groups, not one. Measured on live data (2026-12-22): joining
        // them made one mark jump back and forth between the groups each minute and turned its route backwards.
        val fa = a.lastFix; val fb = b.lastFix
        if (fa != null && fb != null && !fa.region && !fb.region && Duration.between(fa.at, now) <= Duration.ofMinutes(3) &&
            Duration.between(fb.at, now) <= Duration.ofMinutes(3) && Gazetteer.km(fa.lon, fa.lat, fb.lon, fb.lat) > 10) return false
        // Joined, the mark steps from the older last place to the newer one. Measured on live data (2026-12-22): a drone last placed at
        // Novoukrainka and a jet drone flying north from Bratske were joined for heading to one town, and the mark jumped 50 km south and back.
        // A step of more than 10 km against the way the newer one flies is two targets.
        if (fa != null && fb != null && !fa.region && !fb.region) {
            val (old, new, newer) = if (fa.at <= fb.at) Triple(fa, fb, b) else Triple(fb, fa, a)
            val course = newer.heading
            val way = bearing(old.lat, old.lon, new.lat, new.lon)
            if (course != null && way != null && Gazetteer.km(old.lon, old.lat, new.lon, new.lat) > 10 && angle(way, course) > 90) return false
        }
        val pa = predicted(a, now); val pb = predicted(b, now)
        if (km(pa, pb.first, pb.second) > TOGETHER_KM) return false
        val da = a.destination; val db = b.destination
        if (da != null && db != null && Gazetteer.km(da.lon, da.lat, db.lon, db.lat) <= 15) return true
        val ha = a.heading; val hb = b.heading
        if (ha != null && hb != null) return angle(ha, hb) <= 40
        return km(pa, pb.first, pb.second) <= 8
    }

    /** Known to be two groups: one post placed them at two places. Joined, they are a larger group, not one group described twice. */
    private fun distinct(a: Track, b: Track): Boolean =
        a.posts.any { (post, pa) -> b.posts[post]?.let { pb -> Gazetteer.km(pa.lon, pa.lat, pb.lon, pb.lat) > POST_KM } == true }

    private fun absorb(into: Track, other: Track, distinct: Boolean) {
        val route = (into.fixes + other.fixes).sortedBy { it.at }
        into.fixes.clear(); route.takeLast(MAX_ROUTE).forEach { into.fixes += it }
        into.destination = listOfNotNull(into.destination, other.destination).maxByOrNull { it.at }
        if (!into.typed && other.typed) { into.type = other.type; into.typed = true }
        if (other.first < into.first) into.first = other.first
        into.reports += other.reports
        into.posts.putAll(other.posts)
        into.keys += other.keys
        if (into.speedKmh == null) into.speedKmh = other.speedKmh
        // Two groups now flying together add up; two descriptions of one group keep the larger count.
        if (distinct) into.count = (into.count ?: 1) + (other.count ?: 1)
        else if ((other.count ?: 0) > (into.count ?: 0)) { into.count = other.count; into.countWeight = other.countWeight }
        if (other.updated > into.updated) into.updated = other.updated
        into.heading = headingOf(into) ?: into.heading ?: other.heading
    }

    /**
     * The Air Force's all-clear for some kinds ("Відбій загрози балістики", "Відбій загрози БпЛА на Сумщині"): every target of those kinds
     * last reported before it, in the oblasts it names or anywhere when it names none, is gone.
     */
    fun standDown(s: ua.olex.alerts.model.StandDown) {
        tracks.removeAll { t -> t.type in s.types && t.updated < s.at && (s.oblasts.isEmpty() || t.shown.oblast == null || t.shown.oblast in s.oblasts) }
    }

    /**
     * A provider no longer lists some of its tracks ([active] are those it still does, under the prefix of [provider], such as "neptun").
     * A target only that provider has spoken of in the last quarter of an hour ends with its track; one the channels still report stays.
     */
    fun forget(provider: String, active: Set<String>, now: Instant) {
        tracks.removeAll { t ->
            val mine = t.keys.filter { it.substringBefore(':') == provider }
            mine.isNotEmpty() && mine.none { it in active } &&
                t.reports.none { it.kind != SourceKind.PROVIDER && Duration.between(it.at, now) <= WINDOW }
        }
    }

    /** Where it can be by now, when its way is known and its last place is a few minutes old: never for what does not fly across the map. */
    private fun estimate(t: Track, now: Instant): Pair<Double, Double>? {
        val fix = t.lastFix ?: return null
        if (fix.region || t.type !in MOVING) return null
        if (t.heading == null && t.destination?.takeIf { it.at >= fix.at } == null) return null
        val minutes = Duration.between(fix.at, now).toMillis() / 60_000.0
        if (minutes < 0.5) return null
        // After 12 minutes the guess stops moving but stays where it got to. Measured on live data (2026-12-22): ending it put the mark
        // 44 km back at the last reported town, as if the drone had flown back, until the next report.
        val p = predicted(t, if (minutes > 12) fix.at.plusSeconds(12 * 60) else now)
        return p.takeIf { km(it, fix.lat, fix.lon) >= 2 }
    }

    /** What the map should show at [now]: every target still alive and reported strongly enough. */
    fun snapshot(now: Instant): List<FusedTarget> {
        // A mark lasts its kind's life after its last report, and after its last reported place too: posts that only say where it heads
        // kept a drone's mark at a place for two hours on a recorded night (2026-12-19).
        tracks.removeAll { t -> val life = Duration.ofMinutes(lifeOf(t.type))
            (Duration.between(t.updated, now) > life || t.lastFix?.let { !it.region && Duration.between(it.at, now) > life } == true)
                .also { gone -> if (gone && t.type in MOVING) ended += t } }
        join(now)
        return tracks.mapNotNull { t ->
            t.reports.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(60) }
            t.posts.values.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(30) }
            // A line copied word for word by other channels is one source: the weightiest channel that posted it. A channel counts once.
            val recent = t.reports.filter { Duration.between(it.at, now) <= WINDOW }.groupBy { it.fingerprint }.values
                .map { copies -> copies.maxBy { it.kind.weight } }.associateBy { it.channel }
            val score = recent.values.sumOf { it.kind.weight }
            if (score < SHOWN) return@mapNotNull null
            // The map shows where it was last reported, never the place it heads to while a place it was at is known: measured on live
            // data (2026-12-22), showing the newer of the two made marks jump back and forth between a place and its destination.
            val fix = t.lastFix
            val shown = fix ?: t.shown
            val destination = t.destination?.takeIf { fix != null && Gazetteer.km(it.lon, it.lat, fix.lon, fix.lat) >= 3 }?.let { ThreatPoint(it.name, it.lon, it.lat, it.oblast, false, role = PointRole.TO) }
            FusedTarget(t.id, t.type, !t.typed, t.count, shown.lat, shown.lon, shown.name, shown.approaching, shown.region, shown.oblast, t.heading, destination,
                t.first, t.updated, recent.keys.sorted(), score, recent.values.any { it.kind == SourceKind.OFFICIAL },
                t.fixes.filter { !it.region }.map { Triple(it.lat, it.lon, it.at) },
                estimate(t, now), t.speedKmh)
        }.sortedByDescending { it.updated }
    }

    private fun postOf(r: Report) = r.channel.name + "/" + r.threat.id.substringBefore('#')

    companion object {
        /** Two places within this distance are one place for a report written by a person watching a radar. */
        private const val SAME_KM = 30.0
        /** Two bomb reports this far apart are two bombs. */
        private const val BOMB_KM = 10.0
        /** Two lines of one post this far apart are two targets; closer, the same one said twice. */
        private const val POST_KM = 15.0
        /** Two targets this close where they are by now, flying the same way, fly together. */
        private const val TOGETHER_KM = 20.0
        /** How far back a late channel may describe a target. */
        private val LATE: Duration = Duration.ofMinutes(12)
        /** The route kept per target. */
        private const val MAX_ROUTE = 40
        private val DRONES = setOf(ThreatType.DRONE, ThreatType.JET_DRONE, ThreatType.RECON)
        /** What flies across the map at its own speed, so its place can be estimated between reports. */
        private val MOVING = setOf(ThreatType.DRONE, ThreatType.JET_DRONE, ThreatType.RECON, ThreatType.MISSILE)
        /** The sources that count toward a target's weight are those of the last quarter of an hour. */
        val WINDOW: Duration = Duration.ofMinutes(15)
        val QUIET_JET: Duration = Duration.ofMinutes(20)
        /** Below this a target is a hint, not shown: one aggregator alone (0.5). */
        const val SHOWN = 1.0

        /** How long a target lives without a new report: as [ThreatType.minutes], but a jet drone is tracked for longer than the channel's line lasts. */
        // A jet drone keeps its track 30 minutes after its last report (shown only while reported in the last WINDOW). Replayed on 60
        // recorded hours (2026-12-22), 20 minutes split one drone into several marks over quiet stretches: 213 drone tracks drawn on the
        // night to Dec 21 against the Air Force's 126. With 30 minutes, and a track quiet past QUIET_JET taken up only further along its
        // way: 182 tracks, impossible moves 394 to 360; jet marks leaping over 25 km rose 963 to 1188. 40 minutes added more leaps.
        fun lifeOf(type: ThreatType): Long = when (type) { ThreatType.JET_DRONE -> 30; else -> type.minutes }

        private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double? {
            val dx = (lon2 - lon1) * Math.cos(Math.toRadians((lat1 + lat2) / 2)); val dy = lat2 - lat1
            if (Math.hypot(dx, dy) < 0.05) return null
            return (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360
        }

        private fun angle(a: Double, b: Double): Double { val d = Math.abs(a - b) % 360; return if (d > 180) 360 - d else d }
    }
}
