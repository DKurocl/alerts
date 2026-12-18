package ua.olex.alerts.data

import ua.olex.alerts.model.StandDown
import ua.olex.alerts.model.Threat
import java.time.Duration
import java.time.Instant

/** A publication, its attribution and its clock always change together. Never used for civil alerts. */
data class ReportSnapshot(
    val items: List<Threat> = emptyList(),
    val readAt: Instant? = null,
    val channels: Pair<Int, Int>? = null,
    val standDowns: List<StandDown> = emptyList(),
    val failed: Boolean = false,
    val neptun: Boolean = false,
) {
    // The UI clock ticks on the minute and may be a little behind the latest read.
    fun current(now: Instant) = !failed && readAt != null &&
        Duration.between(readAt, now) in Duration.ofMinutes(-2)..Duration.ofMinutes(2)

    /** Keep the last successful timestamp for the error message only. */
    fun unavailable() = copy(items = emptyList(), channels = null, failed = true)
}
