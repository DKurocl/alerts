package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
    PageScaffold("Alerts", onBack = null, modifier = modifier, bottomBar = bottomBar,
        actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = { actions.onRefreshAir(); actions.schedule.onRefresh() },
        busy = state.schedule.refreshing || state.airStatus == SourceStatus.CHECKING) {
        val value = state.home
        val hasAnswer = state.air != null
        val stale = state.air != null && (state.airStatus == SourceStatus.UNAVAILABLE || state.airStatus == SourceStatus.UNAUTHORIZED ||
            settings?.mode?.let { !state.air.isFresh(now, it) } == true)
        StatusCard(value.takeIf { hasAnswer }, state.homeLook() ?: look(null), since = sinceText(state, value).takeUnless { stale }, checked = state.air?.checkedAt?.let { "Checked " + it.checkedAt(now) }, stale = stale, source = "")
        airProblem(state.airStatus, state.air, now, settings?.mode)?.let { problem ->
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Source problem", problem, leading = { EntryIcon(Glyph.WARNING) }) })
        }
        // What is coming, in one group: the next hour's risk and what Ukrenergo says about the grid.
        val insights = listOfNotNull(outlookRow(state, onOutlook), gridRow(state.grid(), now) { actions.onOpenUrl("https://t.me/Ukrenergo") })
        if (insights.isNotEmpty()) FamilyGroup(null, insights)
        PowerGlance(state, onSchedule)
        TodayAgenda(state, onClasses)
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
private fun StatusCard(value: AirAlertState?, look: AlertLook, since: String?, checked: String?, stale: Boolean, source: String) {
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
    val morph = androidx.compose.runtime.remember { androidx.graphics.shapes.Morph(androidx.compose.material3.MaterialShapes.Cookie9Sided, androidx.compose.material3.MaterialShapes.SoftBurst) }
    val progress by androidx.compose.animation.core.animateFloatAsState(if (alerting) 1f else 0f, if (still) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.slowSpatialSpec(), label = "Alert shape morph")
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$headline. $detail Khmelnytska oblast" }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // A new answer rolls in from below, as the Power page's headline does; nothing moves in Battery Saver.
                    val slide = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
                    androidx.compose.animation.AnimatedContent(headline, label = "Alert headline", transitionSpec = {
                        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        else (androidx.compose.animation.slideInVertically(slide) { it / 2 } + androidx.compose.animation.fadeIn()) togetherWith
                            (androidx.compose.animation.slideOutVertically(slide) { -it / 2 } + androidx.compose.animation.fadeOut())
                    }) { Text(it, style = MaterialTheme.typography.headlineLargeEmphasized) }
                    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyLarge, color = ink)
                }
                if (!large) Box(Modifier.padding(start = 12.dp).size(76.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(76.dp).background(accent, MorphShape(morph, progress)))
                    val glyph = if (stale) Glyph.HISTORY else look.glyph.takeUnless { it == Glyph.CHECK_CIRCLE } ?: Glyph.CHECK
                    // The sign inside the shape swaps with a small pop, while the shape itself morphs around it.
                    val pop = MaterialTheme.motionScheme.fastSpatialSpec<Float>(); val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                    androidx.compose.animation.AnimatedContent(glyph, label = "Alert glyph", transitionSpec = {
                        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        else (androidx.compose.animation.scaleIn(pop, initialScale = 0.4f) + androidx.compose.animation.fadeIn(fade)) togetherWith
                            (androidx.compose.animation.scaleOut(pop, targetScale = 0.4f) + androidx.compose.animation.fadeOut(fade))
                    }) { Symbol(it, size = 36.dp, color = onAccent, filled = true, bold = alerting) }
                }
            }
            if (since != null || checked != null) {
                // A big system font leaves no room for both on one line: the time since first, the check under it.
                val sinceText: @Composable (Modifier) -> Unit = { m -> Text(since.orEmpty(), style = MaterialTheme.typography.titleMedium, modifier = m) }
                val checkedText: @Composable () -> Unit = { if (checked != null) Text(checked, style = MaterialTheme.typography.bodySmall, color = ink) }
                if (large) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { if (since != null) sinceText(Modifier); checkedText() }
                else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) { sinceText(Modifier.weight(1f)); checkedText() }
            }
        }
    }
}

