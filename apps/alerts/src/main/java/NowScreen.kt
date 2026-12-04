package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import ua.olex.family.Surfaces
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.data.toDays
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.scheduledPowerAt
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.Symbol
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.Instant

/** The outage now and the next planned one for [queue], from every stored schedule. */
internal fun outagesAround(rows: List<QueueSchedule>, queue: QueueId?, now: Instant): Pair<OutageInterval?, OutageInterval?> {
    if (queue == null) return null to null
    val planned = mergeOutages(rows.filter { it.queue == queue }.flatMap { it.intervals }.filter { it.kind == OutageKind.PLANNED })
    return planned.firstOrNull { now in it } to planned.filter { it.start > now }.minByOrNull { it.start }
}

/** Why the alert state cannot be trusted right now, in words; null when it is current. */
internal fun airProblem(status: SourceStatus, air: AirSnapshot?, now: Instant, mode: PollMode?): String? {
    val age = air?.let { Duration.between(it.checkedAt, now) }
    val stale = air != null && mode != null && !air.isFresh(now, mode)
    return when {
        status == SourceStatus.NO_TOKEN -> null
        status == SourceStatus.UNAUTHORIZED -> "alerts.in.ua refused the token. Check it in Settings."
        status == SourceStatus.RATE_LIMITED -> "alerts.in.ua asked Alerts to slow down. Showing the last answer."
        status == SourceStatus.UNAVAILABLE && age != null -> "The alert source is unreachable. Last known ${age.words()} ago, so this may be out of date."
        status == SourceStatus.UNAVAILABLE -> "The alert source is unreachable and nothing is stored yet."
        stale && age != null -> "Last checked ${age.words()} ago." + if (mode == PollMode.SAVER) " Switch to Live monitoring for fresher answers." else " Check the connection."
        else -> null
    }
}

@Composable
internal fun NowScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, onSchedule: () -> Unit, onClasses: () -> Unit, onOutlook: () -> Unit, modifier: Modifier = Modifier) {
    val settings = state.schedule.settings
    val now = state.schedule.now
    // While the screen is open the answer is kept current without a tap; the source is about 2 KB and answers "not modified".
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { actions.onRefreshAir(); kotlinx.coroutines.delay(30_000) } } }
    val subtitle = (settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION).raionShort() + " · " +
        now.atZone(ua.olex.alerts.model.outageZone).format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.ENGLISH))
    PageScaffold("Alerts", onBack = null, modifier = modifier, bottomBar = bottomBar, subtitle = subtitle,
        actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = { actions.onRefreshAir(); actions.schedule.onRefresh() },
        busy = state.schedule.refreshing || state.airStatus == SourceStatus.CHECKING) {
        val value = state.home
        val hasAnswer = state.air != null
        val stale = state.air != null && (state.airStatus == SourceStatus.UNAVAILABLE || state.airStatus == SourceStatus.UNAUTHORIZED ||
            settings?.mode?.let { !state.air.isFresh(now, it) } == true)
        airProblem(state.airStatus, state.air, now, settings?.mode)?.let { problem ->
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Source problem", problem) })
        }
        // Group one: the air. The answer, then what is coming (the next hour's risk, or how long this alert usually lasts) and what Ukrenergo says.
        val lines = listOfNotNull(outlookLine(state)?.let { it to onOutlook }, gridLine(state.grid(), now)?.let { it to { actions.onOpenUrl("https://t.me/Ukrenergo") } })
        JoinedGroup(UiTokens.outerCorner, 6.dp, listOf<@Composable (Shape) -> Unit>(
            { shape -> StatusCard(shape, value.takeIf { hasAnswer }, state.homeLook() ?: look(null), since = sinceText(state, value).takeUnless { stale },
                checked = state.air?.checkedAt?.let { "Checked " + it.checkedAt(now) }, stale = stale) },
        ) + lines.map { (line, open) -> { shape: Shape -> LineBlock(shape, line, open) } })
        Spacer(Modifier.height(6.dp))
        // Group two: the power and the next thing in the day, on one card tone.
        JoinedGroup(24.dp, 8.dp, listOfNotNull<@Composable (Shape) -> Unit>(
            { shape -> PowerBlock(shape, state, onSchedule) },
            nextEvent(state)?.let { event -> { shape: Shape -> EventBlock(shape, event, onClasses) } },
        ))
    }
}

