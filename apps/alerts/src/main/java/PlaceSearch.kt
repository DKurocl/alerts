package ua.olex.alerts

import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import ua.olex.alerts.model.Translit
import ua.olex.alerts.model.outageZone

/** A single ranking for towns and boundaries. Keep a town's existing tier order within ties. */
internal data class PlaceHit(val name: String, val index: Int, val community: Boolean)

internal fun findPlaces(index: List<PlaceHit>, query: String): List<PlaceHit> {
    val term = Translit.latin(query.trim())
    if (term.isBlank()) return emptyList()
    return index.filter { it.name.contains(term, ignoreCase = true) }
        .sortedWith(compareBy<PlaceHit> {
            when {
                it.name.equals(term, ignoreCase = true) -> 0
                it.name.startsWith(term, ignoreCase = true) -> 1
                else -> 2
            }
        }.thenBy { it.community })
}

private val startDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
internal fun civilDuration(start: Instant, now: Instant): String {
    val elapsed = Duration.between(start, now)
    return if (elapsed.toDays() >= 7) "since " + start.atZone(outageZone).format(startDate)
    else "for " + elapsed.words()
}
