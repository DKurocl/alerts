package ua.olex.alerts.model

import java.time.Instant

enum class AirAlertState { NO_ALERT_REPORTED, PARTIAL, ACTIVE, UNKNOWN }
/** The threat level of an alert, as the feeds mark it: red near the front (bombs, artillery, short warning), yellow everywhere else. */
enum class AirAlertLevel { RED, YELLOW }

/** A raion under alert (or not), since when the feed says so, and its [level] when the feed gives one. */
data class RaionAlert(val active: Boolean, val since: Instant?, val level: AirAlertLevel? = null)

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
