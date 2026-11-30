package ua.olex.alerts.model

import java.time.Instant

enum class AirAlertState { NO_ALERT_REPORTED, PARTIAL, ACTIVE, UNKNOWN }
enum class AirAlertLevel { RED, YELLOW }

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
