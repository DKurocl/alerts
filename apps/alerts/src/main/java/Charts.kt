package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.drawText
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Text inside a chart. It ignores the system font scale, because a chart has a fixed height, and it never covers a label already placed:
 * pass the list of rectangles taken so far and a label that would collide is skipped (returns null). The label is kept inside the canvas.
 */
internal fun DrawScope.chartText(
    measurer: TextMeasurer, text: String, x: Float, y: Float, anchor: Float, colour: Color, points: Float = 10f,
    taken: MutableList<Rect>? = null, weight: FontWeight = FontWeight.Normal,
): Rect? {
    val laid = measurer.measure(text, TextStyle(color = colour, fontSize = (points / fontScale).sp, fontWeight = weight), maxLines = 1, softWrap = false)
    val left = (x - laid.size.width * anchor).coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f))
    val box = Rect(left, y, left + laid.size.width, y + laid.size.height)
    if (taken != null && taken.any { it.inflate(3.dp.toPx()).overlaps(box) }) return null
    drawText(laid, topLeft = Offset(left, y))
    taken?.add(box)
    return box
}

private fun hoursWord(minutes: Long) = Duration.ofMinutes(minutes).let { d -> if (d.toMinutesPart() == 0) "${d.toHours()} h" else if (d.toHours() == 0L) "${d.toMinutes()} min" else "${d.toHours()} h ${d.toMinutesPart()}" }

/**
 * One day of outages on a 24 hour axis: power on is the calm track, each outage is a block that says how long it is,
 * its start and end sit above it, the axis counts every three hours, and a mark shows where the day is now.
 */
@Composable
internal fun DayTimeline(date: LocalDate, intervals: List<OutageInterval>, now: Instant? = null) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val total = Duration.between(start, end).toMillis().toFloat()
    val description = if (intervals.isEmpty()) "No outages" else "Outages: " + intervals.joinToString(", ") { it.label(date) + if (it.kind == OutageKind.POSSIBLE) ", possible" else "" }
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Canvas(Modifier.padding(16.dp).fillMaxWidth().height(82.dp).semantics { contentDescription = description }) {
            val barTop = 20.dp.toPx(); val barHeight = 36.dp.toPx(); val axisY = barTop + barHeight + 6.dp.toPx()
            fun at(t: Instant) = size.width * (Duration.between(start, t).toMillis() / total).coerceIn(0f, 1f)
            drawRoundRect(cs.onSurface.copy(alpha = 0.1f), Offset(0f, barTop), Size(size.width, barHeight), CornerRadius(12.dp.toPx()))
            val taken = mutableListOf<Rect>()
            for (hour in 0..24 step 3) {
                val x = size.width * hour / 24f
                if (hour in 1..23) drawLine(cs.outline.copy(alpha = 0.28f), Offset(x, barTop + 6.dp.toPx()), Offset(x, barTop + barHeight - 6.dp.toPx()), 1.dp.toPx())
                chartText(measurer, "%02d".format(hour), x, axisY, 0.5f, cs.onSurfaceVariant)
            }
            val blocks = intervals.filter { it.end > start && it.start < end }.sortedBy { it.start }
            for (block in blocks) {
                val left = at(block.start); val right = at(block.end)
                if (right <= left) continue
                val planned = block.kind == OutageKind.PLANNED
                drawRoundRect(if (planned) cs.primary else cs.primary.copy(alpha = 0.32f), Offset(left + 1.dp.toPx(), barTop), Size((right - left - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()), barHeight), CornerRadius(8.dp.toPx()))
                val minutes = Duration.between(maxOf(block.start, start), minOf(block.end, end)).toMinutes()
                if (right - left > 24.dp.toPx()) chartText(measurer, hoursWord(minutes), (left + right) / 2, barTop + barHeight / 2 - 7.dp.toPx(), 0.5f, if (planned) cs.onPrimary else cs.onSurface, 11f, weight = FontWeight.Medium)
                chartText(measurer, block.label(date), (left + right) / 2, 0f, 0.5f, cs.onSurface, 10f, taken)
            }
            if (now != null && now >= start && now < end) {
                val x = at(now)
                drawLine(cs.onSurface, Offset(x, barTop - 4.dp.toPx()), Offset(x, barTop + barHeight), 2.dp.toPx())
                drawCircle(cs.onSurface, 4.dp.toPx(), Offset(x, barTop - 4.dp.toPx()))
            }
        }
    }
}

/** Alerts per hour of the day over the chosen period: a bar per hour, the busiest one named, the axis counting every three hours. */
@Composable
internal fun HoursChart(hours: IntArray) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val peak = hours.max().coerceAtLeast(1)
    val busiest = hours.indexOf(hours.max())
    val description = "Hours of the day under alert. Busiest at %02d:00, under alert %d times in the period.".format(busiest, hours[busiest])
    Canvas(Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = description }) {
        val top = 18.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val slot = size.width / 24f; val gap = 2.dp.toPx()
        drawLine(cs.outlineVariant, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
        for (hour in 0 until 24) {
            val high = (bottom - top) * hours[hour] / peak
            if (hours[hour] > 0) drawRoundRect(if (hour == busiest) cs.primary else cs.secondary.copy(alpha = 0.55f), Offset(hour * slot + gap / 2, bottom - high), Size(slot - gap, high), CornerRadius(3.dp.toPx()))
        }
        for (hour in 0..24 step 3) chartText(measurer, "%02d".format(hour), size.width * hour / 24f, bottom + 4.dp.toPx(), 0.5f, cs.onSurfaceVariant)
        chartText(measurer, "%02d:00".format(busiest), (busiest + 0.5f) * slot, 0f, 0.5f, cs.onSurface, 10f, weight = FontWeight.Medium)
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
    // The red of the map's alerts, so "more alert" reads the same here and there; the quiet cells are the card's own grey.
    val dark = cs.surface.luminance() < 0.5f
    val low = cs.onSurface.copy(alpha = 0.08f); val high = if (dark) Color(0xFFFF5A52) else Color(0xFFD7261E)
    val description = "Share of time with an alert, by weekday and hour. Busiest around %02d:00, quietest from %02d:00 for four hours.".format(busiest, quietFrom)
    GroupTitle("Historical alert patterns")
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.fillMaxWidth().height(136.dp).semantics { contentDescription = description }) {
                val left = 28.dp.toPx(); val rows = 7; val rowHeight = 16.dp.toPx(); val cw = (size.width - left) / 24f; val gap = 1.5.dp.toPx()
                val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                for (d in 0 until rows) {
                    chartText(measurer, days[d], 0f, d * rowHeight + (rowHeight - 12.dp.toPx()) / 2, 0f, cs.onSurfaceVariant, 10f)
                    for (h in 0 until 24) drawRoundRect(lerp(low, high, (grid[d][h] / peak).toFloat().coerceIn(0f, 1f)), Offset(left + h * cw + gap / 2, d * rowHeight + gap / 2), Size(cw - gap, rowHeight - gap), CornerRadius(3.dp.toPx()))
                }
                for (hour in 0..24 step 3) chartText(measurer, "%02d".format(hour), left + hour * cw, rows * rowHeight + 4.dp.toPx(), 0.5f, cs.onSurfaceVariant)
            }
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Less", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                for (k in 0..4) androidx.compose.foundation.layout.Box(Modifier.size(12.dp).background(lerp(low, high, k / 4f), RoundedCornerShape(3.dp)))
                Text("More", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Text("Busiest around %02d:00, quietest %02d:00 to %02d:00. Official history up to ${model.trainedThrough.format(longDate)}."
                .format(busiest, quietFrom, (quietFrom + 4) % 24), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}
