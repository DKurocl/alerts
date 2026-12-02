package ua.olex.alerts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.Glyph
import ua.olex.family.Surfaces
import ua.olex.family.Symbol
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** What the subqueue is doing at [now] on [date]: the line that matters first, and the one under it. */
internal data class PowerStatus(val headline: String, val detail: String?, val off: Boolean)

internal fun powerStatus(date: LocalDate, windows: List<OutageInterval>, now: Instant, today: Boolean): PowerStatus {
    val planned = windows.filter { it.kind == OutageKind.PLANNED }.sortedBy { it.start }
    val possible = windows.filter { it.kind == OutageKind.POSSIBLE }
    if (planned.isEmpty()) {
        return if (possible.isEmpty()) PowerStatus("No outages planned", null, false)
        else PowerStatus("Outages are possible", possible.joinToString(", ") { it.label(date) }, false)
    }
    fun end(window: OutageInterval) = window.label(date).substringAfter('-')
    if (!today) {
        val off = daySummary(date, planned).off
        val count = planned.size
        return PowerStatus("${off.compact()} without power", "$count outage" + (if (count > 1) "s" else "") + ", first at " + planned.first().label(date).substringBefore('-'), false)
    }
    val current = planned.firstOrNull { now >= it.start && now < it.end }
    val next = planned.firstOrNull { it.start > now }
    return when {
        current != null -> PowerStatus("No power until ${end(current)}", next?.let { "Next outage ${it.label(date)}" } ?: "No more outages today", true)
        next != null -> PowerStatus("Power is on", "Next outage ${next.label(date)}", false)
        else -> PowerStatus("Power is on", "No more outages today", false)
    }
}

/** 8 h, 8.5 h, 45 min: the shortest honest way to say a length of time. */
internal fun Duration.compact(): String {
    val minutes = toMinutes()
    if (minutes < 60) return "$minutes min"
    val hours = minutes / 60.0
    return if (minutes % 60 == 0L) "${minutes / 60} h" else "%.1f h".format(java.util.Locale.ENGLISH, hours)
}

/**
 * Your subqueue today, as one card: the status first, the day as one bar, the times under it. The only place the day is told
 * in detail; the numbers and the other subqueues sit below and use the same bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PowerHero(
    date: LocalDate, queue: QueueId, windows: List<OutageInterval>, now: Instant, today: Boolean, note: String?, onQueue: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val status = powerStatus(date, windows, now, today)
    val description = status.headline + (status.detail?.let { ". $it" } ?: "")
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(date.format(dayFormat), style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                Surface(
                    onClick = onQueue, shape = RoundedCornerShape(50), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Subqueue $queue. Change" },
                ) {
                    Row(Modifier.padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Symbol(Glyph.BOLT, size = 18.dp, color = cs.onSecondaryContainer, filled = true)
                        Text(queue.toString(), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Column(Modifier.semantics(mergeDescendants = true) { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(status.headline, style = MaterialTheme.typography.headlineSmall, color = if (status.off) cs.primary else cs.onSurface)
                if (status.detail != null) Text(status.detail, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DayBar(date, windows, if (today) now else null, 36.dp)
                HourAxis()
            }
            if (windows.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                windows.forEach { window ->
                    val planned = window.kind == OutageKind.PLANNED
                    Surface(shape = RoundedCornerShape(12.dp), color = if (planned) cs.primaryContainer else Color.Transparent,
                        contentColor = if (planned) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        border = if (planned) null else androidx.compose.foundation.BorderStroke(1.dp, cs.outlineVariant)) {
                        Text(window.label(date) + if (planned) "" else " possible", style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/** One day on a bar: the calm track is power on, each outage a rounded block, a mark where the day is now. Same bar everywhere on the page. */
@Composable
internal fun DayBar(date: LocalDate, intervals: List<OutageInterval>, now: Instant?, barHeight: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val track = cs.onSurface.copy(alpha = 0.1f)
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val millis = Duration.between(start, end).toMillis().toFloat()
    val over = if (now != null) 6.dp else 0.dp
    Canvas(modifier.fillMaxWidth().height(barHeight + over * 2)) {
        val top = over.toPx(); val h = barHeight.toPx()
        drawRoundRect(track, Offset(0f, top), Size(size.width, h), CornerRadius(h / 2))
        listOf(OutageKind.POSSIBLE, OutageKind.PLANNED).forEach { kind ->
            intervals.filter { it.kind == kind }.forEach { interval ->
                val left = (Duration.between(start, interval.start).toMillis() / millis).coerceIn(0f, 1f)
                val right = (Duration.between(start, interval.end).toMillis() / millis).coerceIn(0f, 1f)
                if (right > left) {
                    val gap = 1.dp.toPx()
                    val width = (size.width * (right - left) - 2 * gap).coerceAtLeast(h.coerceAtMost(4.dp.toPx()))
                    drawRoundRect(if (kind == OutageKind.PLANNED) cs.primary else cs.primary.copy(alpha = 0.3f),
                        Offset(size.width * left + gap, top), Size(width, h), CornerRadius(h / 2))
                }
            }
        }
        if (now != null && now >= start && now < end) {
            val x = size.width * (Duration.between(start, now).toMillis() / millis)
            drawRoundRect(cs.onSurface, Offset(x - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(1.5.dp.toPx()))
        }
    }
}

/** 00 06 12 18 24 under a bar; each label leans into the bar's edges so the first and last never spill out. */
@Composable
internal fun HourAxis(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val labels = listOf("00", "06", "12", "18", "24")
    Layout(
        content = { labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) } },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val height = placeables.maxOf { it.height }
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, p -> p.place(((constraints.maxWidth - p.width) * i / 4f).toInt(), 0) }
        }
    }
}

