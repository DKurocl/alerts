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
import ua.olex.alerts.model.AlertStats
import ua.olex.alerts.model.alertsByHour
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
internal fun HistoryScreen(state: AppState, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, onOutlook: () -> Unit, modifier: Modifier = Modifier) {
    val now = state.schedule.now
    val queue = state.schedule.settings?.queue
    PageScaffold("History", onBack = null, modifier = modifier, bottomBar = bottomBar, actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) }) {
        val history = state.history
        val periods = history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST }.orEmpty()
        if (history == null && state.schedule.settings?.hasToken != true) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "No alerts recorded yet", "Alerts at home are saved on this phone from now on, and the statistics appear here.") })
        } else if (history == null) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Loading the last 30 days", "alerts.in.ua allows two history requests a minute, so this can take a moment.") })
        } else {
            // The same choice of period as the power statistics: the last week against the last month (all that is loaded).
            var month by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
            val days = if (month) 30L else 7L
            val since = now.minus(Duration.ofDays(days))
            val visible = periods.filter { (it.finishedAt ?: now) > since && it.startedAt <= now }
            ua.olex.family.GroupTitle(if (periods.firstOrNull()?.id?.startsWith("own-") == true) "Home alert record" else "Khmelnytska oblast")
            ua.olex.family.ConnectedChoice(listOf("Week", "Month"), if (month) 1 else 0, { month = it == 1 }, Modifier.fillMaxWidth())
            ua.olex.family.ChoiceContent(if (month) 1 else 0) { shown -> val days = if (shown == 1) 30L else 7L
            // The week before, for the week only, and only from the official history (this phone's own record has no known start).
            val official = periods.firstOrNull()?.id?.startsWith("own-") != true
            val before = if (shown == 0 && official) now.minus(Duration.ofDays(7)).let { cut ->
                AlertStats.of(periods.filter { it.startedAt < cut }.map { if ((it.finishedAt ?: now) > cut) it.copy(finishedAt = cut) else it }, cut, 7)
            } else null
            StatsCard(AlertStats.of(periods, now, days), days, before, official, if (!official) "Phone records only · first alert " + (periods.minOf { it.startedAt }.atZone(ua.olex.alerts.model.outageZone).format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))) else "alerts.in.ua, checked " + history.fetchedAt.checkedAt(now), alertsByHour(periods, now, days = days)) }
            if (visible.isEmpty()) EmptyState(Glyph.CHECK_CIRCLE, "No alerts recorded in this period", "No entries in the selected ${days} days.")
            else FamilyGroup("Alerts", visible.sortedByDescending { it.startedAt }.take(60).map { p -> { place ->
                val length = Duration.between(p.startedAt, p.finishedAt ?: now)
                val inClass = classesDuring(state.timetable, state.schedule.settings?.weekShift == true, state.schedule.settings?.fridayOffset ?: 0, p.startedAt, p.finishedAt ?: now)
                FamilyRow(place, p.startedAt.dayClock(),
                    listOfNotNull(if (p.finishedAt == null) "Still active, ${length.words()} so far" else "${length.words()}, until ${p.finishedAt!!.clock()}",
                        inClass.takeIf { it.isNotEmpty() }?.let { if (it.size == 1) "During a class" else "During ${it.size} classes" }).joinToString("\n"))
            } })
        }
        state.outlook?.let {
            AlertRhythm(it)
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Historical model", "Validation and phone observations", onClick = onOutlook) })
        }
        val outages = state.pastSchedules.filter { it.queue == queue }.sortedByDescending { it.date }
            .map { it to mergeOutages(it.intervals).filter { i -> i.kind == OutageKind.PLANNED } }.filter { it.second.isNotEmpty() }
        if (queue != null && outages.isNotEmpty()) FamilyGroup("Planned power outages", outages.take(30).map { (row, planned) -> { place ->
            FamilyRow(place, row.date.format(dayFormat), planned.joinToString(", ") { it.label(row.date) },
                trailing = { Text(Duration.ofMillis(planned.sumOf { Duration.between(it.start, it.end).toMillis() }).hm(), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false) })
        } })
    }
}

@Composable
private fun StatsCard(stats: AlertStats, days: Long, before: AlertStats?, official: Boolean, checked: String, hours: IntArray) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(checked, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val share = stats.total.toMillis() * 100.0 / Duration.ofDays(days).toMillis()
        ua.olex.family.StatGrid(listOfNotNull(
            "Alerts" to stats.count.toString(),
            "Total time" to if (stats.count == 0) "0 min" else stats.total.words(),
            "Longest" to if (stats.count == 0) "0 min" else stats.longest.words(),
            if (official) "Time under alert" to (if (share < 10) "%.1f%%" else "%.0f%%").format(java.util.Locale.ENGLISH, share) else null,
        ))
        before?.let { b ->
            val change = stats.count - b.count
            Text("Week before: ${b.count} ${if (b.count == 1) "alert" else "alerts"}, ${if (b.count == 0) "0" else b.total.words()}. " +
                when { change > 0 -> "$change more this week."; change < 0 -> "${-change} fewer this week."; else -> "The same number this week." },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!official) Text("Only alerts observed by this phone are counted. Add a history token in Settings for the regional 30-day record.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (official && stats.count > 0) {
            Text("Hours of the day under alert", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoursChart(hours)
        }

    }
}
