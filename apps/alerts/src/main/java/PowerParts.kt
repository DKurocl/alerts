package ua.olex.alerts

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import ua.olex.family.rowFeedback
import ua.olex.family.RowPlace
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import ua.olex.family.rememberHaptics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

internal fun scheduleHeading(manual: Boolean, source: ua.olex.alerts.data.SourceStatus): String? = when {
    manual -> "Manual schedule"
    source == ua.olex.alerts.data.SourceStatus.UNAVAILABLE -> "Last published schedule"
    else -> null
}

internal fun powerStatus(date: LocalDate, windows: List<OutageInterval>, now: Instant, today: Boolean): PowerStatus {
    val planned = windows.filter { it.kind == OutageKind.PLANNED }.sortedBy { it.start }
    val possible = windows.filter { it.kind == OutageKind.POSSIBLE }
    if (today && windows.isNotEmpty() && windows.all { it.end <= now }) {
        return PowerStatus("No more outages listed today", null, null, PowerMode.ON)
    }
    if (today && planned.none { now in it }) {
        possible.firstOrNull { now in it }?.let {
            return PowerStatus("Possible outage", null, "Listed until ${it.end.clock()}", PowerMode.OTHER)
        }
    }
    if (planned.isEmpty()) {
        return if (possible.isEmpty()) PowerStatus("No planned outages", null, null, if (today) PowerMode.ON else PowerMode.OTHER)
        else PowerStatus("Outages are possible", null, null, if (today) PowerMode.ON else PowerMode.OTHER)
    }
    if (!today) {
        val off = daySummary(date, planned).off
        return PowerStatus(off.compact(), "of planned outages", null, PowerMode.OTHER)
    }
    val current = planned.firstOrNull { now >= it.start && now < it.end }
    val next = planned.firstOrNull { it.start > now }
    return when {
        current != null -> PowerStatus("Scheduled outage", "ends in " + Duration.between(now, current.end).compactClock(), "Ends at ${current.end.clock()}", PowerMode.OFF)
        next != null -> PowerStatus("No scheduled outage now", "planned in " + Duration.between(now, next.start).compactClock(), "Next planned outage at ${next.start.clock()}", PowerMode.ON)
        else -> PowerStatus("No more planned outages today", null, null, PowerMode.ON)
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
internal class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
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

/** Prefer a current scheduled interval, then a possible one. Never skip an earlier possible outage. */
internal fun highlightedOutage(windows: List<OutageInterval>, now: Instant): OutageInterval? =
    windows.firstOrNull { now in it && it.kind == OutageKind.PLANNED }
        ?: windows.firstOrNull { now in it }
        ?: windows.filter { it.start > now }.minWithOrNull(compareBy<OutageInterval> { it.start }.thenBy { it.kind })

/** One reading with the date and source above it and the day strip below. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PowerHero(
    date: LocalDate, queue: QueueId, windows: List<OutageInterval>, now: Instant, today: Boolean, note: String?, heading: String?, onQueue: () -> Unit,
) {
    val status = powerStatus(date, windows, now, today)
    val focus = if (today) highlightedOutage(windows, now) else null
    val cs = MaterialTheme.colorScheme
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val inPlannedOutage = focus != null && now in focus && focus.kind == OutageKind.PLANNED
    val colors = if (inPlannedOutage) powerColors(PowerMode.OFF)
        else HeroColors(cs.primaryContainer, cs.onPrimaryContainer, cs.onPrimaryContainer, cs.primaryContainer)
    ua.olex.family.HeroCard(container = colors.paper) {
        val label = when {
            focus == null -> if (today) "Today’s schedule" else "Tomorrow’s schedule"
            focus.kind == OutageKind.POSSIBLE -> if (now in focus) "Possible outage now" else "Next possible outage"
            else -> if (now in focus) "Scheduled outage" else "Next planned outage"
        }
        val type = MaterialTheme.typography
        val narrow = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width <
            380 * androidx.compose.ui.platform.LocalDensity.current.density
        val stacked = large || narrow || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
        val change: @Composable () -> Unit = {
            // Invert the primary pair only on a primary-coloured outage card.
            val scheme = if (colors.paper == cs.primary) cs.copy(primary = cs.onPrimary, onPrimary = cs.primary) else cs
            MaterialTheme(colorScheme = scheme) {
                ua.olex.family.FamilyButton("Subqueue $queue", onQueue,
                    Modifier.semantics { contentDescription = "Subqueue $queue. Change" },
                    kind = ua.olex.family.ButtonKind.PRIMARY, glyph = Glyph.BOLT)
            }
        }
        if (stacked) Text(label, style = type.titleMedium, color = colors.ink)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = type.titleMedium, color = colors.ink)
            change()
        }
        if (heading != null) Text(heading, style = type.labelLarge, color = colors.ink)
        if (focus == null) {
            Text(status.headline, style = if (large) type.titleLarge else type.headlineMedium, color = colors.ink)
            status.countdown?.let { Text(it, style = type.bodyLarge, color = colors.ink) }
        } else {
            val active = now in focus
            val untilChange = Duration.between(now, if (active) focus.end else focus.start).compactClock()
            val remaining = when {
                active && focus.kind == OutageKind.PLANNED -> "Ends in $untilChange"
                active -> "Window ends in $untilChange"
                focus.kind == OutageKind.POSSIBLE -> "Window opens in $untilChange"
                else -> "Starts in $untilChange"
            }
            val range = focus.label(date)
            val tomorrow = focus.end.atZone(outageZone).toLocalDate() > date && !range.endsWith("24:00")
            val start = range.substringBefore("-")
            val end = range.substringAfter("-")
            ScheduleRange(start, end, colors.ink)
            val nextDay = if (tomorrow) "Ends tomorrow" else null
            val length = Duration.between(focus.start, focus.end).compactClock()
            TimingSummary(listOfNotNull(remaining, "$length long", nextDay).joinToString(" · "), colors.ink)
        }
        PowerDayStrip(date, windows, if (today) now else null, paper = colors.paper, ink = colors.ink, accent = colors.accent)
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        if (stacked) change()
    }
}

@Composable
internal fun PowerDayStrip(date: LocalDate, windows: List<OutageInterval>, now: Instant?, interactive: Boolean = true,
    paper: Color = ua.olex.family.Surfaces.card, ink: Color = MaterialTheme.colorScheme.onSurface,
    accent: Color = MaterialTheme.colorScheme.tertiary) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HourCells(date, windows, now, ink, paper, accent,
            scrubbable = interactive)
        HourAxis(color = ink, date = date)
        val hours = hoursInDay(date)
        if (hours != 24) Text("Clock change · $hours hours in this day", style = MaterialTheme.typography.bodyMedium, color = ink)
        if (windows.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val labels = buildList {
                if (windows.any { it.kind == OutageKind.PLANNED }) add("Planned" to 1f)
                if (windows.any { it.kind == OutageKind.POSSIBLE }) add("Possible" to 0.55f)
            }
            for ((label, opacity) in labels) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).background(accent.copy(alpha = opacity), RoundedCornerShape(2.dp)))
                    Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
                }
            }
        }
    }
}

internal fun scheduleDescription(date: LocalDate, windows: List<OutageInterval>): String {
    val rows = mergeOutages(windows)
    fun times(kind: OutageKind) = rows.filter { it.kind == kind }
        .joinToString(", ") { it.label(date).replace("-", " to ") }
    val planned = times(OutageKind.PLANNED)
    val possible = times(OutageKind.POSSIBLE)
    return buildString {
        append("Outage schedule. ")
        append(if (planned.isEmpty()) "No planned outages." else "Planned $planned.")
        if (possible.isNotEmpty()) append(" Possible $possible.")
    }
}

/**
 * The day as 24 cells, one per hour, filled from the bottom by how much of that hour is out: a half hour fills half the cell. The strong tone
 * is a planned outage, a lighter one a possible outage, hours already over fade. Now is a line at its minute with the time on a pill over it.
 * Drag a finger along the cells (or tap) and the line follows it in steps of five minutes, the pill saying what it is then and until when;
 * the phone ticks softly at every hour and firmly where the power goes off or comes back. The cells spring in from the left.
 */
@Composable
internal fun HourCells(date: LocalDate, windows: List<OutageInterval>, now: Instant?, ink: Color, paper: Color, accent: Color, modifier: Modifier = Modifier, scrubbable: Boolean = true) {
    val haptics = rememberHaptics()
    val start = date.atStartOfDay(outageZone).toInstant()
    val dayHours = hoursInDay(date)
    var scrub by remember(date) { mutableStateOf<Double?>(null) }
    LaunchedEffect(scrub) { if (scrub != null) { kotlinx.coroutines.delay(2500); scrub = null } }
    val sorted = remember(windows) { windows.sortedBy { it.start } }
    val planned = remember(sorted) { sorted.filter { it.kind == OutageKind.PLANNED } }
    val possible = remember(sorted) { sorted.filter { it.kind == OutageKind.POSSIBLE } }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val pillStyle = MaterialTheme.typography.labelLarge.copy(color = paper)
    fun hourOf(instant: Instant) = Duration.between(start, instant).toMillis() / 3_600_000.0
    // The columns stay fixed while the time indicator moves. Compute coverage once per schedule.
    fun coverage(list: List<OutageInterval>) = FloatArray(dayHours) { hour ->
        list.sumOf { (minOf(hourOf(it.end), hour + 1.0) - maxOf(hourOf(it.start), hour.toDouble())).coerceAtLeast(0.0) }
            .toFloat().coerceIn(0f, 1f)
    }
    val plannedHours = remember(date, planned) { coverage(planned) }
    val possibleHours = remember(date, possible) { coverage(possible) }
    fun instantOf(hours: Double): Instant = start.plusMillis((hours * 3_600_000).toLong())
    fun clock(instant: Instant): String = instant.atZone(outageZone).format(timeFormat).let { if (it == "00:00" && instant > start) "24:00" else it }
    fun insideAt(hours: Double): OutageInterval? = instantOf(hours).let { at ->
        planned.firstOrNull { at in it } ?: possible.firstOrNull { at in it }
    }
    /** What the power is doing at [hours] and until when, in one short line. */
    fun describe(hours: Double): String {
        val at = instantOf(hours)
        val inside = insideAt(hours)
        val upcoming = sorted.firstOrNull { it.start > at }
        return clock(at) + "  " + when {
            inside?.kind == OutageKind.PLANNED -> "planned to " + clock(inside.end)
            inside?.kind == OutageKind.POSSIBLE -> "possible to " + clock(inside.end)
            upcoming?.kind == OutageKind.POSSIBLE -> "possible at " + clock(upcoming.start)
            upcoming != null -> "planned at " + clock(upcoming.start)
            else -> "no more listed"
        }
    }
    val description = remember(date, sorted) { scheduleDescription(date, sorted) }
    val showDetailBelow = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f ||
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width < 380 * androidx.compose.ui.platform.LocalDensity.current.density
    val labelHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
        maxOf(24.dp, pillStyle.lineHeight.toDp() + 4.dp)
    }
    fun move(x: Float, width: Int) {
        val to = (Math.round(x.toDouble() / width * dayHours * 12).coerceIn(0, dayHours * 12L - 1) / 12.0)
        val from = scrub
        if (from != to) {
            if (from == null) haptics.tick()
            else if (insideAt(from)?.kind != insideAt(to)?.kind && (insideAt(from)?.kind == OutageKind.PLANNED || insideAt(to)?.kind == OutageKind.PLANNED)) haptics.threshold()
            else if (from.toInt() != to.toInt()) haptics.scrub(0.3f)
            scrub = to
        }
    }
    Canvas(
        modifier.fillMaxWidth().height(52.dp + labelHeight).semantics { contentDescription = description }
            .then(if (!scrubbable) Modifier else Modifier
                .pointerInput(date, sorted) { detectTapGestures { move(it.x, size.width) } }
                .pointerInput(date, sorted) { detectHorizontalDragGestures(onDragStart = { move(it.x, size.width) }, onHorizontalDrag = { change, _ -> move(change.position.x, size.width) }) }),
    ) {
        val gap = 3.dp.toPx(); val width = (size.width - (dayHours - 1) * gap) / dayHours; val top = labelHeight.toPx() + 8.dp.toPx(); val full = 40.dp.toPx()
        val corner = CornerRadius(6.dp.toPx())
        fun xOf(hours: Double): Float { val hour = hours.toInt().coerceIn(0, dayHours - 1); return hour * (width + gap) + ((hours - hour).toFloat().coerceIn(0f, 1f)) * width }
        val currentHours = now?.takeIf { it >= start && it < start.plus(Duration.ofHours(dayHours.toLong())) }?.let(::hourOf)
        for (hour in 0 until dayHours) {
            val left = hour * (width + gap)
            val height = full
            val y = top
            val over = currentHours != null && currentHours >= hour + 1
            val cell = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(left, y, left + width, y + height, corner)) }
            drawPath(cell, ink.copy(alpha = if (over) 0.1f else 0.22f))
            val maybe = possibleHours[hour]
            val sure = plannedHours[hour]
            if (maybe > 0f || sure > 0f) clipPath(cell) {
                val bottom = y + height
                if (maybe > 0f) drawRect(accent.copy(alpha = if (over) 0.25f else 0.55f), Offset(left, bottom - height * maybe), Size(width, height * maybe))
                if (sure > 0f) drawRect(accent.copy(alpha = if (over) 0.4f else 1f), Offset(left, bottom - height * sure), Size(width, height * sure))
            }
        }
        val marked = scrub ?: currentHours
        if (marked != null) {
            val x = xOf(marked)
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            val from = Offset(x, labelHeight.toPx() + 2.dp.toPx()); val to = Offset(x, top + full + 6.dp.toPx())
            drawLine(ink.copy(alpha = 0.3f), from, to, 11.dp.toPx(), cap = cap)
            drawLine(paper, from, to, 7.dp.toPx(), cap = cap)
            drawLine(ink, from, to, 3.5.dp.toPx(), cap = cap)
            val layout = measurer.measure(if (scrub != null && !showDetailBelow) describe(marked) else clock(instantOf(marked)), pillStyle)
            val pw = layout.size.width + 20.dp.toPx(); val ph = labelHeight.toPx()
            val left = (x - pw / 2).coerceIn(0f, (size.width - pw).coerceAtLeast(0f))
            drawRoundRect(ink, Offset(left, 0f), Size(pw, ph), CornerRadius(ph / 2))
            drawText(layout, topLeft = Offset(left + 10.dp.toPx(), (ph - layout.size.height) / 2))
        }
    }
    if (showDetailBelow) scrub?.let { Text(describe(it), color = ink, style = MaterialTheme.typography.bodyMedium) }
}