private fun sinceText(state: AppState, value: AirAlertState?): String? {
    if (value == AirAlertState.ACTIVE) state.raionSince()?.let { since -> return "For ${Duration.between(since, state.schedule.now).words()}, since ${since.clock()}" }
    val periods = state.history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST } ?: return null
    val active = value == AirAlertState.ACTIVE || value == AirAlertState.PARTIAL
    val since = ua.olex.alerts.model.stateSince(periods, active) ?: return null
    val length = Duration.between(since, state.schedule.now).words()
    return if (active) "For $length, since ${since.clock()}" else "Quiet for $length"
}

/**
 * The answer to "is there an alert": a card in the colour of the answer, the sentence large, and a shape beside it that says the same without
 * words: a slow cookie with a check while calm, a faster burst with a warning when there is an alert. Out-of-date data is never coloured:
 * a calm colour on an old answer would be trusted.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusCard(shape: Shape, value: AirAlertState?, look: AlertLook, since: String?, checked: String?, stale: Boolean) {
    val cs = MaterialTheme.colorScheme
    val still = ua.olex.family.LocalPowerSave.current
    val dark = cs.surface.luminance() < 0.5f
    val tones = when {
        stale -> HeroColors(cs.surfaceContainerHighest, cs.onSurfaceVariant, cs.onSurfaceVariant, cs.surfaceContainerHighest)
        value == AirAlertState.ACTIVE -> if (dark) HeroColors(cs.errorContainer, cs.onErrorContainer, cs.onErrorContainer, cs.errorContainer) else HeroColors(cs.error, cs.onError, cs.onError, cs.error)
        value == AirAlertState.PARTIAL -> if (dark) HeroColors(cs.surfaceContainerHighest, cs.onSurface, cs.error, cs.onError) else HeroColors(cs.errorContainer, cs.onErrorContainer, cs.error, cs.onError)
        value == AirAlertState.NO_ALERT_REPORTED -> calmColors(dark)
        else -> HeroColors(cs.surfaceContainerHigh, cs.onSurfaceVariant, cs.onSurfaceVariant, cs.surfaceContainerHigh)
    }
    val accentTone = tones.accent.withContrast(tones.paper, 3f)
    val glyphTone = tones.onAccent.withContrast(accentTone, 4.5f)
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val paper by animateColorAsState(tones.paper, spec, label = "Alert paper")
    val ink by animateColorAsState(tones.ink, spec, label = "Alert ink")
    val accent by animateColorAsState(accentTone, spec, label = "Alert shape")
    val onAccent by animateColorAsState(glyphTone, spec, label = "Alert glyph")
    val headline = when {
        stale && value != null && value != AirAlertState.UNKNOWN -> "Last known: " + look.headline.replaceFirstChar { it.lowercase() }
        else -> look.headline
    }
    val detail = look.detail
    val alerting = !stale && (value == AirAlertState.ACTIVE || value == AirAlertState.PARTIAL)
    val morph = androidx.compose.runtime.remember { androidx.graphics.shapes.Morph(androidx.compose.material3.MaterialShapes.Cookie12Sided, androidx.compose.material3.MaterialShapes.SoftBurst) }
    val progress by androidx.compose.animation.core.animateFloatAsState(if (alerting) 1f else 0f, if (still) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.slowSpatialSpec(), label = "Alert shape morph")
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    Surface(color = paper, contentColor = ink, shape = shape, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$headline. $detail Khmelnytska oblast" }) {
        Column(Modifier.heightIn(min = 112.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // A new answer rolls in from below, as the Power page's headline does; nothing moves in Battery Saver.
                    val slide = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
                    androidx.compose.animation.AnimatedContent(headline, label = "Alert headline", transitionSpec = {
                        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        else (androidx.compose.animation.slideInVertically(slide) { it / 2 } + androidx.compose.animation.fadeIn()) togetherWith
                            (androidx.compose.animation.slideOutVertically(slide) { -it / 2 } + androidx.compose.animation.fadeOut())
                    }) { Text(it, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium)) }
                    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = ink)
                }
                if (!large) Box(Modifier.padding(start = 12.dp).size(52.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(52.dp).background(accent, MorphShape(morph, progress)))
                    val glyph = if (stale) Glyph.HISTORY else look.glyph.takeUnless { it == Glyph.CHECK_CIRCLE } ?: Glyph.CHECK
                    // The sign inside the shape swaps with a small pop, while the shape itself morphs around it.
                    val pop = MaterialTheme.motionScheme.fastSpatialSpec<Float>(); val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                    androidx.compose.animation.AnimatedContent(glyph, label = "Alert glyph", transitionSpec = {
                        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        else (androidx.compose.animation.scaleIn(pop, initialScale = 0.4f) + androidx.compose.animation.fadeIn(fade)) togetherWith
                            (androidx.compose.animation.scaleOut(pop, targetScale = 0.4f) + androidx.compose.animation.fadeOut(fade))
                    }) { Symbol(it, size = 28.dp, color = onAccent, filled = true, bold = alerting) }
                }
            }
            if (since != null || checked != null) {
                // A big system font leaves no room for both on one line: the time since first, the check under it.
                val sinceText: @Composable (Modifier) -> Unit = { m -> Text(since.orEmpty(), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), modifier = m) }
                val checkedText: @Composable () -> Unit = { if (checked != null) Text(checked, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = ink) }
                if (large) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { if (since != null) sinceText(Modifier); checkedText() }
                else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) { sinceText(Modifier.weight(1f)); checkedText() }
            }
        }
    }
}

/** Shape of block [i] of [count] in a joined group: the group's outer corner on its edge, the inner corner where blocks meet. */
private fun joined(i: Int, count: Int, outer: Dp, inner: Dp): Shape {
    val top = if (i == 0) outer else inner
    val bottom = if (i == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

/** Blocks that read as one thing: a 3 dp seam, the outer corners round the group, the inner ones are tight. Each block is as tall as its content. */
@Composable
private fun JoinedGroup(outer: Dp, inner: Dp, blocks: List<@Composable (Shape) -> Unit>) {
    if (blocks.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        blocks.forEachIndexed { i, block -> block(joined(i, blocks.size, outer, inner)) }
    }
}

@Composable
private fun Block(shape: Shape, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = Surfaces.card, content: @Composable () -> Unit) {
    if (onClick != null) Surface(onClick = onClick, color = color, shape = shape, modifier = modifier.fillMaxWidth(), content = content)
    else Surface(color = color, shape = shape, modifier = modifier.fillMaxWidth(), content = content)
}

/** A glyph and two lines: the next hour's risk, the grid. Tapping opens what explains it. */
@Composable
private fun LineBlock(shape: Shape, line: InfoLine, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ink = if (line.alert) cs.onErrorContainer else cs.onSurface
    Block(shape, onClick = onClick, color = if (line.alert) cs.errorContainer else Surfaces.card) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Symbol(line.glyph, size = 18.dp, color = if (line.alert) cs.onErrorContainer else cs.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(line.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp), color = ink)
                Text(line.summary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"), color = if (line.alert) cs.onErrorContainer else cs.onSurfaceVariant)
            }
        }
    }
}

