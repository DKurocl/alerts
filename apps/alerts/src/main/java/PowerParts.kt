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
import androidx.compose.runtime.remember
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
        else PowerStatus("Outages are possible", null, null, if (today) PowerMode.ON else PowerMode.OTHER)
    }
    if (!today) {
        val off = daySummary(date, planned).off
        return PowerStatus(off.compact(), "without power", null, PowerMode.OTHER)
    }
    val current = planned.firstOrNull { now >= it.start && now < it.end }
    val next = planned.firstOrNull { it.start > now }
    return when {
        current != null -> PowerStatus("No power", "back in " + Duration.between(now, current.end).compactClock(), null, PowerMode.OFF)
        next != null -> PowerStatus("Power is on", "off in " + Duration.between(now, next.start).compactClock(), null, PowerMode.ON)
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
    val still = LocalPowerSave.current
    val status = powerStatus(date, windows, now, today)
    val colors = powerColors(status.mode)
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
    // On the calm green card green cells would read as power; the outage is drawn in the ink instead.
    val cells = if (status.mode == PowerMode.ON) ink else accent
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val slide = MaterialTheme.motionScheme.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val description = status.headline + (status.countdown?.let { ", $it" } ?: "") + (status.detail?.let { ", $it" } ?: "")

    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(40.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(date.format(dayFormat), style = MaterialTheme.typography.titleSmall, color = ink.copy(alpha = 0.92f), modifier = Modifier.weight(1f).padding(end = 12.dp))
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
                    if (status.detail != null) Text(status.detail, style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.92f))
                }
                if (!large) Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(76.dp).graphicsLayer { rotationZ = if (still) 0f else angle; scaleX = breath.takeUnless { still } ?: 1f; scaleY = breath.takeUnless { still } ?: 1f }
                        .background(accent, MorphShape(morph, progress)))
                    Symbol(Glyph.BOLT, size = 32.dp, color = onAccent, filled = status.mode != PowerMode.OFF, bold = status.mode == PowerMode.OFF)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HourCells(date, windows, if (today) now else null, ink, paper, cells)
                HourAxis(color = ink.copy(alpha = 0.92f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(width = 20.dp, height = 12.dp).background(cells, RoundedCornerShape(4.dp)))
                Text("No power", style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.92f))
                if (windows.any { it.kind == OutageKind.POSSIBLE }) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(width = 20.dp, height = 12.dp).background(cells.copy(alpha = 0.55f), RoundedCornerShape(4.dp)))
                    Text("Possible", style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.92f))
                }
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.92f))
        }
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
    val still = LocalPowerSave.current
    val haptics = rememberHaptics()
    val start = date.atStartOfDay(outageZone).toInstant()
    val grow = androidx.compose.runtime.remember(date) { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(date) { if (still) grow.snapTo(1f) else { grow.snapTo(0f); grow.animateTo(1f, spec) } }
    val pulse by rememberInfiniteTransition(label = "Now pulse").animateFloat(0.15f, 0.4f,
        infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    var scrub by remember(date) { mutableStateOf<Double?>(null) }
    LaunchedEffect(scrub) { if (scrub != null) { kotlinx.coroutines.delay(2500); scrub = null } }
    val sorted = windows.sortedBy { it.start }
    val planned = sorted.filter { it.kind == OutageKind.PLANNED }
    val possible = sorted.filter { it.kind == OutageKind.POSSIBLE }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val pillStyle = MaterialTheme.typography.labelLarge.copy(color = paper)
    fun hourOf(instant: Instant) = Duration.between(start, instant).toMillis() / 3_600_000.0
    fun covered(list: List<OutageInterval>, hour: Int) = list.sumOf { (minOf(hourOf(it.end), hour + 1.0) - maxOf(hourOf(it.start), hour.toDouble())).coerceAtLeast(0.0) }.toFloat()
    fun instantOf(hours: Double): Instant = start.plusMillis((hours * 3_600_000).toLong())
    fun clock(instant: Instant): String = instant.atZone(outageZone).format(timeFormat).let { if (it == "00:00" && instant > start) "24:00" else it }
    fun insideAt(hours: Double): OutageInterval? = instantOf(hours).let { at -> sorted.firstOrNull { at >= it.start && at < it.end } }
    /** What the power is doing at [hours] and until when, in one short line. */
    fun describe(hours: Double): String {
        val at = instantOf(hours)
        val inside = insideAt(hours)
        val upcoming = planned.firstOrNull { it.start > at }
        return clock(at) + "  " + when {
            inside?.kind == OutageKind.PLANNED -> "off until " + clock(inside.end)
            inside?.kind == OutageKind.POSSIBLE -> "maybe off until " + clock(inside.end)
            upcoming != null -> "on until " + clock(upcoming.start)
            else -> "on until the end of the day"
        }
    }
    val description = "Power by hour. " + (if (planned.isEmpty()) "No outages planned." else "No power " + planned.joinToString(", ") { it.label(date) } + ".")
    fun move(x: Float, width: Int) {
        val to = (Math.round((x / width * 24.0).coerceIn(0.0, 23.99) * 12) / 12.0)
        val from = scrub
        if (from != to) {
            if (from == null) haptics.tick()
            else if (insideAt(from)?.kind != insideAt(to)?.kind && (insideAt(from)?.kind == OutageKind.PLANNED || insideAt(to)?.kind == OutageKind.PLANNED)) haptics.threshold()
            else if (from.toInt() != to.toInt()) haptics.scrub(0.3f)
            scrub = to
        }
    }
    Canvas(
        modifier.fillMaxWidth().height(76.dp).semantics { contentDescription = description }
            .then(if (!scrubbable) Modifier else Modifier
                .pointerInput(sorted) { detectTapGestures { move(it.x, size.width) } }
                .pointerInput(sorted) { detectHorizontalDragGestures(onDragStart = { move(it.x, size.width) }, onHorizontalDrag = { change, _ -> move(change.position.x, size.width) }) }),
    ) {
        val gap = 3.dp.toPx(); val width = (size.width - 23 * gap) / 24f; val top = 32.dp.toPx(); val full = 40.dp.toPx()
        val corner = CornerRadius(6.dp.toPx())
        fun xOf(hours: Double): Float { val hour = hours.toInt().coerceIn(0, 23); return hour * (width + gap) + ((hours - hour).toFloat().coerceIn(0f, 1f)) * width }
        val currentHours = now?.takeIf { it >= start && it < start.plus(Duration.ofDays(1)) }?.let(::hourOf)
        for (hour in 0 until 24) {
            val left = hour * (width + gap)
            val progress = (grow.value * 1.5f - hour / 24f * 0.5f).coerceIn(0f, 1.12f)
            val height = full * progress
            val y = top + (full - height) / 2
            val over = currentHours != null && currentHours >= hour + 1
            val cell = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(left, y, left + width, y + height, corner)) }
            drawPath(cell, ink.copy(alpha = if (over) 0.1f else 0.22f))
            clipPath(cell) {
                val bottom = y + height
                val maybe = covered(possible, hour).coerceIn(0f, 1f); val sure = covered(planned, hour).coerceIn(0f, 1f)
                if (maybe > 0f) drawRect(accent.copy(alpha = if (over) 0.25f else 0.55f), Offset(left, bottom - height * maybe), Size(width, height * maybe))
                if (sure > 0f) drawRect(accent.copy(alpha = if (over) 0.4f else 1f), Offset(left, bottom - height * sure), Size(width, height * sure))
            }
        }
        val marked = scrub ?: currentHours
        if (marked != null) {
            val x = xOf(marked)
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            val from = Offset(x, 26.dp.toPx()); val to = Offset(x, top + full + 6.dp.toPx())
            drawLine(ink.copy(alpha = if (still || scrub != null) 0.3f else pulse), from, to, 11.dp.toPx(), cap = cap)
            drawLine(paper, from, to, 7.dp.toPx(), cap = cap)
            drawLine(ink, from, to, 3.5.dp.toPx(), cap = cap)
            val layout = measurer.measure(if (scrub != null) describe(marked) else clock(instantOf(marked)), pillStyle)
            val pw = layout.size.width + 20.dp.toPx(); val ph = 24.dp.toPx()
            val left = (x - pw / 2).coerceIn(0f, size.width - pw)
            drawRoundRect(ink, Offset(left, 0f), Size(pw, ph), CornerRadius(ph / 2))
            drawText(layout, topLeft = Offset(left + 10.dp.toPx(), (ph - layout.size.height) / 2))
        }
    }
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
        mode == PowerMode.ON -> calmColors(dark)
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
                    // The queue's number keeps its room when the system font is big.
                    val labelWidth = 28.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 2f)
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
                                maxLines = 1, softWrap = false, modifier = Modifier.width(labelWidth))
                            DayBar(date, windows.orEmpty(), null, 16.dp, Modifier.weight(1f),
                                if (mine) BarColors(cs.onPrimaryContainer.copy(alpha = 0.16f), cs.onPrimaryContainer, cs.onPrimaryContainer.copy(alpha = 0.4f), cs.onPrimaryContainer) else BarColors.theme(), bounce = true)
                        }
                    }
                    Box(Modifier.padding(start = labelWidth + 22.dp, top = 4.dp)) { HourAxis() }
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
