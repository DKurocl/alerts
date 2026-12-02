package ua.olex.alerts.model

import java.time.Instant

enum class AirAlertState { NO_ALERT_REPORTED, PARTIAL, ACTIVE, UNKNOWN }
enum class AirAlertLevel { RED, YELLOW }

/** A raion under alert (or not), and since when the feed says so. */
data class RaionAlert(val active: Boolean, val since: Instant?)

data class AirAlertPeriod(
    val id: String,
    val oblastUid: String?,
    val locationUid: String,
    val startedAt: Instant,
    val finishedAt: Instant?,
    val level: AirAlertLevel?,
) {
    init {
        require(finishedAt == null || finishedAt >= startedAt) { "Alert ends before it starts" }
    }
}