/**
 * Colours of the power strip. Fixed, like the calm green of the status card: "the power is on" is green and "an outage" is amber whatever the wallpaper is.
 * [light] is a future hour with power, [off] a planned outage, the two [now] colours the hour you are in.
 */
private class OutageTones(val light: Color, val lightNow: Color, val off: Color, val offNow: Color, val discInkOn: Color, val discInkOff: Color)

private fun outageTones(dark: Boolean) =
    if (dark) OutageTones(Color(0xFF384A40), Color(0xFF7BD89E), Color(0xFF7C581D), Color(0xFFF5B841), Color(0xFF082113), Color(0xFF3B2600))
    else OutageTones(Color(0xFFBFD8C7), Color(0xFF1B6C3E), Color(0xFFF0C86A), Color(0xFF8A5A00), Color.White, Color.White)

private enum class Cell { LIGHT, PLANNED, POSSIBLE, UNKNOWN }

/**
 * The 24 hours from the one you are in, so tomorrow's outages are visible tonight. An hour is an outage when at least half of it is covered;
 * hours after midnight with no schedule published for tomorrow are unknown, never "light".
 */
private fun rollingCells(schedule: ScheduleState, queue: QueueId, now: Instant): List<Cell> {
    val zone = ua.olex.alerts.model.outageZone
    val today = now.atZone(zone).toLocalDate()
    val tomorrow = today.plusDays(1)
    val known = schedule.rows.any { it.queue == queue && it.date == tomorrow }
    val firstHour = now.atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS).toInstant()
    val midnight = tomorrow.atStartOfDay(zone).toInstant()
    val windows = windowsOf(schedule, today, queue) + windowsOf(schedule, tomorrow, queue)
    fun minutes(from: Instant, to: Instant, kind: OutageKind) = windows.filter { it.kind == kind }.sumOf { w ->
        val s = maxOf(w.start, from); val e = minOf(w.end, to); if (e > s) Duration.between(s, e).toMinutes() else 0L
    }
    return List(24) { h ->
        val from = firstHour.plus(Duration.ofHours(h.toLong())); val to = from.plus(Duration.ofHours(1))
        when {
            from >= midnight && !known -> Cell.UNKNOWN
            minutes(from, to, OutageKind.PLANNED) >= 30 -> Cell.PLANNED
            minutes(from, to, OutageKind.POSSIBLE) >= 30 -> Cell.POSSIBLE
            else -> Cell.LIGHT
        }
    }
}

