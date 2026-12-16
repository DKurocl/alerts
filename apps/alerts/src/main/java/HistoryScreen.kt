package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AlertStats
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.family.EmptyState
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import java.time.Duration

/** The last 30 days: alerts in the oblast (count, total, longest, each one) and the outages that were scheduled for the chosen subqueue. */
@Composable
internal fun HistoryScreen(state: AppState, onBack: () -> Unit, onOutlook: () -> Unit, modifier: Modifier = Modifier) {
    val now = state.schedule.now
    PageScaffold("Alert history", onBack = onBack, modifier = modifier) {
        val history = state.history
        val periods = history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST }.orEmpty()
        if (history == null && state.schedule.settings?.hasToken != true) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "No alerts recorded yet", "Home alerts will appear here as this phone records them.") })
        } else if (history == null && state.historyStatus in setOf(SourceStatus.UNAVAILABLE, SourceStatus.UNAUTHORIZED, SourceStatus.RATE_LIMITED)) {
            val reason = when (state.historyStatus) {
                SourceStatus.UNAUTHORIZED -> "Check the alerts.in.ua token in Settings."
                SourceStatus.RATE_LIMITED -> "The provider has paused history requests. Try again later."
                else -> "Could not reach alerts.in.ua. Check your connection."
            }
            FamilyRow(ua.olex.family.RowPlace.Alone, "History unavailable", reason)
        } else if (history == null) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Loading the last 30 days", "Getting regional history from alerts.in.ua") })
        } else {
            // The same choice of period as the power statistics: the last week against the last month (all that is loaded).
            var month by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
            val days = if (month) 30L else 7L
            // An open interval in an hourly archive only establishes the state at the last check.
            val official = periods.firstOrNull()?.id?.startsWith("own-") != true
            val asOf = minOf(now, if (official) history.fetchedAt else state.air?.checkedAt ?: history.fetchedAt)
            val since = asOf.minus(Duration.ofDays(days))
            val visible = periods.filter { minOf(it.finishedAt ?: asOf, asOf) > maxOf(since, it.startedAt) }
            ua.olex.family.GroupTitle(if (official) "Khmelnytskyi oblast" else "Home alert record")
            ua.olex.family.ConnectedChoice(listOf("7 days", "30 days"), if (month) 1 else 0, { month = it == 1 }, Modifier.fillMaxWidth())
            ua.olex.family.ChoiceContent(if (month) 1 else 0) { shown ->
                val span = if (shown == 1) 30L else 7L
                val before = if (shown == 0 && official) AlertStats.of(periods, asOf.minus(Duration.ofDays(7)), 7) else null
                val credit = if (official) "alerts.in.ua, checked " + history.fetchedAt.checkedAt(now) else {
                    val first = periods.minOf { it.startedAt }.atZone(ua.olex.alerts.model.outageZone)
                    "First recorded here · " + first.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
                }
                StatsCard(AlertStats.of(periods, asOf, span), span, before, official, credit)
            }
            if (visible.isEmpty()) EmptyState(Glyph.CHECK_CIRCLE, "No alerts recorded", "Last $days days")
            else {
                var limit by androidx.compose.runtime.saveable.rememberSaveable(month) { androidx.compose.runtime.mutableIntStateOf(60) }
                FamilyGroup("Alerts", visible.sortedByDescending { it.startedAt }.take(limit).map { p -> { place ->
                    val end = minOf(p.finishedAt ?: asOf, asOf)
                    val length = Duration.between(p.startedAt, end)
                    val inClass = classesDuring(state.timetable, state.schedule.settings?.weekShift == true, state.schedule.settings?.fridayOffset ?: 0, p.startedAt, end)
                    FamilyRow(place, p.startedAt.dayClock(),
                        listOfNotNull(if (p.finishedAt != end) "Active at ${asOf.checkedAt(now)} · ${length.words()}" else "${length.words()}, until ${end.clock()}",
                            inClass.takeIf { it.isNotEmpty() }?.let { if (it.size == 1) "During a class" else "During ${it.size} classes" }).joinToString("\n"))
                } })
                if (visible.size > limit) ua.olex.family.FamilyButton("Show more · $limit of ${visible.size}", { limit += 60 })
            }
        }
        state.outlook?.let {
            if (history != null) AlertRhythm(it)
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Historical model", "Accuracy and phone observations", leading = { ua.olex.family.EntryIcon(Glyph.INSIGHTS) }, onClick = onOutlook) })
        }

    }
}

@Composable
private fun StatsCard(stats: AlertStats, days: Long, before: AlertStats?, official: Boolean, checked: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(checked, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        fun durationLabel(time: Duration) = if (time.isZero) "0 min" else
            time.words().replace(" min", "\u00a0min").replace(" h", "\u00a0h")
        val share = stats.total.toMillis() * 100.0 / Duration.ofDays(days).toMillis()
        ua.olex.family.StatGrid(listOfNotNull(
            "Alerts" to stats.count.toString(),
            "Total time" to durationLabel(stats.total),
            "Longest" to durationLabel(stats.longest),
            if (official) "Time under alert" to (if (share < 10) "%.1f%%" else "%.0f%%").format(java.util.Locale.ENGLISH, share) else null,
        ))
        before?.let { b ->
            val change = stats.count - b.count
            Text("Previous 7 days · ${b.count} ${if (b.count == 1) "alert" else "alerts"} · ${if (b.count == 0) "0 min" else b.total.words()}. " +
                when { change > 0 -> "$change more in the last 7 days."; change < 0 -> "${-change} fewer in the last 7 days."; else -> "Unchanged." },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!official) Text("Add a token in Settings for 30 days of regional history.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (official && stats.count > 0) {
            Text("Time under alert by hour", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoursChart(stats.timeByHour)
        }

    }
}
