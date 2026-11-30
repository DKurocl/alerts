package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

data class ReportedAirWindow(val start: Instant, val end: Instant) {
    val duration: Duration get() = Duration.between(start, end)
}

fun reportedAirWindows(periods: List<AirAlertPeriod>, oblastUid: String, checkedAt: Instant): List<ReportedAirWindow> {
    val cutoff = checkedAt.minus(Duration.ofDays(30))
    val sorted = periods.asSequence()
        .filter { it.oblastUid == oblastUid }
        .map { ReportedAirWindow(maxOf(it.startedAt, cutoff), minOf(it.finishedAt ?: checkedAt, checkedAt)) }
        .filter { it.start < it.end }
        .sortedBy { it.start }
    val combined = mutableListOf<ReportedAirWindow>()
    for (window in sorted) {
        val previous = combined.lastOrNull()
        if (previous != null && window.start <= previous.end) {
            combined[combined.lastIndex] = previous.copy(end = maxOf(previous.end, window.end))
        } else {
            combined += window
        }
    }
    return combined
}
