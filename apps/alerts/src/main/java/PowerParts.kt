package ua.olex.alerts

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import ua.olex.family.LocalPowerSave
import ua.olex.family.RollingNumber
import ua.olex.family.cardPress
import ua.olex.family.rememberHaptics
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
import androidx.compose.ui.graphics.luminance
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

/** What the subqueue is doing at [now] on [date]: the line that matters first, the time to the next change, and the line under it. */
internal data class PowerStatus(val headline: String, val countdown: String?, val detail: String?, val mode: PowerMode)

/** Power on, power off, or another day (neither): each is its own colour and its own shape on the hero. */
internal enum class PowerMode { ON, OFF, OTHER }

internal fun powerStatus(date: LocalDate, windows: List<OutageInterval>, now: Instant, today: Boolean): PowerStatus {
    val planned = windows.filter { it.kind == OutageKind.PLANNED }.sortedBy { it.start }
    val possible = windows.filter { it.kind == OutageKind.POSSIBLE }
    if (planned.isEmpty()) {
        return if (possible.isEmpty()) PowerStatus("No outages", null, "Nothing planned", if (today) PowerMode.ON else PowerMode.OTHER)
        else PowerStatus("Outages are possible", null, possible.joinToString("  ·  ") { it.label(date) + " possible" }, if (today) PowerMode.ON else PowerMode.OTHER)
    }
    val all = planned.joinToString("  ·  ") { it.label(date) }
    if (!today) {
        val off = daySummary(date, planned).off
        val count = planned.size
        return PowerStatus(off.compact(), "without power", all, PowerMode.OTHER)
    }
    val current = planned.firstOrNull { now >= it.start && now < it.end }
    val next = planned.firstOrNull { it.start > now }
    return when {
        current != null -> PowerStatus("No power", "back in " + Duration.between(now, current.end).compactClock(), all, PowerMode.OFF)
        next != null -> PowerStatus("Power is on", "off in " + Duration.between(now, next.start).compactClock(), all, PowerMode.ON)
        else -> PowerStatus("Power is on", null, "No more outages today", PowerMode.ON)
    }
}

/** 2 h 14 min, 45 min: a countdown. */
internal fun Duration.compactClock(): String {
    val minutes = toMinutes().coerceAtLeast(1)
    return if (minutes < 60) "$minutes min" else if (minutes % 60 == 0L) "${minutes / 60} h" else "${minutes / 60} h ${minutes % 60} min"
}

/** 8 h, 8.5 h, 45 min: the shortest honest way to say a length of time. */
internal fun Duration.compact(): String {
    val minutes = toMinutes()
    if (minutes < 60) return "$minutes min"
    return if (minutes % 60 == 0L) "${minutes / 60} h" else "%.1f h".format(java.util.Locale.ENGLISH, minutes / 60.0)
}

/** The shape that fits [path] to a box: a [Morph] between two of Material's shapes, drawn at [progress]. */
private class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val bounds = morph.calculateBounds()
        val matrix = android.graphics.Matrix().apply {
            setTranslate(-bounds[0], -bounds[1])
            postScale(size.width / (bounds[2] - bounds[0]), size.height / (bounds[3] - bounds[1]))
        }
        val path = morph.toPath(progress.coerceIn(0f, 1f)).also { it.transform(matrix) }
        return Outline.Generic(path.asComposePath())
    }
}