/** The power: what it is doing and when that changes, then the next 24 hours as a strip. Opens the Power page. */
@Composable
private fun PowerBlock(shape: Shape, state: AppState, onSchedule: () -> Unit) {
    val queue = state.schedule.settings?.queue
    val now = state.schedule.now
    val cs = MaterialTheme.colorScheme
    val dark = cs.surface.luminance() < 0.5f
    val tone = outageTones(dark)
    val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    if (queue == null || state.schedule.rows.none { it.queue == queue && it.date == today }) {
        val title = if (queue == null) "Choose your subqueue" else "No schedule for today yet"
        val summary = if (queue == null) "Needed for outage times" else "Power, subqueue $queue"
        Block(shape, onClick = onSchedule) {
            Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(cs.primaryContainer, CircleShape), contentAlignment = Alignment.Center) { Symbol(Glyph.BOLT, size = 20.dp, color = cs.onPrimaryContainer) }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
                    Text(summary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp), color = cs.onSurfaceVariant)
                }
            }
        }
        return
    }
    val windows = windowsOf(state.schedule, today, queue)
    val status = powerStatus(today, windows, now, true)
    val upcoming = outagesAround(state.schedule.rows, queue, now).second
    val off = status.mode == PowerMode.OFF
    val line = when {
        off -> listOfNotNull(status.countdown, windows.firstOrNull { it.kind == OutageKind.PLANNED && now >= it.start && now < it.end }?.let { "at ${it.end.clock()}" }).joinToString(", ")
        status.countdown != null -> status.countdown + (upcoming?.let { ", ${it.start.clock()} to ${it.end.clock()}" }.orEmpty())
        upcoming != null -> "Next outage ${if (upcoming.start.atZone(ua.olex.alerts.model.outageZone).toLocalDate() == today) "today" else "tomorrow"}, ${upcoming.start.clock()} to ${upcoming.end.clock()}"
        else -> status.detail.orEmpty()
    }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val disc by animateColorAsState(if (off) tone.offNow else tone.lightNow, spec, label = "Power disc")
    val discInk by animateColorAsState(if (off) tone.discInkOff else tone.discInkOn, spec, label = "Power disc glyph")
    val cells = rollingCells(state.schedule, queue, now)
    val firstHour = now.atZone(ua.olex.alerts.model.outageZone).hour
    Block(shape, onClick = onSchedule, modifier = Modifier.semantics { contentDescription = status.headline + (if (line.isNotEmpty()) ", $line" else "") + ". Next 24 hours. Open the power page" }) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(disc, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(if (off) Glyph.POWER_SETTINGS_NEW else Glyph.BOLT, size = 20.dp, color = discInk, filled = !off, bold = off)
                }
                Column(Modifier.weight(1f)) {
                    Text(status.headline, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
                    if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, fontFeatureSettings = "tnum"), color = cs.onSurfaceVariant)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(now.clock(), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium))
                Row(Modifier.fillMaxWidth().height(26.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    cells.forEachIndexed { i, cell ->
                        val color = when {
                            i == 0 -> if (off) tone.offNow else tone.lightNow
                            cell == Cell.PLANNED -> tone.off
                            cell == Cell.POSSIBLE -> lerp(tone.light, tone.off, 0.5f)
                            cell == Cell.UNKNOWN -> cs.outlineVariant
                            else -> tone.light
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().background(color, RoundedCornerShape(4.dp)))
                    }
                }
                HourAxis(labels = listOf(0, 6, 12, 18, 24).map { "%02d".format((firstHour + it) % 24) })
            }
        }
    }
}