/** WCAG contrast ratio of two colours, 1 to 21. */
internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance(); val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** This colour moved toward white (on a dark ground) or black (on a light one), just far enough to reach [minimum] contrast against [ground]. */
internal fun Color.withContrast(ground: Color, minimum: Float): Color {
    val target = if (ground.luminance() < 0.5f) Color.White else Color.Black
    var step = 0
    var result = this
    while (contrastRatio(result, ground) < minimum && step < 20) { step++; result = lerp(this, target, step / 20f) }
    return result
}

internal class HeroColors(val paper: Color, val ink: Color, val accent: Color, val onAccent: Color)

/**
 * The calm green, the same in every theme and on every wallpaper: "nothing is wrong" must not take a hue from the wallpaper, because a
 * wallpaper can hand it any colour, red included. A fixed green beside the fixed red of an alert, each in a light and a dark tone.
 */
internal fun calmColors(dark: Boolean): HeroColors =
    if (dark) HeroColors(Color(0xFF123F29), Color(0xFFCDF4DA), Color(0xFF7ADBA0), Color(0xFF00391F))
    else HeroColors(Color(0xFFC9F0D6), Color(0xFF00210F), Color(0xFF1B6C3E), Color.White)

/** The colours of the power hero for [mode], contrast-checked against their own ground: 7:1 for text, 6:1 for the bars and shape, 4.5:1 for a glyph. */
@Composable
internal fun powerColors(mode: PowerMode): HeroColors {
    val cs = MaterialTheme.colorScheme
    // Light: a quiet container while the power is on, the strong primary while it is off. Dark: primary is the bright tone, and a bright slab
    // at night is exactly wrong when the lights are out, so both states stay dark containers and the state is carried by the hue and the shape.
    val dark = cs.surface.luminance() < 0.5f
    val base = when {
        mode == PowerMode.ON -> HeroColors(cs.surfaceContainerLow, cs.onSurface, cs.primary, cs.onPrimary)
        mode == PowerMode.OFF && dark -> HeroColors(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimary)
        mode == PowerMode.OFF -> HeroColors(cs.primary, cs.onPrimary, cs.primaryContainer, cs.onPrimaryContainer)
        // Another day is not a state: a neutral card, with the day told by the cells.
        else -> HeroColors(lerp(cs.surfaceContainerHighest, cs.primary, 0.12f), cs.onSurface, cs.primary, cs.onPrimary)
    }
    // A wallpaper can hand the container any mid tone, and then text and bars on it are hard to tell apart. At night the container goes deeper,
    // and every colour drawn on it is pushed toward white or black until it reads.
    val deep = if (dark && mode == PowerMode.OFF) lerp(base.paper, Color.Black, 0.4f) else base.paper
    val accentTone = base.accent.withContrast(deep, 6f)
    return HeroColors(deep, base.ink.withContrast(deep, 7f), accentTone, base.onAccent.withContrast(accentTone, 4.5f))
}

