package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.AlertStats
import ua.olex.alerts.model.alertsByHour
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.family.EmptyState
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration

/** The last 30 days: alerts in the oblast (count, total, longest, each one) and the outages that were scheduled for the chosen subqueue. */
@Composable
internal fun HistoryScreen(state: AppState, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val now = state.schedule.now
    val queue = state.schedule.settings?.queue
    PageScaffold("History", onBack = null, modifier = modifier, bottomBar = bottomBar, actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) }) {
        state.outlook?.let { AlertRhythm(it) }
        PowerWeeks(state)
        val history = state.history
        val periods = history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST }.orEmpty()
        if (state.schedule.settings?.hasToken == false) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Alert history needs the alerts.in.ua token", "The free token from alerts.in.ua adds the last 30 days. Tap to add it.", leading = { EntryIcon(Glyph.VPN_KEY) }, onClick = onSettings) })
        } else if (history == null) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Loading the last 30 days", "alerts.in.ua allows two history requests a minute, so this can take a moment.", leading = { EntryIcon(Glyph.HISTORY) }) })
        } else {
            val stats = AlertStats.of(periods, now)
            StatsCard(stats, history.fetchedAt.checkedAt(now), alertsByHour(periods, now))
            if (periods.isEmpty()) EmptyState(Glyph.CHECK_CIRCLE, "No alerts in 30 days", "Nothing reported for Khmelnytska oblast.")
            else FamilyGroup("Alerts", periods.sortedByDescending { it.startedAt }.take(60).map { p -> { place ->
                val length = Duration.between(p.startedAt, p.finishedAt ?: now)
                FamilyRow(place, p.startedAt.dayClock(), if (p.finishedAt == null) "Still active, ${length.words()} so far" else "${length.words()}, until ${p.finishedAt!!.clock()}", leading = { EntryIcon(Glyph.WARNING) })
            } })
        }
        val outages = state.pastSchedules.filter { it.queue == queue }.sortedByDescending { it.date }
            .map { it to mergeOutages(it.intervals).filter { i -> i.kind == OutageKind.PLANNED } }.filter { it.second.isNotEmpty() }
        if (queue != null && outages.isNotEmpty()) FamilyGroup("Scheduled outages, subqueue $queue", outages.take(30).map { (row, planned) -> { place ->
            FamilyRow(place, row.date.format(dayFormat), planned.joinToString(", ") { it.label(row.date) } + "  (" + Duration.ofMillis(planned.sumOf { Duration.between(it.start, it.end).toMillis() }).words() + ")", leading = { EntryIcon(Glyph.BOLT) })
        } })
    }
}

@Composable
private fun StatsCard(stats: AlertStats, checked: String, hours: IntArray) {
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("${stats.count}", if (stats.count == 1) "alert" else "alerts")
                Stat(if (stats.count == 0) "0" else stats.total.words(), "in total")
                Stat(if (stats.count == 0) "0" else stats.longest.words(), "longest")
            }
            if (stats.count > 0) HoursChart(hours)
            Text("Last 30 days. alerts.in.ua, checked $checked", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Alerts per hour of the day over 30 days, one bar per hour, the busiest hour in the accent colour. */
@Composable
private fun HoursChart(hours: IntArray) {
    val peak = hours.max().coerceAtLeast(1)
    val busiest = hours.indexOf(hours.max())
    val bar = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.secondaryContainer
    val description = "Alerts by hour of the day. Busiest at %02d:00 with %d alerts in 30 days.".format(busiest, hours[busiest])
    Column(Modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val slot = size.width / 24f
            val gap = 2.dp.toPx()
            for (hour in 0 until 24) {
                val h = size.height * hours[hour] / peak
                if (hours[hour] > 0) drawRoundRect(if (hour == busiest) bar else rest, Offset(hour * slot + gap / 2, size.height - h), Size(slot - gap, h), CornerRadius(3.dp.toPx()))
                else drawRoundRect(rest.copy(alpha = 0.4f), Offset(hour * slot + gap / 2, size.height - 2.dp.toPx()), Size(slot - gap, 2.dp.toPx()), CornerRadius(1.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (label in listOf("00", "06", "12", "18", "24")) Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
