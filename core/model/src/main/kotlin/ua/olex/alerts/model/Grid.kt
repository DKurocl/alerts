package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** What a Ukrenergo post says, one finding per paragraph: where ([regions] are alerts.in.ua oblast uids), how many queues, and for which day. */
enum class GridKind { SCHEDULES, EMERGENCY, OUTAGES, ATTACK, RESTORING }

data class GridEvent(
    val id: String, val at: Instant, val kind: GridKind, val regions: Set<String>,
    val queuesFrom: Double?, val queuesTo: Double?, val date: LocalDate?, val headline: String,
)

enum class GridLevel { CALM, WATCH, SCHEDULES, CUTS_HERE, EMERGENCY_HERE }

/** The grid as it matters to the owner's oblast, from Ukrenergo's own posts. [at] is when the post that decided it was published. */
data class GridStatus(
    val level: GridLevel, val title: String, val detail: String, val at: Instant?,
    val queuesFrom: Double? = null, val queuesTo: Double? = null, val elsewhere: Set<String> = emptySet(),
)

object GridAssessment {
    private val emergencyFor = Duration.ofHours(8)
    private val cutsFor = Duration.ofHours(12)
    private val attackFor = Duration.ofHours(18)

    /**
     * Highest first: emergency outages named for [home], cuts named for it, hourly schedules announced for today or later, then
     * any recent attack elsewhere (which usually means schedules change), else calm. [names] turns a uid into a short name for words.
     */
    fun assess(events: List<GridEvent>, now: Instant, today: LocalDate, home: String, names: (String) -> String): GridStatus {
        val recent = events.sortedByDescending { it.at }
        fun within(kind: GridKind, span: Duration) = recent.firstOrNull { it.kind == kind && home in it.regions && Duration.between(it.at, now) <= span && !it.at.isAfter(now) }
        within(GridKind.EMERGENCY, emergencyFor)?.let {
            return GridStatus(GridLevel.EMERGENCY_HERE, "Emergency outages in your oblast", "Hourly schedules do not apply while they last. Power returns as soon as the grid allows.", it.at)
        }
        within(GridKind.OUTAGES, cutsFor)?.let {
            return GridStatus(GridLevel.CUTS_HERE, "Ukrenergo reports power cuts in your oblast", "Caused by attacks. Repairs follow when security allows.", it.at)
        }
        recent.firstOrNull { it.kind == GridKind.SCHEDULES && it.date != null && it.date >= today }?.let { e ->
            val queues = if (e.queuesFrom != null && e.queuesTo != null) " Up to ${trim(e.queuesTo)} queues off at a time." else ""
            val day = when (e.date) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> e.date.toString() }
            return GridStatus(GridLevel.SCHEDULES, "Hourly schedules $day", "In force around the clock because of attacks.$queues", e.at, e.queuesFrom, e.queuesTo)
        }
        val elsewhere = recent.filter { it.kind in setOf(GridKind.ATTACK, GridKind.EMERGENCY, GridKind.OUTAGES) && Duration.between(it.at, now) <= attackFor && !it.at.isAfter(now) }
        if (elsewhere.isNotEmpty()) {
            val regions = elsewhere.flatMap { it.regions }.filter { it != home }.toSet()
            val where = regions.map(names).sorted().take(4).joinToString(", ").ifEmpty { "the grid" }
            return GridStatus(GridLevel.WATCH, "Energy infrastructure was attacked", "Damage reported in $where. Schedules can change in the hours after attacks.", elsewhere.first().at, elsewhere = regions)
        }
        return GridStatus(GridLevel.CALM, "", "", null)
    }

    private fun trim(value: Double) = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