/** The colours of a day bar: the empty track, planned and possible outages, and the mark of now. */
internal class BarColors(val track: Color, val planned: Color, val possible: Color, val marker: Color, val ring: Color = Color.Transparent) {
    companion object {
        @Composable
        fun theme(): BarColors {
            val cs = MaterialTheme.colorScheme
            return BarColors(cs.onSurface.copy(alpha = 0.14f), cs.primary, cs.primary.copy(alpha = 0.35f), cs.onSurface, Surfaces.card)
        }
    }
}

/** The same day scale is used across all twelve subqueues. */
@Composable
internal fun DayBar(
    date: LocalDate, intervals: List<OutageInterval>, now: Instant?, barHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier, colors: BarColors = BarColors.theme(),
) {
    val corner = minOf(barHeight / 2, 10.dp)
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val millis = Duration.between(start, end).toMillis().toFloat()
    val over = if (now != null) 10.dp else 0.dp
    Canvas(modifier.fillMaxWidth().height(barHeight + over * 2)) {
        val top = over.toPx(); val h = barHeight.toPx()
        drawRoundRect(colors.track, Offset(0f, top), Size(size.width, h), CornerRadius(corner.toPx()))
        fun drawIntervals(kind: OutageKind) {
            for (interval in intervals) {
                if (interval.kind != kind) continue
                val left = (Duration.between(start, interval.start).toMillis() / millis).coerceIn(0f, 1f)
                val right = (Duration.between(start, interval.end).toMillis() / millis).coerceIn(0f, 1f)
                if (right > left) {
                    val gap = 2.dp.toPx()
                    val width = (size.width * (right - left) - 2 * gap).coerceAtLeast(minOf(h, 6.dp.toPx()))
                    val centre = size.width * (left + right) / 2
                    drawRoundRect(if (kind == OutageKind.PLANNED) colors.planned else colors.possible,
                        Offset(centre - width / 2, top), Size(width, h), CornerRadius(corner.toPx()))
                }
            }
        }
        drawIntervals(OutageKind.POSSIBLE)
        drawIntervals(OutageKind.PLANNED)
        if (now != null && now >= start && now < end) {
            val x = size.width * (Duration.between(start, now).toMillis() / millis)
            // A thin line that stands taller than the bar, with a gap of the surface colour around it so it reads on top of an outage.
            val w = 4.dp.toPx(); val ring = 2.dp.toPx(); val reach = over.toPx()
            drawRoundRect(colors.ring, Offset(x - w / 2 - ring, top - reach), Size(w + 2 * ring, h + 2 * reach), CornerRadius(w / 2 + ring))
            drawRoundRect(colors.marker, Offset(x - w / 2, top - reach + ring), Size(w, h + 2 * reach - 2 * ring), CornerRadius(w / 2))
        }
    }
}

