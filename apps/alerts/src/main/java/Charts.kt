package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.OutlookModel
import ua.olex.alerts.model.outageZone
import ua.olex.family.GroupTitle
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Carry-over outages have no full schedule yet. Keep the exact times outside the narrow bars. */
@Composable
internal fun DayTimeline(date: LocalDate, intervals: List<OutageInterval>, now: Instant? = null) {
    val cs = MaterialTheme.colorScheme
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val blocks = intervals.filter { it.end > start && it.start < end }.sortedBy { it.start }
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (block in blocks) {
                val duration = Duration.between(maxOf(block.start, start), minOf(block.end, end))
                val kind = if (block.kind == OutageKind.POSSIBLE) "Possible" else "Planned"
                val times = block.label(date)
                Text("$kind · $times · ${duration.words()}",
                    modifier = Modifier.clearAndSetSemantics { contentDescription = "$kind outage, $times, ${duration.words()}" },
                    style = MaterialTheme.typography.labelLarge)
            }
            Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                val top = 8.dp.toPx()
                val height = size.height - top
                fun at(t: Instant): Float = when {
                    t <= start -> 0f
                    t >= end -> size.width
                    else -> size.width * t.atZone(outageZone).toLocalTime().toSecondOfDay() / 86400f
                }
                drawRoundRect(cs.onSurface.copy(alpha = 0.1f), Offset(0f, top), Size(size.width, height), CornerRadius(12.dp.toPx()))
                for (block in blocks) {
                    val left = at(block.start)
                    val right = at(block.end)
                    if (right <= left) continue
                    val fill = if (block.kind == OutageKind.PLANNED) cs.primary else cs.primary.copy(alpha = 0.32f)
                    drawRoundRect(fill, Offset(left, top), Size(right - left, height), CornerRadius(8.dp.toPx()))
                }
                if (now != null && now >= start && now < end) {
                    val x = at(now)
                    drawLine(cs.onSurface, Offset(x, top / 2), Offset(x, size.height), 2.dp.toPx())
                    drawCircle(cs.onSurface, 4.dp.toPx(), Offset(x, top / 2))
                }
            }
            HourAxis(Modifier.clearAndSetSemantics { })
        }
    }
}

/** Each bar is elapsed time in that local hour across the selected period. */
@Composable
internal fun HoursChart(hours: List<Duration>) {
    val cs = MaterialTheme.colorScheme
    val peak = hours.max()
    if (peak.isZero) return
    val peakHours = hours.indices.filter { hours[it] == peak }
    val description = hours.indices.filterNot { hours[it].isZero }.joinToString(", ") {
        "%02d:00".format(it) + " " + hours[it].words()
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val peakLabel = if (peakHours.size == 1) {
            val hour = peakHours.single()
            "%02d:00 to %02d:00 · %s".format(hour, hour + 1, peak.words())
        } else {
            val where = if (peakHours.size <= 3) peakHours.joinToString(", ") { "%02d:00".format(it) }
                else "${peakHours.size} highlighted hours"
            "${peak.words()} each · $where"
        }
        Text("Peak · $peakLabel",
            style = MaterialTheme.typography.labelLarge, color = cs.primary)
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
            val slot = size.width / hours.size
            val gap = 2.dp.toPx()
            drawLine(cs.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            hours.forEachIndexed { hour, duration ->
                if (!duration.isZero) {
                    val high = size.height * duration.toNanos() / peak.toNanos()
                    drawRoundRect(if (duration == peak) cs.primary else cs.secondary.copy(alpha = 0.65f),
                        Offset(hour * slot + gap / 2, size.height - high), Size(slot - gap, high), CornerRadius(3.dp.toPx()))
                }
            }
        }
        HourAxis(Modifier.clearAndSetSemantics { })
    }
}

/** When alerts happen: the share of the time an alert was on in the oblast, by weekday and hour, over the last 12 months of the official history. */
@Composable
internal fun AlertRhythm(model: OutlookModel) {
    val grid = model.onShare.takeIf { it.size == 7 && it.all { row -> row.size == 24 } } ?: return
    val byHour = DoubleArray(24) { h -> grid.sumOf { it[h] } / 7 }
    val busiest = byHour.indices.maxByOrNull { byHour[it] } ?: 0
    val quietFrom = (0 until 24).minByOrNull { start -> (0 until 4).sumOf { byHour[(start + it) % 24] } } ?: 0
    val peak = grid.maxOf { it.max() }.coerceAtLeast(0.0001)
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val dayStyle = MaterialTheme.typography.labelMedium
    val labelWidth = with(LocalDensity.current) {
        days.maxOf { measurer.measure(it, dayStyle).size.width }.toDp() + 8.dp
    }
    // The red of the map's alerts, so "more alert" reads the same here and there; the quiet cells are the card's own grey.
    val dark = cs.surface.luminance() < 0.5f
    val low = cs.onSurface.copy(alpha = 0.08f); val high = if (dark) Color(0xFFFF5A52) else Color(0xFFD7261E)
    val description = "Share of time with an alert, by weekday and hour. Busiest around %02d:00, quietest from %02d:00 for four hours.".format(busiest, quietFrom)
    GroupTitle("Historical alert patterns")
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.clearAndSetSemantics { contentDescription = description }) {
                days.forEachIndexed { day, name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.width(labelWidth), style = dayStyle, color = cs.onSurfaceVariant)
                        Canvas(Modifier.weight(1f).height(with(LocalDensity.current) { dayStyle.lineHeight.toDp() })) {
                            val cw = size.width / 24f
                            val gap = 1.5.dp.toPx()
                            for (hour in 0 until 24) {
                                val fill = lerp(low, high, (grid[day][hour] / peak).toFloat().coerceIn(0f, 1f))
                                drawRoundRect(fill, Offset(hour * cw + gap / 2, gap / 2),
                                    Size(cw - gap, size.height - gap), CornerRadius(3.dp.toPx()))
                            }
                        }
                    }
                }
                HourAxis(Modifier.padding(start = labelWidth, top = 4.dp))
            }
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Less", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                for (k in 0..4) androidx.compose.foundation.layout.Box(Modifier.size(12.dp).background(lerp(low, high, k / 4f), RoundedCornerShape(3.dp)))
                Text("More", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Text("Peak %02d:00 · Quietest %02d:00 to %02d:00\nHistory through ${model.trainedThrough.format(longDate)}."
                .format(busiest, quietFrom, (quietFrom + 4) % 24), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}
