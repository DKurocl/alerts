package ua.olex.alerts

import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.OblastRoute
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.TargetMark
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.Translit
import java.time.Instant

/** A broad direction from the published data, never a calculated flight path. */
internal enum class ReportDirection(val label: String, val rotation: Float?) {
    NORTH("North", 0f), NORTH_EAST("Northeast", 45f), EAST("East", 90f), SOUTH_EAST("Southeast", 135f),
    SOUTH("South", 180f), SOUTH_WEST("Southwest", 225f), WEST("West", 270f), NORTH_WEST("Northwest", 315f),
    UNKNOWN("Direction unknown", null), MIXED("Directions differ", null);

    val description get() = if (rotation == null) label else "Est. ${label.lowercase()}"

    companion object {
        fun from(degrees: Double?): ReportDirection {
            // The archive uses -1 for absent headings. The relay can round 359.9 to 360.
            if (degrees == null || degrees !in 0.0..360.0) return UNKNOWN
            return entries[((degrees + 22.5) / 45.0).toInt() % 8]
        }

        fun ofGroup(directions: List<ReportDirection>, newestCount: Int = directions.size): ReportDirection {
            // Archive entries have no individual time. Treat the entire frame as simultaneous.
            val newest = directions.take(newestCount)
            if (newest.all { it == UNKNOWN }) return UNKNOWN
            if (MIXED in directions || directions.filter { it.rotation != null }.distinct().size > 1) return MIXED
            return if (UNKNOWN in newest) UNKNOWN else newest.first()
        }
    }
}

