package ua.olex.alerts

import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.TargetMark
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.Translit
import java.time.Instant

/** The reader sees a mention in a publication. No number of reposts verifies a position or count. */
internal class MapReport(val mark: TargetMark, val title: String) {
    val id get() = mark.threat.id
    val canPin = mark.at.role == PointRole.AT && mark.at.uid == null &&
        mark.at.lon?.let { it in -180.0..180.0 } == true && mark.at.lat?.let { it in -90.0..90.0 } == true
    private val sources = mark.threat.relay?.sources.orEmpty().map { it.trim().removePrefix("@") }
        .filter(String::isNotBlank).distinctBy { it.lowercase() }

    fun byline(now: Instant): String {
        val source = when {
            mark.threat.relay == null -> "Air Force channel"
            sources.isEmpty() -> "Public channels"
            sources.size == 1 -> "1 channel"
            else -> "${sources.size} channels"
        }
        return shortAge(mark.threat.at, now) + " · " + source
    }

    fun details(now: Instant): String = buildList {
        add(byline(now))
        add("Place mentioned in a post. Position unverified.")
        if (sources.isNotEmpty()) add(sources.joinToString(", ", limit = 4))
        mark.threat.text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString("\n")
}

/** Collapse identical rows, never infer how many objects separate publications refer to. */
internal fun reportRows(marks: List<TargetMark>): List<MapReport> = marks
    .sortedByDescending { it.threat.at }
    .distinctBy { it.threat.id }
    .mapNotNull { mark ->
        val item = mark.threat
        if (item.id.isBlank() || item.type == ThreatType.AIRCRAFT || item.relay?.kindGuessed == true ||
            mark.confidence == Confidence.UNVERIFIED || mark.at.role == PointRole.FROM) return@mapNotNull null
        val place = mark.at.uid?.let(::regionName) ?: Translit.latin(mark.at.name).trim()
        if (place.isBlank()) return@mapNotNull null
        MapReport(mark, "${item.type.label} · $place")
    }
    .distinctBy { it.title.lowercase() }

internal const val REPORT_NOTE = "Pins show places mentioned in posts. Positions are unverified. Reposts may describe the same event."

internal fun ReportSnapshot.sourceLine(now: Instant): String {
    val time = readAt?.checkedAt(now)
    val channels = this.channels
    return when {
        failed -> if (time == null) "Could not reach report sources" else "Update failed · Last read $time"
        time == null -> "Waiting for report sources"
        !current(now) -> "Out of date · Last read $time"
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
