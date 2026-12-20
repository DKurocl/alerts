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
    // An omitted or zero size is unspecified. It never adds an invented object.
    val statedSize = data?.count?.takeIf { provider && it > 0 }?.toLong()
    private val group = statedSize?.let { " ×$it" }.orEmpty()
    val title = "${mark.threat.type.label}$group · $placeLabel"
    val id get() = mark.threat.id
    val canPin = data?.advisory != true && mark.at.role == PointRole.AT && !mark.at.from && mark.at.uid == null &&
        mark.at.lon?.let { it in -180.0..180.0 } == true && mark.at.lat?.let { it in -90.0..90.0 } == true
    private val sources = mark.threat.relay?.sources.orEmpty().map { it.trim().removePrefix("@") }
        .filter(String::isNotBlank).distinctBy { it.lowercase() }

    private fun age(now: Instant) =
        if (mark.threat.at > now.plusSeconds(120)) "Time uncertain" else shortAge(mark.threat.at, now)

    fun byline(now: Instant): String {
        val age = age(now)
        val source = when {
            provider -> return age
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
            !provider -> "Unverified position"
            mark.at.role == PointRole.TO -> "Destination only"
            !canPin -> "Area only"
            else -> "Last reported position"
        }
        return listOfNotNull(location, course.takeUnless { direction == ReportDirection.UNKNOWN && !provider }, age(now)).joinToString(" · ")
    }

    fun details(now: Instant): String = buildList {
        val stamp = mark.threat.at.reportTime(now)
        add(if (provider) "Neptun · Updated $stamp" else "Reported $stamp · " + byline(now).substringAfter(" · "))
        when (direction) {
            ReportDirection.MIXED -> add("Reports disagree on direction.")
            ReportDirection.UNKNOWN -> add("No direction in the latest report.")
            else -> Unit
        }
        if (sourceRows > 1) add("$sourceRows similar reports grouped. Showing the latest source.")
        if (provider) add(statedSize?.let { "Reported group size · $it" } ?: "Group size not specified.")
        if (mark.at.role == PointRole.TO) add("Current position unknown.")
        add(if (provider) "Unverified report. Follow official air alerts." else "Place mentioned in a post. Position unverified.")
        if (!provider && sources.isNotEmpty()) add(sources.joinToString(", ", limit = 4))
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
    val title = if (total == 1L) "1 report" else "$total reports"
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

internal const val NEPTUN_URL = "https://neptun.in.ua/"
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

internal fun ReportSnapshot.sourceLine(now: Instant): String {
    val time = readAt?.let { if (neptun) it.reportTime(now) else it.checkedAt(now) }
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