/**
 * Your subqueue at a glance, and the way into the Power page: what the power is doing, when that changes, and today's 24 hour cells.
 * Quiet while the power is on (green only in the bolt, the outages to come in the primary); the strong primary container while it is off, because that is when you look.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PowerGlance(state: AppState, onSchedule: () -> Unit) {
    val queue = state.schedule.settings?.queue
    val now = state.schedule.now
    if (queue == null) {
        FamilyGroup(null, listOf { place -> FamilyRow(place, "Choose your subqueue", "Needed for outage times", leading = { EntryIcon(Glyph.BOLT) }, onClick = onSchedule) })
        return
    }
    val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    if (state.schedule.rows.none { it.queue == queue && it.date == today }) {
        FamilyGroup(null, listOf { place -> FamilyRow(place, "No schedule for today yet", "Power, subqueue $queue", leading = { EntryIcon(Glyph.BOLT) }, onClick = onSchedule) })
        return
    }
    val windows = windowsOf(state.schedule, today, queue)
    val status = powerStatus(today, windows, now, true)
    val upcoming = outagesAround(state.schedule.rows, queue, now).second
    val off = status.mode == PowerMode.OFF
    val cs = MaterialTheme.colorScheme
    val strong = powerColors(PowerMode.OFF)
    val calm = powerColors(PowerMode.ON)
    val paperTarget = if (off) strong.paper else Surfaces.card
    val inkTarget = if (off) strong.ink else cs.onSurface
    val accentTarget = if (off) strong.accent else calm.accent.withContrast(paperTarget, 4.5f)
    val onAccentTarget = if (off) strong.onAccent else calm.onAccent.withContrast(accentTarget, 4.5f)
    // Green says the power is on, so an outage in the cells is never green: it is the primary, the colour of the power being off.
    // The same ink as the Power page draws its outage cells in, so "no power" is one colour across the app, not the theme's.
    val cellsTarget = if (off) strong.accent else calm.ink.withContrast(paperTarget, 4.5f)
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val paper by animateColorAsState(paperTarget, spec, label = "Glance paper")
    val ink by animateColorAsState(inkTarget, spec, label = "Glance ink")
    val accent by animateColorAsState(accentTarget, spec, label = "Glance accent")
    val onAccent by animateColorAsState(onAccentTarget, spec, label = "Glance glyph")
    val cells by animateColorAsState(cellsTarget, spec, label = "Glance cells")
    // The line under the headline: when it changes, and for an outage the hours it covers.
    val line = when {
        off -> listOfNotNull(status.countdown, windows.firstOrNull { it.kind == OutageKind.PLANNED && now >= it.start && now < it.end }?.let { "at ${it.end.clock()}" }).joinToString(", ")
        status.countdown != null -> status.countdown + (upcoming?.let { ", ${it.start.clock()} to ${it.end.clock()}" }.orEmpty())
        upcoming != null -> "Next outage tomorrow, ${upcoming.start.clock()} to ${upcoming.end.clock()}"
        else -> status.detail.orEmpty()
    }
    Surface(onClick = onSchedule, color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth()
        .semantics { contentDescription = status.headline + (if (line.isNotEmpty()) ", $line" else "") + ". Open the power page" }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(44.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(if (off) Glyph.POWER_SETTINGS_NEW else Glyph.BOLT, size = 24.dp, color = onAccent, filled = !off, bold = off)
                }
                Column(Modifier.weight(1f)) {
                    Text(status.headline, style = MaterialTheme.typography.titleLargeEmphasized)
                    if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyMedium, color = ink)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HourCells(today, windows, now, ink, paper, cells, scrubbable = false, animateIn = false)
                HourAxis(color = ink)
            }
        }
    }
}

/** One class still to come today, with what the power does during it. */
private class AgendaItem(val start: Instant, val end: Instant, val title: String, val summary: String, val power: Boolean)

/**
 * What is left of today: the classes, each saying whether the power is out during it. The outages themselves are already on the card above
 * with the day's cells, so they are not listed a second time.
 * When nothing is left, the next class (tomorrow or later) so the page still answers "what is next".
 */
@Composable
private fun TodayAgenda(state: AppState, onClasses: () -> Unit) {
    val settings = state.schedule.settings
    val now = state.schedule.now
    val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    val queue = settings?.queue
    val classes = settings?.let { state.timetable.slots(today, it.weekShift, it.fridayOffset) }.orEmpty().filter { it.end > now }
    val items = (classes.map { slot ->
        val where = if (slot.lesson.room.isEmpty()) "" else ", room ${slot.lesson.room}"
        AgendaItem(slot.start, slot.end, slot.lesson.subject, slot.lesson.kind.label + where + (powerNoteFor(state.schedule, queue, slot)?.let { "\n$it" } ?: ""),
            powerNoteFor(state.schedule, queue, slot) != null)
    }).sortedBy { it.start }
    if (items.isEmpty()) {
        settings?.let { state.timetable.upcoming(now, it.weekShift, it.fridayOffset) }?.let { slot ->
            FamilyGroup(null, listOf { place -> FamilyRow(place, slot.lesson.subject,
                "${classWhen(slot, now)}. ${slot.lesson.kind.label}" + (if (slot.lesson.room.isEmpty()) "" else ", room ${slot.lesson.room}"),
                leading = { EntryIcon(Glyph.SCHEDULE) }, onClick = onClasses) })
        }
        return
    }
    // A big system font leaves no room for a time column beside the title: the times go on the first line of the summary instead.
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    FamilyGroup("Today", items.map { item -> { place ->
        FamilyRow(place, item.title, if (large) "${item.start.clock()} to ${item.end.clock()}\n${item.summary}" else item.summary, highlighted = now >= item.start && now < item.end, onClick = onClasses,
            leading = if (large) null else ({
                Column(Modifier.widthIn(min = 52.dp)) {
                    Text(item.start.clock(), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                    Text(item.end.clock(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }))
    } })
}
