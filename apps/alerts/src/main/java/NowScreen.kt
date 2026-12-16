package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import ua.olex.family.Surfaces
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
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
    val stale = air != null && !air.isFresh(now, mode ?: PollMode.PUSH)
    return when {
        status == SourceStatus.NO_TOKEN && air == null -> "Regional data is not available yet. No token required."
        status == SourceStatus.UNAUTHORIZED -> "Check your alerts.in.ua token in Settings."
        status == SourceStatus.RATE_LIMITED -> "Updates paused by alerts.in.ua."
        age != null && age < Duration.ofMinutes(-2) -> "Update time is in the future. Check the device clock."
        status == SourceStatus.UNAVAILABLE && age != null -> "Source unavailable. Checked ${age.words()} ago."
        status == SourceStatus.UNAVAILABLE -> "Source unavailable. Pull down to retry."
        stale && age != null -> "Last update ${age.words()} ago"
        else -> null
    }
}

/** Refresh the visible civil status on either tab. The repository coalesces resume and background calls. */
@Composable
internal fun RefreshCivilAlerts(refresh: () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val current by androidx.compose.runtime.rememberUpdatedState(refresh)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                current()
                kotlinx.coroutines.delay(30_000)
            }
        }
    }
}

@Composable
internal fun NowScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, onSchedule: () -> Unit, onClasses: () -> Unit, modifier: Modifier = Modifier, onMap: () -> Unit) {
    val settings = state.schedule.settings
    val now = state.schedule.now
    RefreshCivilAlerts(actions.onRefreshAir)
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val dateFormat = if (largeText) "MMM\u00a0d" else "EEE, MMM\u00a0d"
    val subtitle = (settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION).raionShort() + " · " +
        now.atZone(ua.olex.alerts.model.outageZone).format(java.time.format.DateTimeFormatter.ofPattern(dateFormat, java.util.Locale.ENGLISH))
    PageScaffold("Alerts", onBack = null, modifier = modifier, bottomBar = bottomBar, subtitle = subtitle,
        actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = { actions.onRefreshAir(); actions.schedule.onRefresh() },
        busy = state.schedule.refreshing || state.airStatus == SourceStatus.CHECKING) {
        val value = state.home
        val stale = state.hasCachedAir
        val problem = airProblem(state.airStatus, state.air, now, settings?.mode)
        val look = state.homeLook() ?: look(null)
        val scheme = MaterialTheme.colorScheme
        val tone = state.homeTone(value)
        val paper = tone?.paper ?: scheme.secondaryContainer
        val ink = tone?.ink ?: scheme.onSecondaryContainer
        ua.olex.family.HeroCard(modifier = Modifier.clip(RoundedCornerShape(28.dp))
            .clickable(onClickLabel = "Show my raion on the map", onClick = onMap), container = paper) {
            // The headline says the state with its symbol beside it; a small line above appears only when the reading is old, so nothing is said
            // twice ("Air alert status" over "Air alert" did).
            if (stale) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Symbol(Glyph.HISTORY, size = 24.dp, color = ink)
                Text("Current status unknown", style = MaterialTheme.typography.titleLarge, color = ink)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // The symbol in the tone's accent: red triangle, amber radar, green tick, so the state shows in colour and shape before the words.
                if (!stale) Symbol(look.glyph, size = 32.dp, color = tone?.accent ?: ink)
                Text(if (stale) "Last known · ${look.headline}" else look.headline, style = if (stale) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium, color = ink)
            }
            if (look.detail.isNotBlank() && value != null && value != AirAlertState.UNKNOWN) Text(look.detail, style = MaterialTheme.typography.bodyLarge, color = ink)
            val since = sinceText(state, value)?.takeUnless { stale }
            val checked = state.air?.takeUnless {
                stale && state.airStatus in setOf(SourceStatus.UNAVAILABLE, SourceStatus.AVAILABLE, SourceStatus.CHECKING)
            }?.let { "Checked " + it.checkedAt.checkedAt(now) }
            causeText(state, value)?.takeUnless { stale }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink) }
            if (problem != null) Text(problem, style = MaterialTheme.typography.bodyMedium, color = ink)
            val timing = listOfNotNull(since, checked).joinToString(if (largeText) "\n" else " · ")
            if (timing.isNotBlank()) Text(timing, style = MaterialTheme.typography.bodyMedium, color = ink)
        }
        val event = nextEvent(state)
        if (event != null) FamilyGroup(if (event.live) "Current class" else "Next class", listOf { place ->
            FamilyRow(place, event.title, event.summary, leading = if (largeText) null else ({ EntryIcon(Glyph.SCHEDULE) }), onClick = onClasses)
        })
        ua.olex.family.GroupTitle("Power today")
        PowerBlock(RoundedCornerShape(UiTokens.outerCorner), state, onSchedule)
        gridLine(state.grid(), now)?.let { line ->
            FamilyGroup("Grid updates", listOf { place ->
                FamilyRow(place, line.title, line.summary, danger = line.alert, leading = { EntryIcon(line.glyph) },
                    onClick = { actions.onOpenUrl("https://t.me/Ukrenergo") })
            })
        }
    }
}