internal fun hoursInDay(date: LocalDate): Int =
    Duration.between(date.atStartOfDay(outageZone), date.plusDays(1).atStartOfDay(outageZone)).toHours().toInt()

internal fun timeAxisFraction(date: LocalDate, hour: Int): Float {
    val midnight = date.atStartOfDay(outageZone)
    val mark = date.atStartOfDay().plusHours(hour.toLong()).atZone(outageZone)
    return Duration.between(midnight, mark).toHours().toFloat() / hoursInDay(date)
}

/** 00 06 12 18 24 under a bar; each label leans into the bar's edges so the first and last never spill out. */
@Composable
internal fun HourAxis(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, labels: List<String> = listOf("00", "06", "12", "18", "24"), date: LocalDate? = null) {
    Layout(
        content = { labels.forEach { Text(it, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = color) } },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val height = placeables.maxOf { it.height }
        layout(constraints.maxWidth, height) {
            val width = constraints.maxWidth
            val steps = placeables.lastIndex.coerceAtLeast(1)
            val compact = placeables.maxOf { it.width } * (steps + 2) > width
            placeables.forEachIndexed { i, p ->
                if (!compact || i % 2 == 0 || i == steps) {
                    val centre = if (date == null) width * i / steps
                        else (width * timeAxisFraction(date, labels[i].toInt())).toInt()
                    p.place((centre - p.width / 2).coerceIn(0, width - p.width), 0)
                }
            }
        }
    }
}

