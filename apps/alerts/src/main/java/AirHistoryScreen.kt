package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.reportedAirWindows
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class HistoryState { WAITING, LOADING, AVAILABLE, UNAVAILABLE }

@Composable
internal fun AirHistoryScreen(
    state: AirScreenState,
    onRefresh: () -> Unit,
    onBack: (() -> Unit)?,
    bottomBar: @Composable () -> Unit = {},
    outageRows: List<QueueSchedule> = emptyList(),
) {
    val configured = state.settings?.hasToken == true
    val history = state.history.takeIf { configured }
    val windows = remember(history) {
        history?.let { reportedAirWindows(it.periods, AlertPolling.KH_MELNYTSKA_UID, it.fetchedAt) }.orEmpty()
    }
    PageScaffold("Air alert history", onBack, bottomBar = bottomBar, actions = {
        if (configured) HeaderAction(Glyph.REFRESH, "Refresh history", onRefresh)
    }) {
        if (history == null) {
            val message = when {
                !configured -> "Add a token on the Air alerts screen."
                state.historyState == HistoryState.LOADING -> "Loading reports from alerts.in.ua."
                state.historyState == HistoryState.UNAVAILABLE -> "Could not load reports from alerts.in.ua."
                else -> "Refresh to load reports from alerts.in.ua."
            }
            FamilyRow(RowPlace.Alone, "History unavailable", message)
        } else {
            val checked = history.fetchedAt.atZone(outageZone).format(historyTime)
            val summary = when (state.historyState) {
                HistoryState.UNAVAILABLE -> "Refresh unavailable. Saved $checked"
                HistoryState.LOADING -> "Refreshing. Saved $checked"
                else -> "Saved $checked"
            }
            FamilyRow(RowPlace.Alone, "alerts.in.ua", summary)
            val total = windows.fold(Duration.ZERO) { sum, window -> sum.plus(window.duration) }
            val longest = windows.maxOfOrNull { it.duration } ?: Duration.ZERO
            FamilyGroup("Reported in the last 30 days", listOf(
                { place -> FamilyRow(place, "Alert windows", windows.size.toString()) },
                { place -> FamilyRow(place, "Total duration", total.label()) },
                { place -> FamilyRow(place, "Longest window", longest.label()) },
            ))
            if (history.periods.any { it.oblastUid == null }) {
                FamilyRow(RowPlace.Alone, "Incomplete region data", "Some reports could not be assigned to an oblast.")
            }
            if (windows.isNotEmpty()) {
                FamilyGroup("Khmelnytska oblast", windows.asReversed().map { window ->
                    { place -> FamilyRow(place, window.start.atZone(outageZone).format(historyTime), window.duration.label()) }
                })
            }
        }
        val queue = state.settings?.queue
        val pastSchedules = outageRows.filter { it.queue == queue }.sortedByDescending(QueueSchedule::date)
        if (pastSchedules.isEmpty()) {
            FamilyRow(RowPlace.Alone, "Saved outage schedules", if (queue == null)
                "Choose your subqueue in Schedule." else "No past schedules saved for $queue.")
        } else {
            FamilyGroup("Saved outage schedules", pastSchedules.map { day ->
                { place ->
                    val count = day.intervals.count { it.kind == OutageKind.PLANNED }
                    val countLabel = if (count == 1) "1 planned window" else "$count planned windows"
                    val provenance = if (day.manual) "manual" else "provider"
                    FamilyRow(place, day.date.format(historyDate), "$countLabel, $provenance")
                }
            })
        }
    }
}

private val historyDate = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun Duration.label(): String {
    if (this > Duration.ZERO && toMinutes() == 0L) return "Less than 1 min"
    val hours = toHours()
    val minutes = toMinutesPart()
    return if (hours > 0) "$hours h $minutes min" else "$minutes min"
}

private val historyTime = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
