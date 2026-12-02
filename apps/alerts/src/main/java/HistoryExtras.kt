package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.olex.alerts.model.OutlookModel
import ua.olex.alerts.model.outageZone
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.LocalDate

/** A text size that ignores the system font scale, for the labels of a chart that has a fixed height. */
@Composable
internal fun fixedSp(size: Float): androidx.compose.ui.unit.TextUnit = (size / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp

/** When alerts happen: the share of the time an alert was on in the oblast, by weekday and hour, over the last 12 months of the official history. */
@Composable
internal fun AlertRhythm(model: OutlookModel) {
    val grid = model.onShare.takeIf { it.size == 7 && it.all { row -> row.size == 24 } } ?: return
    val byHour = DoubleArray(24) { h -> grid.sumOf { it[h] } / 7 }
    val busiest = byHour.indices.maxByOrNull { byHour[it] } ?: 0
    val quietFrom = (0 until 24).minByOrNull { start -> (0 until 4).sumOf { byHour[(start + it) % 24] } } ?: 0
    val peak = grid.maxOf { it.max() }.coerceAtLeast(0.0001)
    val cs = MaterialTheme.colorScheme
    val low = cs.secondaryContainer.copy(alpha = 0.55f); val high = cs.error
    val description = "Share of time with an alert, by weekday and hour. Busiest around %02d:00, quietest from %02d:00 for four hours.".format(busiest, quietFrom)
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("When alerts happen", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().semantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Chart labels keep their size whatever the system font, so they stay on their rows.
                Column(Modifier.width(16.dp).height(112.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    "MTWTFSS".forEach { Text(it.toString(), style = MaterialTheme.typography.labelSmall.copy(fontSize = fixedSp(10f)), color = cs.onSurfaceVariant) }
                }
                Canvas(Modifier.weight(1f).height(112.dp)) {
                    val cw = size.width / 24f; val ch = size.height / 7f; val gap = 1.5.dp.toPx()
                    for (d in 0 until 7) for (h in 0 until 24) {
                        drawRoundRect(lerp(low, high, (grid[d][h] / peak).toFloat().coerceIn(0f, 1f)), Offset(h * cw + gap / 2, d * ch + gap / 2), Size(cw - gap, ch - gap), CornerRadius(3.dp.toPx()))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 22.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontSize = fixedSp(10f)), color = cs.onSurfaceVariant) }
            }
            Text("Busiest around %02d:00, quietest %02d:00 to %02d:00. Official history to ${model.trainedThrough}."
                .format(busiest, quietFrom, (quietFrom + 4) % 24), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/** Hours without power per day for the owner's subqueue over the last two weeks, from the schedules the phone has kept. */
@Composable
internal fun PowerWeeks(state: AppState) {
    val queue = state.schedule.settings?.queue ?: return
    val today = state.schedule.now.atZone(outageZone).toLocalDate()
    val rows = (state.pastSchedules + state.schedule.rows).filter { it.queue == queue }.groupBy { it.date }
    val days = (13 downTo 0).map { today.minusDays(it.toLong()) }
    val hours = days.map { d -> rows[d]?.firstOrNull()?.let { daySummary(d, it.intervals).off.toMinutes() / 60.0 } }
    if (hours.count { it != null } < 3) return
    val known = hours.filterNotNull()
    val peak = known.max().coerceAtLeast(1.0)
    val cs = MaterialTheme.colorScheme
    val thisWeek = days.indices.filter { days[it] > today.minusDays(7) }.mapNotNull { hours[it] }.sum()
    val lastWeek = days.indices.filter { days[it] <= today.minusDays(7) }.mapNotNull { hours[it] }.sum()
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Power, subqueue $queue", style = MaterialTheme.typography.titleMedium)
            Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = "Planned hours without power per day, last two weeks. Last 7 days ${"%.0f".format(thisWeek)} hours, the 7 before ${"%.0f".format(lastWeek)} hours." }) {
                val slot = size.width / 14f; val gap = 4.dp.toPx()
                hours.forEachIndexed { i, h ->
                    if (h == null) { drawRoundRect(cs.secondaryContainer.copy(alpha = 0.4f), Offset(i * slot + gap / 2, size.height - 3.dp.toPx()), Size(slot - gap, 3.dp.toPx()), CornerRadius(1.5.dp.toPx())); return@forEachIndexed }
                    val bar = (size.height * (h / peak)).toFloat().coerceAtLeast(3.dp.toPx())
                    drawRoundRect(if (i == hours.lastIndex) cs.primary else cs.secondary.copy(alpha = 0.65f), Offset(i * slot + gap / 2, size.height - bar), Size(slot - gap, bar), CornerRadius(4.dp.toPx()))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                days.forEachIndexed { i, d -> if (i % 3 == 1 || i == days.lastIndex) Text(d.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall.copy(fontSize = fixedSp(10f)), color = cs.onSurfaceVariant) }
            }
            Text("Last 7 days ${Duration.ofMinutes((thisWeek * 60).toLong()).hm()}" + (if (lastWeek > 0) ", the 7 before ${Duration.ofMinutes((lastWeek * 60).toLong()).hm()}" else ""),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}