/**
 * Your subqueue now, in the colour of what it is doing: green-ish calm when the power is on, the strong primary when it is off.
 * A big shape beside the headline is a cookie that slowly turns while the power is on and morphs into a burst when it goes off;
 * the day's bar grows in on a bounce and a bubble pulses where the day is now.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PowerHero(
    date: LocalDate, queue: QueueId, windows: List<OutageInterval>, now: Instant, today: Boolean, note: String?, onQueue: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val still = LocalPowerSave.current
    val status = powerStatus(date, windows, now, today)
    // Light: a quiet container while the power is on, the strong primary while it is off. Dark: primary is the bright tone, and a bright slab
    // at night is exactly wrong when the lights are out, so both states stay dark containers and the state is carried by the hue and the shape.
    val dark = cs.surface.luminance() < 0.5f
    val colors = when {
        status.mode == PowerMode.ON -> HeroColors(cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiary)
        status.mode == PowerMode.OFF && dark -> HeroColors(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimary)
        status.mode == PowerMode.OFF -> HeroColors(cs.primary, cs.onPrimary, cs.primaryContainer, cs.onPrimaryContainer)
        else -> HeroColors(cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary, cs.onSecondary)
    }
    val colorSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val paper by animateColorAsState(colors.paper, if (still) snap() else colorSpec, label = "Hero paper")
    val ink by animateColorAsState(colors.ink, if (still) snap() else colorSpec, label = "Hero ink")
    val accent by animateColorAsState(colors.accent, if (still) snap() else colorSpec, label = "Hero accent")
    val onAccent by animateColorAsState(colors.onAccent, if (still) snap() else colorSpec, label = "Hero glyph")
    val morph = androidx.compose.runtime.remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.SoftBurst) }
    val progress by animateFloatAsState(if (status.mode == PowerMode.OFF) 1f else 0f, if (still) snap() else MaterialTheme.motionScheme.slowSpatialSpec(), label = "Hero shape")
    val spin = rememberInfiniteTransition(label = "Hero spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(if (status.mode == PowerMode.OFF) 16000 else 40000, easing = LinearEasing)), label = "angle")
    val breath by spin.animateFloat(0.96f, 1.04f, infiniteRepeatable(tween(2600, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val slide = MaterialTheme.motionScheme.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val description = status.headline + (status.countdown?.let { ", $it" } ?: "") + (status.detail?.let { ", $it" } ?: "")

    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(40.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(date.format(dayFormat), style = MaterialTheme.typography.titleSmall, color = ink.copy(alpha = 0.8f), modifier = Modifier.weight(1f).padding(end = 12.dp))
                FilledTonalButton(
                    onClick = onQueue, shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = ink.copy(alpha = 0.16f), contentColor = ink),
                    contentPadding = ButtonDefaults.ContentPadding,
                    modifier = Modifier.semantics { contentDescription = "Subqueue $queue. Change" },
                ) {
                    Symbol(Glyph.BOLT, size = 18.dp, color = ink, filled = true)
                    Spacer(Modifier.width(8.dp))
                    Text(queue.toString(), style = MaterialTheme.typography.labelLarge)
                }
            }
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AnimatedContent(status.headline, transitionSpec = { (slideInVertically(slide) { it / 2 } + fadeIn()) togetherWith (slideOutVertically(slide) { -it / 2 } + fadeOut()) }, label = "Hero headline") { headline ->
                        Text(headline, style = MaterialTheme.typography.headlineLargeEmphasized, color = ink)
                    }
                    if (status.countdown != null) {
                        // A big system font leaves no room for rolling digits beside the shape: plain wrapping text then, and no shape.
                        if (large) Text(status.countdown, style = MaterialTheme.typography.titleLargeEmphasized, color = ink)
                        else RollingNumber(status.countdown, MaterialTheme.typography.titleLargeEmphasized, color = ink, tabular = true)
                    }
                    if (status.detail != null) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        status.detail.split("  ·  ").forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.85f)) }
                    }
                }
                if (!large) Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(76.dp).graphicsLayer { rotationZ = if (still) 0f else angle; scaleX = breath.takeUnless { still } ?: 1f; scaleY = breath.takeUnless { still } ?: 1f }
                        .background(accent, MorphShape(morph, progress)))
                    Symbol(Glyph.BOLT, size = 32.dp, color = onAccent, filled = status.mode != PowerMode.OFF, bold = status.mode == PowerMode.OFF)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DayBar(date, windows, if (today) now else null, 36.dp, colors = BarColors(ink.copy(alpha = 0.18f), ink, ink.copy(alpha = 0.4f), ink, paper), bounce = true)
                HourAxis(color = ink.copy(alpha = 0.8f))
            }
            val maybe = windows.filter { it.kind == OutageKind.POSSIBLE }
            if (maybe.isNotEmpty() && windows.any { it.kind == OutageKind.PLANNED })
                Text("Possible " + maybe.joinToString("  ·  ") { it.label(date) }, style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.8f))
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.8f))
        }
    }
}

private class HeroColors(val paper: Color, val ink: Color, val accent: Color, val onAccent: Color)

/** The colours of a day bar: the empty track, planned and possible outages, and the mark of now. */
internal class BarColors(val track: Color, val planned: Color, val possible: Color, val marker: Color, val ring: Color = Color.Transparent) {
    companion object {
        @Composable
        fun theme(): BarColors {
            val cs = MaterialTheme.colorScheme
            return BarColors(cs.onSurface.copy(alpha = 0.1f), cs.primary, cs.primary.copy(alpha = 0.3f), cs.onSurface, Surfaces.card)
        }
    }
}