/** All subqueues use the same midnight boundaries, including 23 and 25 hour days. */
internal fun comparisonTimes(date: LocalDate, windows: List<OutageInterval>): List<Pair<OutageKind, String>> {
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    return windows.sortedBy { it.start }.mapNotNull { interval ->
        val from = maxOf(interval.start, start)
        val to = minOf(interval.end, end)
        if (from >= to) null else interval.kind to interval.copy(start = from, end = to).label(date)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AllQueues(state: ScheduleState, date: LocalDate, selected: QueueId?, onPick: ((QueueId) -> Unit)?) {
    val byQueue = remember(state.rows, date) { queueDay(state, date) }
    val available = byQueue.values.count { it != null }
    val cs = MaterialTheme.colorScheme
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val numberWidth = 40.dp * fontScale.coerceIn(1f, 1.75f)
    val hasPossible = remember(byQueue) {
        byQueue.values.any { day -> day?.any { it.kind == OutageKind.POSSIBLE } == true }
    }
    val clockStyle = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum", letterSpacing = 0.sp)
    val haptic = rememberHaptics()
    // Keep edits and the day switch above this list. No expanding panel or automatic scroll.
    Row(Modifier.fillMaxWidth()) {
        ua.olex.family.GroupTitle("All subqueues", Modifier.weight(1f))
        if (hasPossible) Text("* Possible", style = MaterialTheme.typography.labelLarge, color = cs.primary,
            modifier = Modifier.padding(end = 16.dp).paddingFromBaseline(
                top = UiTokens.sectionBaselineFromTop, bottom = UiTokens.sectionBaselineToGroup))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
        val hint = when {
            available == 0 -> "No schedules available for this day"
            available < byQueue.size -> "$available of ${byQueue.size} available"
            else -> null
        }
        if (hint != null) Text(hint, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        if (available == 0) return@Column
        byQueue.entries.forEachIndexed { index, (queue, windows) ->
            val mine = selected == queue
            val manual = state.rows.any { it.date == date && it.queue == queue && it.manual }
            val times = remember(windows, date) { comparisonTimes(date, windows.orEmpty()) }
            val message = when {
                windows == null -> "Not published"
                times.isEmpty() -> "No planned outages"
                else -> null
            }
            val parts = times.map { (kind, range) ->
                (if (kind == OutageKind.POSSIBLE) "Possible " else "") + range
            }
            val detail = listOfNotNull("Yours".takeIf { mine }, "Manual".takeIf { manual }).joinToString(" · ")
            val description = listOfNotNull("Subqueue $queue", detail.takeIf { it.isNotEmpty() },
                message ?: parts.joinToString(", ") { it.replace("-", " to ") }).joinToString(". ")
            val outer = UiTokens.rowOuterCorner
            val inner = UiTokens.innerCorner
            val top = if (index == 0) outer else inner
            val bottom = if (index == byQueue.size - 1) outer else inner
            val shape = RoundedCornerShape(top, top, bottom, bottom)
            val paper = if (mine) cs.secondaryContainer else Surfaces.card
            val ink = if (mine) cs.onSecondaryContainer else cs.onSurface
            val secondary = if (mine) ink else cs.onSurfaceVariant
            val content: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clearAndSetSemantics { contentDescription = description }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    // Keep the chosen number on the same baseline as all its neighbours.
                    Box(Modifier.width(numberWidth), contentAlignment = Alignment.Center) {
                        Text(queue.toString(),
                            modifier = Modifier.background(if (mine) cs.primary else Color.Transparent,
                                androidx.compose.foundation.shape.CircleShape).padding(horizontal = 7.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = if (mine) cs.onPrimary else cs.primary)
                    }
                    Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (message != null) {
                            Text(message, style = MaterialTheme.typography.bodyMedium, color = secondary)
                        } else {
                            // A reserved suffix keeps all clocks aligned, including a possible outage.
                            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                times.forEach { (kind, range) ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(range.replace('-', '\u2013'), style = clockStyle, color = ink)
                                        Box(Modifier.width(10.dp * fontScale)) {
                                            if (kind == OutageKind.POSSIBLE) Text("*",
                                                style = MaterialTheme.typography.labelMedium, color = if (mine) ink else cs.primary)
                                        }
                                    }
                                }
                            }
                        }
                        if (manual) Text("Manual", style = MaterialTheme.typography.labelMedium, color = secondary)
                    }
                }
            }
            Surface(shape = shape, color = paper) {
                if (onPick == null) content()
                else {
                    val press = remember { MutableInteractionSource() }
                    Box(Modifier.rowFeedback(press).clickable(interactionSource = press, indication = null,
                        onClickLabel = "Choose subqueue $queue", onClick = { haptic.tick(); onPick(queue) })) { content() }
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