/** What is next in the day: the class now or the next one, how many follow, and what the power does during it. */
private class EventLine(val title: String, val summary: String)

private fun nextEvent(state: AppState): EventLine? {
    val settings = state.schedule.settings ?: return null
    val now = state.schedule.now
    val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    val queue = settings.queue
    val rest = state.timetable.slots(today, settings.weekShift, settings.fridayOffset).filter { it.end > now }.sortedBy { it.start }
    fun kindRoom(slot: ua.olex.alerts.model.ClassSlot) = slot.lesson.kind.label + if (slot.lesson.room.isEmpty()) "" else ", room ${slot.lesson.room}"
    val first = rest.firstOrNull()
    if (first == null) {
        val slot = state.timetable.upcoming(now, settings.weekShift, settings.fridayOffset) ?: return null
        return EventLine(slot.lesson.subject, "${classWhen(slot, now)}. ${kindRoom(slot)}")
    }
    val time = if (now >= first.start) "Now, until ${first.end.clock()}" else "${first.start.clock()} to ${first.end.clock()}"
    // Line one says when and what; line two what the power does during it and how many more follow.
    val second = listOfNotNull(powerNoteFor(state.schedule, queue, first), if (rest.size > 1) "+${rest.size - 1} more today" else null).joinToString(" · ")
    return EventLine(first.lesson.subject, "$time · ${kindRoom(first)}" + if (second.isEmpty()) "" else "\n$second")
}

@Composable
private fun EventBlock(shape: Shape, event: EventLine, onClasses: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Block(shape, onClick = onClasses, modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).background(Surfaces.control, CircleShape), contentAlignment = Alignment.Center) { Symbol(Glyph.SCHEDULE, size = 18.dp, color = cs.onSurfaceVariant) }
            Column(Modifier.weight(1f)) {
                Text(event.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(event.summary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