/**
 * One day on a bar: the calm track is power on, each outage a pill. With [bounce] each pill springs open from its middle when the day
 * appears, and a bubble pulses where the day is now.
 */
@Composable
internal fun DayBar(
    date: LocalDate, intervals: List<OutageInterval>, now: Instant?, barHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier, colors: BarColors = BarColors.theme(), bounce: Boolean = false,
) {
    val corner = minOf(barHeight / 2, 10.dp)
    val still = LocalPowerSave.current
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val millis = Duration.between(start, end).toMillis().toFloat()
    val grow = androidx.compose.runtime.remember(date) { androidx.compose.animation.core.Animatable(if (bounce && !still) 0f else 1f) }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(date) { if (bounce && !still) grow.animateTo(1f, spec) else grow.snapTo(1f) }
    val pulse by rememberInfiniteTransition(label = "Now pulse").animateFloat(1f, 1.35f,
        infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    val over = if (now != null) 10.dp else 0.dp
    Canvas(modifier.fillMaxWidth().height(barHeight + over * 2)) {
        val top = over.toPx(); val h = barHeight.toPx()
        drawRoundRect(colors.track, Offset(0f, top), Size(size.width, h), CornerRadius(corner.toPx()))
        listOf(OutageKind.POSSIBLE, OutageKind.PLANNED).forEach { kind ->
            intervals.filter { it.kind == kind }.forEach { interval ->
                val left = (Duration.between(start, interval.start).toMillis() / millis).coerceIn(0f, 1f)
                val right = (Duration.between(start, interval.end).toMillis() / millis).coerceIn(0f, 1f)
                if (right > left) {
                    val gap = 2.dp.toPx()
                    val full = (size.width * (right - left) - 2 * gap).coerceAtLeast(minOf(h, 6.dp.toPx()))
                    val width = (full * grow.value).coerceAtLeast(0f)
                    val centre = size.width * (left + right) / 2
                    drawRoundRect(if (kind == OutageKind.PLANNED) colors.planned else colors.possible,
                        Offset(centre - width / 2, top), Size(width, h), CornerRadius(corner.toPx()))
                }
            }
        }
        if (now != null && now >= start && now < end) {
            val x = size.width * (Duration.between(start, now).toMillis() / millis)
            // A thin line that stands taller than the bar, with a gap of the surface colour around it so it reads on top of an outage.
            val w = 4.dp.toPx(); val ring = 2.dp.toPx(); val reach = over.toPx() * (if (still) 1f else pulse - 0.35f)
            drawRoundRect(colors.ring, Offset(x - w / 2 - ring, top - reach), Size(w + 2 * ring, h + 2 * reach), CornerRadius(w / 2 + ring))
            drawRoundRect(colors.marker, Offset(x - w / 2, top - reach + ring), Size(w, h + 2 * reach - 2 * ring), CornerRadius(w / 2))
        }
    }
}

/** 00 06 12 18 24 under a bar; each label leans into the bar's edges so the first and last never spill out. */
@Composable
internal fun HourAxis(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val labels = listOf("00", "06", "12", "18", "24")
    Layout(
        content = { labels.forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = color) } },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val height = placeables.maxOf { it.height }
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, p -> p.place(((constraints.maxWidth - p.width) * i / 4f).toInt(), 0) }
        }
    }
}

