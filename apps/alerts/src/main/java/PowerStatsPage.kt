package ua.olex.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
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
import ua.olex.family.PageScaffold
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.LocalDate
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
internal fun PowerStatsPage(state: ScheduleState, onChooseQueue: (() -> Unit)? = null, onBack: () -> Unit) {
    val queue = state.settings?.queue
    val today = remember(state.now) { state.now.atZone(outageZone).toLocalDate() }
    var period by rememberSaveable { mutableIntStateOf(1) }
    val rows = remember(state.past, state.rows) { state.past + state.rows }
    // Keep the selected result synchronous, then prepare the other periods off the UI thread.
    // PUBLICATION lets a quick tap proceed without waiting on a background lock.
    val periods = remember(rows, queue, today) { powerPeriods(rows, queue, today) }
    val stats = periods[period].value
    androidx.compose.runtime.LaunchedEffect(periods) {
        for (result in periods) if (!result.isInitialized()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { result.value }
        }
    }
    val first = remember(rows, queue, today) { rows.filter { it.queue == queue && it.date <= today }.minOfOrNull { it.date } }
    PageScaffold("Statistics", onBack, modifier = Modifier.periodSwipe(period, 2) { period = it }, scroll = false) {
        ConnectedChoice(listOf("7 days", "30 days", "All"), period, { period = it }, Modifier.fillMaxWidth())
        PeriodResults(period, retainContent = true) {
            if (queue == null) {
                EmptyState(Glyph.BOLT, "No subqueue selected", "Choose one to see its outage history.",
                    action = if (onChooseQueue != null) "Choose subqueue" else null, onAction = onChooseQueue)
                return@PeriodResults
            }
            if (stats == null) {
                if (first != null) EmptyState(Glyph.INSIGHTS, "No records for this period",
                    "Choose a longer period to see older schedules.", action = "Show all", onAction = { period = 2 })
                else EmptyState(Glyph.INSIGHTS, "Nothing saved yet", "Statistics appear after the first saved schedule.")
                return@PeriodResults
            }
            PeriodCharts(stats, queue, today, first)
        }
    }
}