/** The day in three numbers, as tiles: how long without power, the longest stretch with it, and when the oblast is hit hardest. */
@Composable
internal fun DayStats(state: ScheduleState, queue: QueueId, date: LocalDate) {
    val today = daySummary(date, queueDay(state, date)[queue].orEmpty())
    val load = loadByHour(state, date)
    val yesterday = state.past.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }?.let { daySummary(it.date, it.intervals) }
    val peak = load?.indices?.maxByOrNull { load[it] }
    val tiles = buildList {
        add(Tile(if (today.outages == 0) "None" else today.off.compact(), "Without power", yesterday?.let { "Yesterday ${it.off.compact()}" }))
        if (today.outages > 0 && today.bestFrom != null) {
            val from = today.bestFrom.atZone(outageZone).format(timeFormat)
            val to = today.bestTo!!.atZone(outageZone).let { if (it.toLocalDate() > date) "24:00" else it.format(timeFormat) }
            add(Tile(today.best.compact(), "Longest with power", "$from-$to"))
        }
        if (load != null && peak != null && load[peak] > 0) add(Tile("%02d:00".format(peak), "Busiest hour", "${load[peak]} of 12 queues off"))
    }
    if (tiles.size < 2) return
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(UiTokens.rowGap * 4)) {
        tiles.forEach { tile ->
            Surface(color = Surfaces.card, shape = RoundedCornerShape(24.dp), modifier = Modifier.weight(1f).fillMaxHeight()
                .semantics(mergeDescendants = true) { contentDescription = "${tile.label}: ${tile.value}" + (tile.note?.let { ", $it" } ?: "") }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tile.value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(tile.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (tile.note != null) Text(tile.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
                }
            }
        }
    }
}

private data class Tile(val value: String, val label: String, val note: String?)

/**
 * The other eleven subqueues, kept out of the way: one row to open them, then every subqueue on the same bar as yours. Opens by
 * itself when no subqueue is chosen yet, and then a tap on a row chooses it.
 */
@Composable
internal fun AllQueues(state: ScheduleState, date: LocalDate, selected: QueueId?, onPick: ((QueueId) -> Unit)?) {
    val byQueue = queueDay(state, date)
    if (byQueue.values.all { it == null }) return
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(selected == null) }
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = if (open) "Hide subqueues" else "Show all subqueues") { open = !open }
                .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (selected == null) "All subqueues" else "Compare with other subqueues", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                Symbol(Glyph.EXPAND_MORE, Modifier.rotate(if (open) 180f else 0f), color = cs.onSurfaceVariant)
            }
            AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.padding(start = 12.dp, end = 20.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    byQueue.forEach { (queue, windows) ->
                        val mine = queue == selected
                        val words = when {
                            windows == null -> "not published"
                            windows.isEmpty() -> "no outages"
                            else -> windows.joinToString(", ") { it.label(date) }
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                .let { if (onPick != null) it.clickable(onClickLabel = "Use subqueue $queue") { onPick(queue) } else it }
                                .background(if (mine) cs.secondaryContainer else Color.Transparent, RoundedCornerShape(16.dp))
                                .padding(horizontal = 8.dp)
                                .semantics(mergeDescendants = true) { contentDescription = "Subqueue $queue: $words" + if (mine) ", yours" else "" },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(queue.toString(), style = MaterialTheme.typography.labelLarge, color = if (mine) cs.onSecondaryContainer else cs.onSurface,
                                modifier = Modifier.width(28.dp))
                            DayBar(date, windows.orEmpty(), state.now.takeIf { mine }, 12.dp, Modifier.weight(1f))
                        }
                    }
                    Box(Modifier.padding(start = 48.dp, top = 4.dp)) { HourAxis() }
                }
            }
        }
    }
}

/** The windows of [date] with what runs over midnight from the day before, for one subqueue. */
internal fun windowsOf(state: ScheduleState, date: LocalDate, queue: QueueId?): List<OutageInterval> {
    val midnight = date.atStartOfDay(outageZone).toInstant()
    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
    val carry = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
    return mergeOutages(carry + row?.intervals.orEmpty())
}