/** The reader sees a mention in a publication. No number of reposts verifies a position or count. */
internal class MapReport(
    val mark: TargetMark, val placeLabel: String, val direction: ReportDirection, val sourceRows: Int,
    /** Listed but not drawn: a tracked target only the channels report, where no official air alert is in effect. */
    val calm: Boolean = false,
) {
    private val data = mark.threat.relay
    /** A target the relay followed across the channels and NEPTUN: one object with a route, not one publication. */
    val fused = data?.fused == true
    val provider = !fused && data?.sources == listOf("NEPTUN")
    // An omitted or zero size is unspecified. It never adds an invented object.
    val statedSize = data?.count?.takeIf { (provider || fused) && it > 0 }?.toLong()
    private val group = statedSize?.let { " ×$it" }.orEmpty()
    val title = "${mark.threat.type.label}$group · $placeLabel"
    val id get() = mark.threat.id
    private val placed = mark.at.lon?.let { it in -180.0..180.0 } == true && mark.at.lat?.let { it in -90.0..90.0 } == true
    /**
     * Where the mark goes (lon, lat). A fused target sits where the relay estimates it is by now, else at its last reported place; one
     * that only heads somewhere sits at the last place it was reported at. A publication sits only at a reported place.
     */
    val pin: Pair<Double, Double>? = when {
        data?.advisory == true -> null
        // A weakly reported target, and one only the channels report where no official air alert is in effect, stay in the list.
        fused && (mark.confidence == Confidence.UNVERIFIED || calm) -> null
        fused -> data?.estimate
            ?: (if (mark.at.role == PointRole.AT && mark.at.uid == null && placed) requireNotNull(mark.at.lon) to requireNotNull(mark.at.lat) else null)
            ?: data?.trail?.lastOrNull()?.takeIf { mark.at.role == PointRole.TO }
        mark.at.role == PointRole.AT && !mark.at.from && mark.at.uid == null && placed -> requireNotNull(mark.at.lon) to requireNotNull(mark.at.lat)
        else -> null
    }
    val canPin = pin != null
    /** Where a fused target heads (lon, lat): the place it is said to approach, or the place named ahead of it. */
    val toward: Pair<Double, Double>? = if (!fused) null else when {
        mark.at.role == PointRole.TO && placed -> requireNotNull(mark.at.lon) to requireNotNull(mark.at.lat)
        else -> data?.toward
    }
    /** The exact course of a fused target, degrees from north; publications keep the broad [direction]. */
    val heading: Float? = if (fused) mark.threat.heading?.takeIf { it in 0.0..360.0 }?.toFloat() else direction.rotation
    val estimated = fused && data?.estimate != null

    /**
     * How far from its mark a drone may be by now, in km: the distance that held 75% of the next reported places on a recorded night
     * (Dec 19 to 22, 2026, channels only), by minutes since the last report. Null for what does not fly across the map.
     */
    fun uncertaintyKm(now: Instant): Double? {
        if (!fused) return null
        val minutes = java.time.Duration.between(mark.threat.at, now).seconds.coerceAtLeast(0) / 60.0
        return when (mark.threat.type) {
            ThreatType.DRONE, ThreatType.RECON -> when { minutes < 10 -> 15.0; minutes < 15 -> 17.0; else -> 26.0 }
            ThreatType.JET_DRONE -> when { minutes < 6 -> 14.0; minutes < 10 -> 18.0; minutes < 15 -> 21.0; else -> 40.0 }
            else -> null
        }
    }

    /** How strongly the map draws it: surer targets darker, older ones fading toward the end of their kind's life. */
    fun alpha(now: Instant): Float {
        if (!fused) return 1f
        // Measured on live data (2026-12-22): fainter steps than these left most marks grey and hard to read at country zoom.
        val sure = when (mark.confidence) { Confidence.CONFIRMED -> 1f; Confidence.LIKELY -> 0.95f; Confidence.UNVERIFIED -> 0.75f }
        // The relay keeps a jet drone for 20 minutes without a report, longer than the kind's line lasts.
        val minutes = if (mark.threat.type == ThreatType.JET_DRONE) 20L else mark.threat.type.minutes
        val life = minutes.coerceAtLeast(4) * 60f
        val age = java.time.Duration.between(mark.threat.at, now).seconds.coerceAtLeast(0).toFloat()
        val fade = if (age <= life * 0.75f) 1f else (1f - (age - life * 0.75f) / (life * 0.25f) * 0.4f).coerceIn(0.6f, 1f)
        return sure * fade
    }
    private val sources = mark.threat.relay?.sources.orEmpty().map { it.trim().removePrefix("@") }
        .filter(String::isNotBlank).distinctBy { it.lowercase() }

    private fun age(now: Instant) =
        if (mark.threat.at > now.plusSeconds(120)) "Time uncertain" else shortAge(mark.threat.at, now)

    fun byline(now: Instant): String {
        val age = age(now)
        val source = when {
            provider -> return age
            fused && sources.size == 1 -> "1 source"
            fused -> "${sources.size} sources"
            mark.threat.relay == null -> "Air Force channel"
            sources.isEmpty() -> "Public channels"
            sources.size == 1 -> "1 channel"
            else -> "${sources.size} channels"
        }
        return "$age · $source"
    }

    fun caption(now: Instant) = byline(now) + " · " + course

    private val course get() = direction.description

    fun summary(now: Instant): String {
        val location = when {
            mark.threat.relay?.advisory == true -> "Advisory only"
            fused && estimated -> "Estimated position"
            fused && canPin && mark.at.role == PointRole.TO -> "Last reported position · Heading to place"
            fused && canPin -> "Last reported position"
            fused -> "Area only"
            !provider -> "Unverified position"
            mark.at.role == PointRole.TO -> "Destination only"
            !canPin -> "Area only"
            else -> "Last reported position"
        }
        return listOfNotNull(location, data?.route?.short, course.takeUnless { direction == ReportDirection.UNKNOWN && !provider }, age(now)).joinToString(" · ")
    }

    fun details(now: Instant): String = buildList {
        val stamp = mark.threat.at.reportTime(now)
        add(if (provider) "Updated $stamp" else "Reported $stamp · " + byline(now).substringAfter(" · "))
        if (fused) {
            data?.route?.let { add(it.detail) }
            data?.trail?.size?.takeIf { it >= 2 }?.let { add("Route · $it reported places") }
            if (estimated) add("Marker moved along its course since the last report.")
            add(statedSize?.let { "Group size · $it" } ?: "Group size not specified.")
            add(when (mark.confidence) {
                Confidence.CONFIRMED -> "Confirmed by the Air Force or several sources."
                Confidence.LIKELY -> "Reported by one reliable source."
                Confidence.UNVERIFIED -> "Weakly reported."
            })
        }
        when (direction) {
            ReportDirection.MIXED -> add("Reports disagree on direction.")
            ReportDirection.UNKNOWN -> add("No direction in the latest report.")
            else -> Unit
        }
        if (sourceRows > 1) add("$sourceRows similar reports grouped. Showing the latest source.")
        if (provider) add(statedSize?.let { "Reported group size · $it" } ?: "Group size not specified.")
        if (mark.at.role == PointRole.TO && !canPin) add("Current position unknown.")
        add(when {
            provider || fused -> "Unverified report. Follow official air alerts."
            else -> "Place mentioned in a post. Position unverified."
        })
        // Channel names only: NEPTUN is credited in About (see AboutPage), not on the map.
        sources.filter { it != "NEPTUN" }.takeIf { !provider && it.isNotEmpty() }?.let { add(it.joinToString(", ", limit = 4)) }
        mark.threat.text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString("\n")
}

/** A number covers the entire stack. Choosing a row never changes what that number means. */
internal class ReportStack(val reports: List<MapReport>) {
    val first = reports.first()
    val ids = reports.map { it.id }
    val reportCount = reports.size
    val commonType = first.mark.threat.type.takeIf { type -> reports.all { it.mark.threat.type == type } }
    val direction = ReportDirection.ofGroup(reports.map { it.direction })
    val countLabel = if (reportCount > 99) "99+" else reportCount.toString()
    /** One fused target is drawn turned to its own course; a stack of several keeps the agreed direction. */
    val heading: Float? = if (reportCount == 1 && first.fused) first.heading else direction.rotation
    /** A stack of tracked targets shows the first target's symbol; a stack of publications with mixed kinds shows none. */
    val type = if (first.fused) first.mark.threat.type else commonType
    /** A count of tracked targets has no paper symbol: the paper means publications. */
    val paper = !first.fused
    /**
     * About how many drones a stack of tracked targets holds: posts seldom say which drone they mean, so the stack is one group with the
     * sizes its targets were reported with added up ("~6"), not a count of tracks.
     */
    val groupSize: Long? = if (first.fused) reports.sumOf { it.statedSize ?: 1L } else null
    /** The badge: about how many drones a stack of tracked targets holds, how many publications share the spot, or a stated group size. */
    val badge: String? = when {
        reportCount > 1 && groupSize != null -> if (groupSize > 99) "~99+" else "~$groupSize"
        reportCount > 1 -> countLabel
        first.fused -> first.statedSize?.takeIf { it > 1 }?.let { if (it > 99) "×99+" else "×$it" }
        else -> null
    }
}

/** Retain the group the reader opened. A refresh can remove rows, never insert unrelated ones. */
internal fun groupRows(reports: List<MapReport>, ids: List<String>): List<MapReport> {
    if (ids.isEmpty()) return reports
    val byId = reports.associateBy { it.id }
    return ids.mapNotNull { byId[it]?.takeIf { item -> item.canPin } }
}

internal data class ReportKey(
    val type: ThreatType, val role: PointRole, val place: String, val area: String?, val lon: Double?, val lat: Double?,
)

/**
 * A post can mention more than one locality. Give each explicit place its own
 * eligibility check, without moving the last place's heading to the other mentions.
 * A replacement of a post supersedes its whole earlier set of places.
 */
internal fun placeMentions(items: List<Threat>): List<Threat> = items
    .filter { it.id.isNotBlank() }
    .sortedByDescending { it.at }
    .distinctBy { it.id }
    .flatMap { item ->
        val localities = item.points.filter { point ->
            point.role == PointRole.AT && !point.from && point.uid == null && point.name.isNotBlank() &&
                point.lon?.let { it in -180.0..180.0 } == true && point.lat?.let { it in -90.0..90.0 } == true
        }.distinctBy { listOf(it.oblast, it.lon, it.lat) }
        if (localities.size <= 1) listOf(item) else localities.map { place ->
            val key = "place:${item.id.length}:${item.id}:${place.oblast}:${place.lon}:${place.lat}"
            Threat(key, item.at, item.type, listOf(place), item.text, heading = null, relay = item.relay)
        }
    }

/** Counts in the category strip, lists and map badges all use publications.
 * A source size describes one report. Even a complete sum may include duplicates. */
internal class ReportCounts(reports: List<MapReport>) {
    val published = reports.firstOrNull()?.provider == true
    val types = reports.groupingBy { it.mark.threat.type }.eachCount().mapValues { it.value.toLong() }.toSortedMap()
    val total = reports.size.toLong()
    val mapped = reports.count { it.canPin }.toLong()
    val directed = reports.count { it.direction.rotation != null }.toLong()
    private val mappedWithCourse = reports.count { it.canPin && it.direction.rotation != null }.toLong()
    private val destinations = reports.count {
        it.mark.at.role == PointRole.TO && it.mark.threat.relay?.advisory != true
    }
    private val tracked = reports.firstOrNull()?.fused == true
    val title = when {
        tracked -> if (total == 1L) "1 target" else "$total targets"
        total == 1L -> "1 report"
        else -> "$total reports"
    }
    private val missing = reports.count { it.statedSize == null }
    val statedTotal = if (published && missing == 0) reports.sumOf { requireNotNull(it.statedSize) } else null
    val breakdown = when {
        !published -> reportBreakdown(total, mapped)
        mapped == total -> "$mapped on map"
        else -> listOfNotNull(
            "$mapped on map".takeIf { mapped > 0 },
            "${total - mapped} in list only"
        ).joinToString(" · ")
    }
    val header = when {
        !published -> title
        statedTotal != null && reports.size == 1 -> "$title · Group size $statedTotal"
        statedTotal != null -> "$title · Sum of sizes $statedTotal"
        missing == reports.size -> "$title · Count unspecified"
        else -> "$title · $missing without a count"
    }
    val summary = "$header\n$directed with course · ${total - directed} without"
    val onMapTitle = "$mapped on map · $mappedWithCourse with course"
    val listTitle = "${total - mapped} in list only · ${directed - mappedWithCourse} with course"
    val courseBreakdown = if (mapped == total || mapped == 0L) "$breakdown · $directed with course" else
        "$onMapTitle\n$listTitle"
    val locationNote = when (destinations) {
        0 -> null
        1 -> "1 report gives only a destination."
        else -> "$destinations reports give only a destination."
    }
}

internal fun reportBreakdown(total: Long, mapped: Long): String = when {
    mapped == total -> "$mapped on map"
    mapped == 0L -> "$total unpinned"
    else -> "$mapped on map · ${total - mapped} unpinned"
}

/** Server records are reports. A single group size cannot be added to the number of map symbols. */
internal fun reportAccounting(received: Int, reports: List<MapReport>): String {
    val accepted = reports.sumOf { it.sourceRows }
    val combined = accepted - reports.size
    val filtered = received - accepted
    return buildList {
        add("$received received")
        if (filtered > 0) add("$filtered filtered")
        if (combined > 0) add("$combined merged")
    }.joinToString(" · ")
}

/** Group matching mentions without merging a destination, a different locality or a different category. */
internal fun reportRows(marks: List<TargetMark>): List<MapReport> = marks
    .sortedWith(compareByDescending<TargetMark> { it.threat.at }.thenBy { it.threat.id }
        .thenBy { it.at.name }.thenBy { it.threat.type }.thenBy { it.at.role }
        .thenBy { it.at.lon }.thenBy { it.at.lat }.thenBy { it.threat.heading })
    .distinctBy { it.threat.id }
    .mapNotNull { mark ->
        val item = mark.threat
        if (item.id.isBlank() || item.type == ThreatType.AIRCRAFT || item.relay?.kindGuessed == true ||
            mark.confidence == Confidence.UNVERIFIED || mark.at.role == PointRole.FROM) return@mapNotNull null
        val place = mark.at.uid?.let(::regionName) ?: Translit.latin(mark.at.name).trim()
        if (place.isBlank()) return@mapNotNull null
        val point = mark.at
        val key = ReportKey(item.type, point.role, place.lowercase(), point.uid ?: point.oblast, point.lon, point.lat)
        val label = if (point.role == PointRole.TO) "Toward $place" else place
        key to (mark to label)
    }
    .groupBy({ it.first }, { it.second })
    .values.map { group ->
        val (latest, label) = group.first()
        val direction = ReportDirection.ofGroup(group.map { ReportDirection.from(it.first.threat.heading) },
            group.count { it.first.threat.at == latest.threat.at })
        MapReport(latest, label, direction, group.size)
    }

internal const val REPORT_NOTE = "Positions are unverified and may be delayed. Follow official air alerts."

/** Each active publication already has an identity. Do not merge by town or reinterpret it as a civil alert. */
internal fun neptunRows(items: List<Threat>, now: Instant): List<MapReport> = items
    .filter { it.id.isNotBlank() && it.id != "relay:" }
    .sortedByDescending { it.at }.distinctBy { it.id }.mapNotNull { item ->
        val point = item.points.singleOrNull() ?: return@mapNotNull null
        val place = Translit.latin(point.name).trim().ifEmpty { "Location unspecified" }
        val label = when {
            item.relay?.advisory == true -> "Advisory · $place"
            point.role == PointRole.TO -> "Toward $place"
            point.lon == null || point.lat == null -> "Area · $place"
            else -> place
        }
        val mark = TargetMark(item, point, point.role == PointRole.TO, null, null,
            java.time.Duration.between(item.at, now), Confidence.UNVERIFIED, emptySet(), 0.0, 1f)
        MapReport(mark, label, ReportDirection.from(item.heading), 1)
    }

/**
 * The relay's own tracks (targets.json version 3): one row per target, at its estimated or last reported place, with its exact course.
 * The relay already fused the channels and NEPTUN and weighed them, so nothing here merges or drops what it kept, except advisories off the map.
 */
internal fun fusedRows(
    items: List<Threat>, now: Instant,
    /** Whether an official air alert covers a place; a target only the channels report is not drawn where none does. */
    cover: (ua.olex.alerts.model.ThreatPoint) -> ua.olex.alerts.model.Cover = { ua.olex.alerts.model.Cover.UNKNOWN },
): List<MapReport> = items
    .filter { it.id.isNotBlank() && it.relay?.fused == true }
    .sortedByDescending { it.at }.distinctBy { it.id }.mapNotNull { item ->
        val point = item.points.firstOrNull() ?: return@mapNotNull null
        val data = item.relay ?: return@mapNotNull null
        val name = point.uid?.let(::regionName) ?: Translit.latin(point.name).trim().ifEmpty { "Location unspecified" }
        val label = when {
            data.advisory -> "Advisory · $name"
            point.role == PointRole.TO -> "Toward $name"
            point.lon == null || point.lat == null -> "Area · $name"
            else -> name
        }
        val destination = item.points.getOrNull(1)?.takeIf { it.role == PointRole.TO }
        val mark = TargetMark(item, point, point.role == PointRole.TO, destination, null,
            java.time.Duration.between(item.at, now), data.confidence, emptySet(), 0.0, 1f)
        val report = MapReport(mark, label, ReportDirection.from(item.heading), 1)
        // Checked where the mark would stand, against the official alert map, never against another map's count.
        val channelsOnly = "NEPTUN" !in data.sources && !data.official
        val calm = channelsOnly && report.pin?.let { (lon, lat) ->
            cover(ua.olex.alerts.model.ThreatPoint(point.name, lon, lat, null, false)) == ua.olex.alerts.model.Cover.CLEAR
        } == true
        if (calm) MapReport(mark, label, ReportDirection.from(item.heading), 1, calm = true) else report
    }
    // Surer and newer first, so a list and a stack lead with what matters.
    .sortedWith(compareBy<MapReport> { it.mark.confidence.ordinal }.thenByDescending { it.mark.threat.at })

/** A home channel says no targets remain near home: since when, and whether it said the sky is clear or only that a check goes on. */
internal class HomeSky(val since: Instant, val clear: Boolean) {
    val short get() = if (clear) "Sky clear for now since ${since.clock()}" else "Follow-up check since ${since.clock()}"
    /** For the home status line, on top of the alert. */
    val status get() = if (clear) "$short · All clear usually in 10 to 20 min" else short
    // From the channel's history (2026-09-14 to 2026-12-21): after a clear sky the all-clear came in a median 13 minutes, 75% within 21,
    // and in 29% of cases a new threat came first. A follow-up check alone is a weaker sign, so it promises no time.
    val detail get() = if (clear) "Alert continues. Usually all clear in 10 to 20 min, but a new drone can still appear."
        else "Alert continues. Monitors are checking the sky."
}

/** Only while the home alert lasts, and only for a word given during this alert. */
internal fun ReportSnapshot.homeSky(now: Instant, alertStart: Instant?): HomeSky? {
    if (!current(now) || alertStart == null) return null
    val entry = items.firstOrNull { it.id.startsWith(ua.olex.alerts.sources.SKY_PREFIX) } ?: return null
    if (entry.at < alertStart || entry.at > now.plusSeconds(120)) return null
    return HomeSky(entry.at, entry.id == ua.olex.alerts.sources.SKY_PREFIX + "CLEAR")
}

/**
 * A tracked target in the home raion, or one a post says heads there. Checked against 60 hours of recorded channel history (Dec 19 to 22,
 * 2026): a target whose post named a town as where it heads was later reported there in 37% of cases (55 of 150), while one whose course
 * merely pointed at a town was in 6%. So only a named place counts, and the line says it was reported, with no arrival time: the time
 * from distance and speed was off by a median 6 minutes and by 21 minutes in one case in ten.
 */
internal class HomeThreat(val at: Instant, val inside: Boolean, val type: ua.olex.alerts.model.ThreatType) {
    val status get() = if (inside) "${type.label} reported in the raion" else "${type.label} reported heading here"
}

/** Only while the home alert lasts, for a target reported during it and in the last 15 minutes, never a weakly reported one. */
internal fun ReportSnapshot.homeThreat(now: Instant, alertStart: Instant?, inHome: (Double, Double) -> Boolean): HomeThreat? {
    if (!current(now) || alertStart == null) return null
    var best: HomeThreat? = null
    for (item in items) {
        val data = item.relay ?: continue
        if (!data.fused || data.advisory || data.confidence == Confidence.UNVERIFIED) continue
        if (item.at < alertStart || java.time.Duration.between(item.at, now) > java.time.Duration.ofMinutes(15)) continue
        val point = item.points.firstOrNull() ?: continue
        val at = data.estimate ?: point.takeIf { it.role == PointRole.AT && it.uid == null }?.let { p -> p.lon?.let { lon -> p.lat?.let { lat -> lon to lat } } }
        val inside = at?.let { inHome(it.first, it.second) } == true
        val heading = !inside && data.toward?.let { inHome(it.first, it.second) } == true
        if (!inside && !heading) continue
        val found = HomeThreat(item.at, inside, item.type)
        if (best == null || (found.inside && !best.inside) || (found.inside == best.inside && found.at > best.at)) best = found
    }
    return best
}

/** Beside a chosen target. An unclear route is said only in the details. */
internal val OblastRoute.short: String? get() = when (this) {
    OblastRoute.INTO -> "Reported heading into the oblast"
    OblastRoute.AWAY -> "Course away from the oblast"
    OblastRoute.UNCLEAR -> null
}

/** The relay's word on the route (HomeRoute.kt there). A course can change, so flying away never reads as safe. */
internal val OblastRoute.detail: String get() = when (this) {
    OblastRoute.INTO -> "A report names a place in Khmelnytskyi oblast ahead of it."
    OblastRoute.AWAY -> "Its course leads away from Khmelnytskyi oblast now. It can still turn."
    OblastRoute.UNCLEAR -> "Not clear if it will enter Khmelnytskyi oblast."
}

/** How many targets are said to head into the home oblast from outside, for the home status line; null when none or the file is old. */
internal fun ReportSnapshot.headingIntoOblast(now: Instant): String? {
    if (!current(now)) return null
    val count = items.count { it.relay?.route == OblastRoute.INTO && java.time.Duration.between(it.at, now) <= java.time.Duration.ofMinutes(15) }
    return when (count) { 0 -> null; 1 -> "1 target reported heading into the oblast"; else -> "$count targets reported heading into the oblast" }
}

internal fun ReportSnapshot.sourceLine(now: Instant): String {
    val time = readAt?.let { if (neptun) it.reportTime(now) else it.checkedAt(now) }
    val channels = this.channels
    return when {
        failed -> if (time == null) "Could not reach report sources" else "Update failed · Last read $time"
        time == null -> "Waiting for report sources"
        !current(now) -> "Out of date · Last read $time"
        items.any { it.relay?.fused == true } -> "Tracked from public channels · $time"
        neptun -> "Report snapshot $time"
        channels != null -> "${channels.second} of ${channels.first} monitoring channels · $time"
        else -> "Air Force channel read $time · Relay unavailable"
    }
}

internal fun ReportSnapshot.emptyTitle(now: Instant, airKnown: Boolean): String = when {
    !airKnown -> "Reports paused until alerts update"
    failed -> "Reports unavailable"
    readAt == null -> "Awaiting report data"
    !current(now) -> "Reports out of date"
    else -> "No reports to display"
}
