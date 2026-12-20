package ua.olex.alerts

import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.Confidence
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
internal class MapReport(val mark: TargetMark, val placeLabel: String, val direction: ReportDirection, val sourceRows: Int) {
    private val data = mark.threat.relay
    val provider = data?.sources == listOf("NEPTUN")
    // NEPTUN reports group sizes. A missing or zero size means one mention. Never count reposts.
    val units = if (provider) data?.count?.takeIf { it > 0 }?.toLong() ?: 1L else 1L
    private val group = if (units > 1L) " ×$units" else ""
    val title = "${mark.threat.type.label}$group · $placeLabel"
    val id get() = mark.threat.id
    val canPin = mark.at.role == PointRole.AT && !mark.at.from && mark.at.uid == null &&
        mark.at.lon?.let { it in -180.0..180.0 } == true && mark.at.lat?.let { it in -90.0..90.0 } == true
    private val sources = mark.threat.relay?.sources.orEmpty().map { it.trim().removePrefix("@") }
        .filter(String::isNotBlank).distinctBy { it.lowercase() }

    fun byline(now: Instant): String {
        val source = when {
            provider -> return shortAge(mark.threat.at, now)
            mark.threat.relay == null -> "Air Force channel"
            sources.isEmpty() -> "Public channels"
            sources.size == 1 -> "1 channel"
            else -> "${sources.size} channels"
        }
        return shortAge(mark.threat.at, now) + " · " + source
    }

    fun caption(now: Instant) = when {
        provider && direction == ReportDirection.UNKNOWN -> byline(now) + " · No course"
        else -> byline(now) + " · " + direction.description
    }

    fun summary(now: Instant): String {
        val location = when {
            !provider -> "Unverified position"
            mark.threat.relay?.advisory == true -> "Advisory only"
            mark.at.role == PointRole.TO -> "Destination only"
            !canPin -> "Area only"
            else -> "Last reported position"
        }
        return listOfNotNull(location, direction.description.takeUnless { direction == ReportDirection.UNKNOWN },
            shortAge(mark.threat.at, now)).joinToString(" · ")
    }

    fun details(now: Instant): String = buildList {
        add(byline(now))
        add(when (direction) {
            ReportDirection.MIXED -> "Reports disagree on direction."
            ReportDirection.UNKNOWN -> "No direction in the latest report."
            else -> "Approximate direction: " + direction.label.lowercase()
        })
        if (sourceRows > 1) add("$sourceRows similar reports grouped. Showing the latest source.")
        if (provider && mark.at.role == PointRole.TO) add("Destination only. Current position unknown.")
        add(if (provider) "Unverified report. Follow official air alerts." else "Place mentioned in a post. Position unverified.")
        if (!provider && sources.isNotEmpty()) add(sources.joinToString(", ", limit = 4))
        mark.threat.text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString("\n")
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

internal fun List<MapReport>.breakdown(): String {
    val pinned = count { it.canPin }
    if (firstOrNull()?.provider != true) return reportBreakdown(size.toLong(), pinned.toLong())
    if (pinned == size) return "$size on map"
    val missing = size - pinned
    val reason = when {
        destinationCount() != missing -> "$missing in list only"
        missing == 1 -> "1 destination only"
        else -> "$missing destinations only"
    }
    return if (pinned == 0) reason else "$pinned on map · $reason"
}

private fun List<MapReport>.destinationCount() = count {
    it.mark.at.role == PointRole.TO && it.mark.threat.relay?.advisory != true
}

/** The compact count already says "destinations only" when all unpinned rows are destinations. */
internal fun List<MapReport>.locationNote(): String? {
    val destinations = destinationCount()
    if (destinations == 0 || destinations == count { !it.canPin }) return null
    return if (destinations == 1) "1 report names only a destination." else "$destinations reports name only a destination."
}

// Each publication contributes once, even when it reports a group. The count of
// objects refers to reported group sizes and cannot be used as a report count.
internal fun List<MapReport>.courseSummary(): String {
    val objects = sumOf { it.units }
    val directed = count { it.direction.rotation != null }
    val label = if (size == 1) "1 report" else "$size reports"
    val groups = if (objects > size) "\n$objects objects including groups" else ""
    return "$label · $directed with direction$groups"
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

internal const val NEPTUN_URL = "https://neptun.in.ua/"
internal const val REPORT_NOTE = "Positions are unverified and may be delayed. Follow official air alerts."

/** Each active publication already has an identity. Do not merge by town or reinterpret it as a civil alert. */
internal fun neptunRows(items: List<Threat>, now: Instant): List<MapReport> = items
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

internal fun ReportSnapshot.sourceLine(now: Instant): String {
    val time = readAt?.checkedAt(now)
    val channels = this.channels
    return when {
        failed -> if (time == null) "Could not reach report sources" else "Update failed · Last read $time"
        time == null -> "Waiting for report sources"
        !current(now) -> "Out of date · Last read $time"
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