/** Why the home alert is on, from alerts.in.ua's threat list, only while the alert is on and the list is fresh. */
private fun causeText(state: AppState, value: AirAlertState?): String? {
    if (value != AirAlertState.ACTIVE && value != AirAlertState.PARTIAL) return null
    val detail = state.detail ?: return null
    if (Duration.between(detail.checkedAt, state.schedule.now) !in Duration.ofMinutes(-2)..Duration.ofMinutes(5)) return null
    val raion = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val causes = detail.causesOf("$HOME_OBLAST/$raion") - ua.olex.alerts.model.AlertCause.UNKNOWN
    if (causes.isEmpty()) return null
    return "Reason: " + causes.sortedBy { it.ordinal }.joinToString(", ") { it.label }
}

private fun sinceText(state: AppState, value: AirAlertState?): String? {
    if (value == null || value == AirAlertState.UNKNOWN) return null
    if (value == AirAlertState.ACTIVE) state.raionSince()?.let { since -> return "Since ${since.clock()} · ${Duration.between(since, state.schedule.now).words()}" }
    val periods = state.history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST } ?: return null
    val active = value == AirAlertState.ACTIVE || value == AirAlertState.PARTIAL
    val since = ua.olex.alerts.model.stateSince(periods, active) ?: return null
    val length = Duration.between(since, state.schedule.now).words()
    return if (active) "Since ${since.clock()} · $length" else "Quiet for $length"
}

@Composable
private fun Block(shape: Shape, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = Surfaces.card, content: @Composable () -> Unit) {
    if (onClick != null) Surface(onClick = onClick, color = color, shape = shape, modifier = modifier.fillMaxWidth(), content = content)
    else Surface(color = color, shape = shape, modifier = modifier.fillMaxWidth(), content = content)
}

@Composable
private fun PowerBlock(shape: Shape, state: AppState, onSchedule: () -> Unit) {
    val queue = state.schedule.settings?.queue
    val now = state.schedule.now
    val cs = MaterialTheme.colorScheme
    val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    val row = state.schedule.rows.firstOrNull { it.queue == queue && it.date == today }
    if (queue == null || row == null) {
        val title = if (queue == null) "Choose your subqueue" else "No schedule for today yet"
        val summary = if (queue == null) "Needed for outage times" else "Subqueue $queue"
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
    val heading = scheduleHeading(row.manual, state.schedule.source) ?: status.headline
    val upcoming = outagesAround(state.schedule.rows, queue, now).second
    val off = status.mode == PowerMode.OFF
    val line = when {
        status.mode == PowerMode.OTHER -> status.detail.orEmpty()
        off -> listOfNotNull(status.countdown, windows.firstOrNull { it.kind == OutageKind.PLANNED && now >= it.start && now < it.end }?.let { "at ${it.end.clock()}" }).joinToString(", ")
        status.countdown != null -> status.countdown.replaceFirstChar { it.uppercase() } + (upcoming?.let { " · ${it.start.clock()} to ${it.end.clock()}" }.orEmpty())
        upcoming != null -> "Next outage ${if (upcoming.start.atZone(ua.olex.alerts.model.outageZone).toLocalDate() == today) "today" else "tomorrow"}, ${upcoming.start.clock()} to ${upcoming.end.clock()}"
        else -> status.detail.orEmpty()
    }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val disc by animateColorAsState(if (off) cs.tertiaryContainer else cs.secondaryContainer, spec, label = "Power disc")
    val discInk by animateColorAsState(if (off) cs.onTertiaryContainer else cs.onSecondaryContainer, spec, label = "Power disc glyph")
    Block(shape, onClick = onSchedule, modifier = Modifier.semantics { contentDescription = heading + (if (line.isNotEmpty()) ", $line" else "") + ". Today's schedule. Open the power page" }) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(disc, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(if (off) Glyph.POWER_SETTINGS_NEW else Glyph.BOLT, size = 20.dp, color = discInk, filled = !off, bold = off)
                }
                Column(Modifier.weight(1f)) {
                    Text(heading, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
                    if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, fontFeatureSettings = "tnum"), color = cs.onSurfaceVariant)
                }
            }
            PowerDayStrip(today, windows, now, interactive = false)
        }
    }
}

/** What is next in the day: the class now or the next one, how many follow, and what the power does during it. */
private class EventLine(val title: String, val summary: String, val live: Boolean = false)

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
        return EventLine("${classWhen(slot, now)} · ${kindRoom(slot)}", slot.lesson.subject)
    }
    val time = if (now >= first.start) "Now, until ${first.end.clock()}" else "${first.start.clock()} to ${first.end.clock()}"
    // Line one says when and what; line two what the power does during it and how many more follow.
    val second = listOfNotNull(powerNoteFor(state.schedule, queue, first), if (rest.size > 1) "${rest.size - 1} more today" else null).joinToString(" · ")
    return EventLine("$time · ${kindRoom(first)}", first.lesson.subject + if (second.isEmpty()) "" else "\n$second", now >= first.start)
}
