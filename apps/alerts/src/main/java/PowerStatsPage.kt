package ua.olex.alerts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.outageZone
import ua.olex.family.ConnectedChoice
import ua.olex.family.EmptyState
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.LocalPowerSave
import ua.olex.family.PageScaffold
import ua.olex.family.RollingNumber
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortDay = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * Everything the saved schedules can say about the owner's subqueue: how much of the time the power was on, each day's hours, the records,
 * when in the day and the week it is usually off, and how the other subqueues did. The schedules are kept on the phone, so the page grows
 * with use; it never claims more than the operator published.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PowerStatsPage(state: ScheduleState, onBack: () -> Unit) {
    val queue = state.settings?.queue
    val today = state.now.atZone(outageZone).toLocalDate()
    var period by rememberSaveable { mutableIntStateOf(1) }
    val rows = remember(state.past, state.rows) { state.past + state.rows }
    val stats = remember(rows, queue, period, today) {
        queue?.let { powerStats(rows, it, listOf<Long?>(6, 29, null)[period]?.let { days -> today.minusDays(days) }, today) }
    }
    val first = remember(rows, queue) { rows.filter { it.queue == queue && it.date <= today }.minOfOrNull { it.date } }
    PageScaffold("Statistics", onBack) {
        ConnectedChoice(listOf("Week", "Month", "All"), period, { period = it }, Modifier.fillMaxWidth())
        if (stats == null || queue == null) {
            EmptyState(Glyph.INSIGHTS, "Nothing saved yet", "Every schedule that is checked is kept on this phone, and the numbers appear here.")
            return@PageScaffold
        }
        PowerShareCard(stats, queue)
        GroupTitle("Scheduled hours off per day")
        BarsCard(
            values = stats.days.takeLast(31).map { it.off.toMinutes() / 60.0 },
            highlight = stats.days.takeLast(31).indexOfFirst { it.date == today },
            height = 120.dp, unit = "h",
            from = stats.days.takeLast(31).first().date.format(shortDate), to = stats.days.last().date.format(shortDate),
            description = "Planned hours without power per day, ${stats.days.takeLast(31).size} days.",
            average = stats.days.takeLast(31).map { it.off.toMinutes() / 60.0 }.average(),
        )
        FamilyGroup("Records", records(stats))
        GroupTitle("Scheduled outages by hour")
        HourCard(stats.hourShare)
        val visibleDates = stats.days.map { it.date }.toSet()
        val outages = rows.distinctBy { it.date to it.queue }.filter { it.queue == queue && it.date in visibleDates }.sortedByDescending { it.date }
            .map { it to ua.olex.alerts.model.mergeOutages(it.intervals).filter { i -> i.kind == ua.olex.alerts.model.OutageKind.PLANNED } }.filter { it.second.isNotEmpty() }
        if (outages.isNotEmpty()) FamilyGroup("Planned power outages", outages.take(30).map { (row, planned) -> { place ->
            FamilyRow(place, row.date.format(dayFormat), planned.joinToString(", ") { it.label(row.date) },
                trailing = { Text(Duration.ofMillis(planned.sumOf { Duration.between(it.start, it.end).toMillis() }).hm(), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false) })
        } })
        GroupTitle("By weekday")
        WeekdayCard(stats.weekdayHours)
        GroupTitle("All subqueues")
        QueuesCard(stats, queue)
        Text(
            "Planned outages as Khmelnytskoblenergo published them, saved on this phone" + (first?.let { " since ${it.format(shortDate)}" } ?: "") +
                ". The real power can differ.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** The one number the page is about, in the strong colour of the theme. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PowerShareCard(stats: PowerStats, queue: QueueId) {
    val cs = MaterialTheme.colorScheme
    val percent = Math.round(stats.powerShare * 100).toInt().coerceIn(0, 100)
    val card = powerColors(PowerMode.ON)
    Surface(color = card.paper, contentColor = card.ink, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()
        .semantics(mergeDescendants = true) { contentDescription = "No outage scheduled for $percent percent of the recorded time, ${stats.totalOff.compact()} off over ${stats.days.size} days" }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Time without a scheduled outage", style = MaterialTheme.typography.titleSmall, color = card.ink)
            RollingNumber("$percent%", MaterialTheme.typography.displayLargeEmphasized, color = card.ink, tabular = true)
            Text("${stats.totalOff.compact().keepTogether()} off over ${stats.days.size} ${if (stats.days.size == 1) "day" else "days"}, ${stats.averageOff.compact().keepTogether()} a day",
                style = MaterialTheme.typography.bodyMedium, color = card.ink)
            stats.rank(queue)?.takeIf { stats.queues.size > 1 }?.let { rank ->
                Text("Rank $rank of ${stats.queues.size}, where 1 has the least time off", style = MaterialTheme.typography.bodyMedium, color = card.ink)
            }
        }
    }
}

private fun records(stats: PowerStats): List<@Composable (ua.olex.family.RowPlace) -> Unit> = buildList {
    stats.longestOutage?.let { day -> add { p -> FamilyRow(p, day.longestOff.compact(), "Longest outage, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.BOLT) }) } }
    stats.longestPower?.takeIf { !it.bestOn.isZero }?.let { day -> add { p -> FamilyRow(p, day.bestOn.compact(), "Longest with power, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.CHECK_CIRCLE) }) } }
    stats.worstDay?.let { day -> add { p -> FamilyRow(p, day.off.compact(), "Most off in a day, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.WARNING) }) } }
    stats.calmestDay?.takeIf { it.off < (stats.worstDay?.off ?: Duration.ZERO) }?.let { day ->
        add { p -> FamilyRow(p, if (day.off.isZero) "No outages" else day.off.compact(), "Calmest day, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.SPA) }) }
    }
}

@Composable
private fun CardColumn(content: @Composable () -> Unit) {
    Surface(color = Surfaces.card, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** A row of bars that grow in on the theme's spatial spring, one per value, [highlight] in the strong colour. */
@Composable
private fun BarsCard(values: List<Double>, highlight: Int, height: Dp, unit: String, from: String, to: String, description: String, average: Double? = null) {
    val cs = MaterialTheme.colorScheme
    val peak = values.max().coerceAtLeast(1.0)
    CardColumn {
        Text("Most ${"%.1f".format(Locale.ENGLISH, values.max()).removeSuffix(".0")} $unit" + (average?.let { ", dashed line is the average, ${"%.1f".format(Locale.ENGLISH, it).removeSuffix(".0")} $unit" } ?: ""), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }
            .drawWithContent {
                drawContent()
                if (average != null && average > 0) {
                    val y = size.height * (1f - (average / peak).toFloat().coerceIn(0f, 1f))
                    drawLine(cs.onSurface.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                }
            }, horizontalArrangement = Arrangement.spacedBy(if (values.size > 20) 2.dp else 4.dp), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, value ->
                Bar(value / peak, if (i == highlight) cs.primary else cs.primary.copy(alpha = 0.45f), Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(from, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(to, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun Bar(fraction: Double, color: Color, modifier: Modifier) {
    val still = LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current
    var shown by remember { mutableStateOf(still) }
    LaunchedEffect(Unit) { shown = true }
    val grown by animateFloatAsState(if (shown) fraction.toFloat().coerceIn(0f, 1f) else 0f,
        if (still) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(), label = "Bar")
    Box(modifier.fillMaxHeight(grown.coerceAtLeast(0.02f)).background(color, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp)))
}

@Composable
private fun HourCard(share: DoubleArray) {
    val cs = MaterialTheme.colorScheme
    val worst = share.indices.maxBy { share[it] }
    CardColumn {
        Text(if (share[worst] <= 0.0) "No outages in this period" else "Most often at %02d:00, off on %d%% of days".format(worst, Math.round(share[worst] * 100)),
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().height(80.dp).semantics { contentDescription = "Share of days without power, by hour. Highest at %02d:00.".format(worst) },
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            share.forEachIndexed { hour, value -> Bar(value, if (hour == worst && value > 0) cs.primary else cs.primary.copy(alpha = 0.45f), Modifier.weight(1f)) }
        }
        HourAxis()
    }
}

@Composable
private fun WeekdayCard(hours: DoubleArray) {
    val cs = MaterialTheme.colorScheme
    val known = hours.filter { !it.isNaN() }
    val peak = (known.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val worst = hours.indices.filter { !hours[it].isNaN() }.maxByOrNull { hours[it] }
    CardColumn {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "Average hours without power by weekday: " + listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
                .mapIndexedNotNull { i, name -> hours[i].takeIf { !it.isNaN() }?.let { "$name ${"%.1f".format(Locale.ENGLISH, it)}" } }.joinToString(", ")
        }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, label ->
                val value = hours[i]
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (value.isNaN()) "" else "%.0f".format(Locale.ENGLISH, value), style = MaterialTheme.typography.labelMedium,
                        color = if (i == worst) cs.onSurface else cs.onSurfaceVariant, fontWeight = if (i == worst) FontWeight.Medium else null)
                    Row(Modifier.height(72.dp), verticalAlignment = Alignment.Bottom) {
                        Bar(if (value.isNaN()) 0.0 else value / peak, if (i == worst) cs.primary else cs.primary.copy(alpha = 0.45f), Modifier.width(24.dp))
                    }
                    Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        Text("Average hours without power on that weekday.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun QueuesCard(stats: PowerStats, mine: QueueId) {
    val cs = MaterialTheme.colorScheme
    val peak = (stats.queues.maxOfOrNull { it.hoursPerDay } ?: 0.0).coerceAtLeast(1.0)
    CardColumn {
        stats.queues.forEach { item ->
            val yours = item.queue == mine
            Row(Modifier.fillMaxWidth().height(32.dp).semantics(mergeDescendants = true) {
                contentDescription = "Subqueue ${item.queue}: ${"%.1f".format(Locale.ENGLISH, item.hoursPerDay)} hours off a day" + if (yours) ", yours" else ""
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(item.queue.toString(), style = MaterialTheme.typography.titleSmall, color = if (yours) cs.primary else cs.onSurface, modifier = Modifier.width(32.dp))
                Box(Modifier.weight(1f).height(12.dp).background(cs.onSurface.copy(alpha = 0.08f), RoundedCornerShape(6.dp))) {
                    HorizontalFill(item.hoursPerDay / peak, if (yours) cs.primary else cs.primary.copy(alpha = 0.45f))
                }
                Text("%.1f h".format(Locale.ENGLISH, item.hoursPerDay), style = MaterialTheme.typography.labelLarge, color = if (yours) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.width(52.dp))
            }
        }
        Text("Average hours without power a day.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun HorizontalFill(fraction: Double, color: Color) {
    val still = LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current
    var shown by remember { mutableStateOf(still) }
    LaunchedEffect(Unit) { shown = true }
    val grown by animateFloatAsState(if (shown) fraction.toFloat().coerceIn(0f, 1f) else 0f,
        if (still) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(), label = "Fill")
    Box(Modifier.fillMaxHeight().fillMaxWidth(grown.coerceAtLeast(0.02f)).background(color, RoundedCornerShape(6.dp)))
}

/** A number and its unit never part over two lines. */
private fun String.keepTogether() = replace(' ', '\u00A0')