/** The day in three numbers, as three joined tiles in three of the theme's colours; the numbers roll when the day changes. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DayStats(state: ScheduleState, queue: QueueId, date: LocalDate) {
    val cs = MaterialTheme.colorScheme
    val today = daySummary(date, queueDay(state, date)[queue].orEmpty())
    val load = loadByHour(state, date)
    val yesterday = state.past.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }?.let { daySummary(it.date, it.intervals) }
    val peak = load?.indices?.maxByOrNull { load[it] }
    val tiles = buildList {
        add(Tile(if (today.outages == 0) "None" else today.off.compact(), "Off", yesterday?.let { "Yesterday ${it.off.compact()}" }))
        if (today.outages > 0 && today.bestFrom != null) {
            val from = today.bestFrom.atZone(outageZone).format(timeFormat)
            val to = today.bestTo!!.atZone(outageZone).let { if (it.toLocalDate() > date) "24:00" else it.format(timeFormat) }
            add(Tile(today.best.compact(), "Longest on", "$from-$to"))
        }
        if (load != null && peak != null && load[peak] > 0) add(Tile("%02d:00".format(peak), "Peak", "${load[peak]} of 12 off"))
    }
    if (tiles.size < 2) return
    val paper = listOf(Surfaces.card)
    val ink = listOf(cs.onSurface)
    // Three across when the text is normal; one under another when the system font is big, where a number would not fit in a third.
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
    val content: @Composable (Int, Tile, Modifier) -> Unit = { i, tile, modifier ->
        val big = 40.dp; val small = 12.dp
        val shape = when {
            i == 0 && i == tiles.lastIndex -> RoundedCornerShape(big)
            stacked && i == 0 -> RoundedCornerShape(big, big, small, small)
            stacked && i == tiles.lastIndex -> RoundedCornerShape(small, small, big, big)
            stacked -> RoundedCornerShape(small)
            i == 0 -> RoundedCornerShape(big, small, small, big)
            i == tiles.lastIndex -> RoundedCornerShape(small, big, big, small)
            else -> RoundedCornerShape(small)
        }
        Surface(color = paper[i % paper.size], contentColor = ink[i % ink.size], shape = shape, modifier = modifier.cardPress()
            .semantics(mergeDescendants = true) { contentDescription = "${tile.label}: ${tile.value}" + (tile.note?.let { ", $it" } ?: "") }) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                RollingNumber(tile.value, MaterialTheme.typography.titleLargeEmphasized, color = cs.primary, tabular = true)
                Text(tile.label, style = MaterialTheme.typography.labelLarge, color = ink[i % ink.size].copy(alpha = 0.8f))
            }
        }
    }
    if (stacked) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tiles.forEachIndexed { i, tile -> content(i, tile, Modifier.fillMaxWidth()) }
    } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tiles.forEachIndexed { i, tile -> content(i, tile, Modifier.weight(1f).fillMaxHeight()) }
    }
}

private data class Tile(val value: String, val label: String, val note: String?)

/**
 * The other eleven subqueues, kept out of the way: one row to open them, then every subqueue on the same bar as yours. Opens by
 * itself when no subqueue is chosen yet, and then a tap on a row chooses it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AllQueues(state: ScheduleState, date: LocalDate, selected: QueueId?, onPick: ((QueueId) -> Unit)?) {
    val byQueue = queueDay(state, date)
    if (byQueue.values.all { it == null }) return
    val cs = MaterialTheme.colorScheme
    val still = LocalPowerSave.current
    val haptics = rememberHaptics()
    var open by rememberSaveable { mutableStateOf(selected == null) }
    val turn by animateFloatAsState(if (open) 180f else 0f, if (still) snap() else MaterialTheme.motionScheme.fastSpatialSpec(), label = "Chevron")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            onClick = { haptics.tick(); open = !open }, color = Surfaces.card, contentColor = cs.primary,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = if (open) 12.dp else 28.dp, bottomEnd = if (open) 12.dp else 28.dp),
            modifier = Modifier.fillMaxWidth().cardPress(),
        ) {
            Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (selected == null) "All subqueues" else "Compare with other subqueues", style = MaterialTheme.typography.titleMedium)
                Symbol(Glyph.EXPAND_MORE, Modifier.rotate(turn), color = cs.primary)
            }
        }
        AnimatedVisibility(open, enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) + fadeIn(), exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut()) {
            Surface(color = Surfaces.card, shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomStart = 28.dp, bottomEnd = 28.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    byQueue.forEach { (queue, windows) ->
                        val mine = queue == selected
                        val words = when {
                            windows == null -> "not published"
                            windows.isEmpty() -> "no outages"
                            else -> windows.joinToString(", ") { it.label(date) }
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .let { if (onPick != null) it.clickable(onClickLabel = "Use subqueue $queue") { onPick(queue) } else it }
                                .background(if (mine) cs.primaryContainer else Color.Transparent, RoundedCornerShape(22.dp))
                                .padding(horizontal = 10.dp)
                                .semantics(mergeDescendants = true) { contentDescription = "Subqueue $queue: $words" + if (mine) ", yours" else "" },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(queue.toString(), style = MaterialTheme.typography.titleSmall, color = if (mine) cs.onPrimaryContainer else cs.onSurface,
                                modifier = Modifier.width(28.dp))
                            DayBar(date, windows.orEmpty(), null, 16.dp, Modifier.weight(1f),
                                if (mine) BarColors(cs.onPrimaryContainer.copy(alpha = 0.16f), cs.onPrimaryContainer, cs.onPrimaryContainer.copy(alpha = 0.4f), cs.onPrimaryContainer) else BarColors.theme(), bounce = true)
                        }
                    }
                    Box(Modifier.padding(start = 50.dp, top = 4.dp)) { HourAxis() }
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