// Keep the charts independent of the selector, scroll position and slide animation.
@Composable
private fun PeriodCharts(stats: PowerStats, queue: QueueId, today: LocalDate, first: LocalDate?) {
    PowerShareCard(stats, queue)
    val single = stats.days.singleOrNull()
    if (single != null) {
        GroupTitle("Planned outages · ${single.date.format(shortDate)}")
        CardColumn {
            val times = single.intervals.joinToString(" · ") { it.label(single.date).replace('-', '–') }
            Text(times.ifEmpty { "No planned outages" }, style = MaterialTheme.typography.bodyMedium.copy(
                fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurface)
            if (single.intervals.isNotEmpty()) {
                DayBar(single.date, single.intervals, null, 12.dp)
                HourAxis(date = single.date)
            }
        }
    } else {
        GroupTitle(if (stats.days.size > 31) "Planned hours off · Last 31 recorded days" else "Planned hours off per day")
        val days = remember(stats) { stats.days.takeLast(31) }
        val hours = remember(days) { days.map { it.off.toMinutes() / 60.0 } }
        BarsCard(
            values = hours, highlight = days.indexOfFirst { it.date == today },
            height = 120.dp, unit = "h",
            from = days.first().date.format(shortDate), to = days.last().date.format(shortDate),
            description = "Planned hours without power per day, ${days.size} days.",
            average = hours.average(),
        )
    }
    FamilyGroup("Records", records(stats))
    GroupTitle("Outages by hour")
    HourCard(stats.hourShare)
    val outages = remember(stats) { stats.days.asReversed().filter { it.intervals.isNotEmpty() } }
    if (outages.isNotEmpty()) HistoryRows("Planned power outages", outages) { place, day ->
        val total = day.off.words()
        val times = day.intervals.joinToString(" · ") { it.label(day.date).replace('-', '\u2011') }
        val large = stackedAgenda()
        val label = day.date.format(if (day.date.year == today.year) dayFormat else longDate)
        FamilyRow(place, label, if (large) "$times\n$total" else times,
            trailing = if (large) null else ({ Text(total.keepTogether(), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }))
    }
    GroupTitle("Average hours off by weekday")
    WeekdayCard(stats.weekdayHours)
    if (stats.queues.size != 1) {
        GroupTitle("Planned hours off by subqueue")
        QueuesCard(stats, queue)
    }
    Text(
        "Khmelnytskoblenergo schedules saved on this phone" + (first?.let { " since ${it.format(shortDate)}" } ?: "") +
            ". Actual outages may differ.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The one number the page is about, in the strong colour of the theme. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PowerShareCard(stats: PowerStats, queue: QueueId) {
    val percent = Math.round(stats.powerShare * 100).toInt().coerceIn(0, 100)
    val card = powerColors(PowerMode.ON)
    val days = if (stats.days.size == 1) "1 recorded day" else "${stats.days.size} recorded days"
    Surface(color = card.paper, contentColor = card.ink, shape = RoundedCornerShape(UiTokens.outerCorner),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Time without planned outages", style = MaterialTheme.typography.titleMedium, color = card.ink)
            Text("$percent%", style = MaterialTheme.typography.displayLargeEmphasized.copy(fontFeatureSettings = "tnum"), color = card.ink)
            Text("Subqueue $queue · $days", style = MaterialTheme.typography.titleSmall, color = card.ink)
            val average = if (stats.days.size > 1) " · ${stats.averageOff.compact().keepTogether()}/day" else ""
            Text("Planned outages · ${stats.totalOff.compact().keepTogether()} total$average",
                style = MaterialTheme.typography.bodyMedium, color = card.ink)
        }
    }
}

private fun records(stats: PowerStats): List<@Composable (ua.olex.family.RowPlace) -> Unit> = buildList {
    stats.longestOutage?.let { day -> add { p -> FamilyRow(p, day.longestOff.compact(), "Longest outage, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.BOLT) }) } }
    stats.longestPower?.takeIf { !it.bestOn.isZero }?.let { day -> add { p -> FamilyRow(p, day.bestOn.compact(), "Longest gap in planned outages, ${day.date.format(shortDay)}", leading = { EntryIcon(Glyph.CHECK_CIRCLE) }) } }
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

/** One bar per recorded day. Highlight today when it belongs to the selected period. */
@Composable
private fun BarsCard(values: List<Double>, highlight: Int, height: Dp, unit: String, from: String, to: String, description: String, average: Double? = null) {
    val cs = MaterialTheme.colorScheme
    val peak = values.max().coerceAtLeast(1.0)
    CardColumn {
        fun valueLabel(n: Double) = "%.1f".format(Locale.ENGLISH, n).removeSuffix(".0") + "\u00a0" + unit
        val dash = with(androidx.compose.ui.platform.LocalDensity.current) {
            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Peak ${valueLabel(values.max())}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            if (average != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.width(20.dp).height(2.dp)) {
                    drawLine(cs.onSurfaceVariant, Offset(0f, center.y), Offset(size.width, center.y), 1.5.dp.toPx(), pathEffect = dash)
                }
                Text("Avg ${valueLabel(average)}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
            plotBars(values.size, if (values.size > 20) 2.dp else 4.dp, cs.primary,
                fraction = { values[it] / peak }, highlighted = { it == highlight })
            if (average != null && average > 0) {
                val y = size.height * (1f - (average / peak).toFloat().coerceIn(0f, 1f))
                drawLine(cs.onSurface.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = dash)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(from, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(to, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

private val barShape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp)

/** Match Row's equal weights, including the rounding remainder on the leading columns.
 * These bars have no individual actions. Draw the series in one node with its chart description. */
private inline fun DrawScope.plotBars(
    count: Int, gap: Dp, color: Color, fraction: (Int) -> Double, highlighted: (Int) -> Boolean,
) {
    if (count == 0) return
    val spacing = gap.roundToPx()
    val available = (size.width.roundToInt() - spacing * (count - 1)).coerceAtLeast(0)
    val unit = (available.toFloat() / count).roundToInt()
    var extra = available - unit * count
    var start = 0
    val muted = color.copy(alpha = .45f)
    for (i in 0 until count) {
        val adjustment = extra.compareTo(0)
        extra -= adjustment
        val width = unit + adjustment
        val height = (size.height * fraction(i).toFloat().coerceIn(0f, 1f)).roundToInt()
        if (height > 0 && width > 0) {
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start.toFloat()
            val outline = barShape.createOutline(Size(width.toFloat(), height.toFloat()), layoutDirection, this)
            translate(x, size.height - height) { drawOutline(outline, if (highlighted(i)) color else muted) }
        }
        start += width + spacing
    }
}

@Composable
private fun Bar(fraction: Double, color: Color, modifier: Modifier) {
    // A partially grown bar would contradict the recorded value and the average line.
    Box(modifier.fillMaxHeight(fraction.toFloat().coerceIn(0f, 1f)).background(color, barShape))
}

@Composable
private fun HourCard(share: DoubleArray) {
    val cs = MaterialTheme.colorScheme
    val worst = share.indices.maxBy { share[it] }
    CardColumn {
        Text(if (share[worst] <= 0.0) "No outages in this period" else "%02d:00 to %02d:00 · %d%% of days".format(worst, worst + 1, Math.round(share[worst] * 100)),
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(80.dp).semantics { contentDescription = "Share of days with a scheduled outage in each hour." }) {
            plotBars(share.size, 2.dp, cs.primary, fraction = { share[it] },
                highlighted = { share[it] == share[worst] && share[it] > 0 })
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
    }
}

@Composable
private fun QueuesCard(stats: PowerStats, mine: QueueId) {
    val cs = MaterialTheme.colorScheme
    val peak = (stats.queues.maxOfOrNull { it.hoursPerDay } ?: 0.0).coerceAtLeast(1.0)
    CardColumn {
        if (stats.comparisonDays == 0) {
            Text("No dates in common. Each subqueue needs a schedule for the same day.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            return@CardColumn
        }
        val dates = if (stats.comparisonDays == 1) "1 shared day" else "${stats.comparisonDays} shared days"
        Text("Daily average · $dates", style = MaterialTheme.typography.titleSmall)
        stats.rank(mine)?.let { rank ->
            Text("Subqueue $mine ranks $rank of ${stats.queues.size} for fewest planned hours off.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        stats.queues.forEach { item ->
            val yours = item.queue == mine
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).semantics(mergeDescendants = true) {
                contentDescription = "Subqueue ${item.queue}: ${"%.1f".format(Locale.ENGLISH, item.hoursPerDay)} hours off a day" + if (yours) ", yours" else ""
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(item.queue.toString(), style = MaterialTheme.typography.titleSmall, color = if (yours) cs.primary else cs.onSurface, modifier = Modifier.widthIn(min = 32.dp), maxLines = 1)
                Box(Modifier.weight(1f).height(12.dp).background(cs.onSurface.copy(alpha = 0.08f), RoundedCornerShape(6.dp))) {
                    HorizontalFill(item.hoursPerDay / peak, if (yours) cs.primary else cs.primary.copy(alpha = 0.45f))
                }
                Text("%.1f h".format(Locale.ENGLISH, item.hoursPerDay), style = MaterialTheme.typography.labelLarge, color = if (yours) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 52.dp), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}

@Composable
private fun HorizontalFill(fraction: Double, color: Color) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.toFloat().coerceIn(0f, 1f)).background(color, RoundedCornerShape(6.dp)))
}

/** A number and its unit never part over two lines. */
private fun String.keepTogether() = replace(' ', '\u00A0')
