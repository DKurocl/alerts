package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    LaunchedEffect(Unit) { while (true) { actions.onRefreshAir(); kotlinx.coroutines.delay(30_000) } }
    PageScaffold("Alerts", onBack = null, modifier = modifier, bottomBar = bottomBar,
        actions = {
            HeaderAction(Glyph.REFRESH, "Refresh", { actions.onRefreshAir(); actions.schedule.onRefresh() })
            HeaderAction(Glyph.SETTINGS, "Settings", onSettings)
        }) {
        val value = state.home
        val hasAnswer = state.air != null
        val stale = state.air != null && (state.airStatus == SourceStatus.UNAVAILABLE || state.airStatus == SourceStatus.UNAUTHORIZED ||
            settings?.mode?.let { !state.air.isFresh(now, it) } == true)
        StatusCard(value.takeIf { hasAnswer }, state.homeLook() ?: look(null), since = sinceText(state, value).takeUnless { stale }, checked = state.air?.checkedAt?.checkedAt(now), stale = stale, source = "")
        airProblem(state.airStatus, state.air, now, settings?.mode)?.let { problem ->
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Source problem", problem, leading = { EntryIcon(Glyph.WARNING) }) })
        }
        // What is coming, in one group: the next hour's risk and what Ukrenergo says about the grid.
        val insights = listOfNotNull(outlookRow(state, onOutlook), gridRow(state.grid(), now) { actions.onOpenUrl("https://t.me/Ukrenergo") })
        if (insights.isNotEmpty()) FamilyGroup(null, insights)
        settings?.let { s -> state.timetable.upcoming(now, s.weekShift, s.fridayOffset) }?.let { slot ->
            val live = now in slot
            FamilyGroup(null, listOf { place -> FamilyRow(place, (if (live) "Now: " else "Next: ") + slot.lesson.subject,
                "${classWhen(slot, now)}. ${slot.lesson.kind.label}" + (if (slot.lesson.room.isEmpty()) "" else ", room ${slot.lesson.room}"),
                leading = { EntryIcon(Glyph.SCHEDULE) }, highlighted = live, onClick = onClasses) })
        }
        PowerGroup(state, onSchedule)
        val queue = settings?.queue
        val today = now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
        val row = state.schedule.rows.firstOrNull { it.queue == queue && it.date == today }
        if (row != null) {
            val midnight = today.atStartOfDay(ua.olex.alerts.model.outageZone).toInstant()
            val carry = state.schedule.rows.firstOrNull { it.queue == queue && it.date == today.minusDays(1) }?.intervals.orEmpty()
                .filter { it.end > midnight }.map { it.copy(start = midnight) }
            DayTimeline(today, ua.olex.alerts.model.mergeOutages(carry + row.intervals), now)
        }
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

@Composable
private fun StatusCard(value: AirAlertState?, look: AlertLook, since: String?, checked: String?, stale: Boolean, source: String) {
    val cs = MaterialTheme.colorScheme
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val dark = cs.surface.luminance() < 0.5f
    // Strongest for a whole-oblast alert, softer for part of it, calm in the secondary tone. Out-of-date data is never coloured:
    // a calm colour on an old answer would be trusted.
    val (container, content) = when {
        stale -> cs.surfaceContainerHighest to cs.onSurfaceVariant
        value == AirAlertState.ACTIVE -> if (dark) cs.errorContainer to cs.onErrorContainer else cs.error to cs.onError
        value == AirAlertState.PARTIAL -> if (dark) cs.surfaceContainerHighest to cs.error else cs.errorContainer to cs.onErrorContainer
        value == AirAlertState.NO_ALERT_REPORTED -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
    val paper by animateColorAsState(container, spec, label = "Alert paper")
    val ink by animateColorAsState(content, spec, label = "Alert ink")
    val headline = when {
        stale && value != null && value != AirAlertState.UNKNOWN -> "Last known: " + look.headline.replaceFirstChar { it.lowercase() }
        else -> look.headline
    }
    val detail = look.detail
    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$headline. $detail Khmelnytska oblast" }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(if (stale) Glyph.HISTORY else look.glyph, size = 40.dp, color = ink, filled = true)
                Text("Khmelnytska oblast", style = MaterialTheme.typography.titleMedium)
            }
            Text(headline, style = MaterialTheme.typography.displaySmall)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyLarge)
            if (since != null) Text(since, style = MaterialTheme.typography.titleMedium)
            if (checked != null) Text("Checked $checked", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PowerGroup(state: AppState, onSchedule: () -> Unit) {
    val queue = state.schedule.settings?.queue
    val now = state.schedule.now
    if (queue == null) {
        FamilyGroup("Power", listOf { place -> FamilyRow(place, "Choose your subqueue", "Needed for outage times", leading = { EntryIcon(Glyph.BOLT) }, onClick = onSchedule) })
        return
    }
    val rows = state.schedule.rows
    val power = scheduledPowerAt(rows.toDays(), queue, now)
    val (current, next) = outagesAround(rows, queue, now)
    val where = if (rows.filter { it.queue == queue }.any { it.manual }) "Your manual schedule" else null
    FamilyGroup("Power, subqueue $queue", listOf(
        { place ->
            val (title, line) = when (power) {
                ScheduledPower.PLANNED_OUTAGE -> "Power is off" to listOfNotNull("Planned outage" + (current?.let { " until ${it.end.clock()}" } ?: ""), where).joinToString(". ")
                ScheduledPower.POSSIBLE_OUTAGE -> "Power may be off" to listOfNotNull("A possible outage now", where).joinToString(". ")
                ScheduledPower.NO_SCHEDULED_OUTAGE -> "Power is on" to where.orEmpty()
                ScheduledPower.UNKNOWN -> "Power unknown" to "No schedule for today yet"
            }
            FamilyRow(place, title, line.ifEmpty { null }, leading = { EntryIcon(if (power == ScheduledPower.PLANNED_OUTAGE) Glyph.POWER_SETTINGS_NEW else Glyph.BOLT) }, onClick = onSchedule)
        },
        { place ->
            if (next != null) {
                val wait = Duration.between(now, next.start)
                FamilyRow(place, "Next outage in ${wait.words()}", "${next.start.clock()} to ${next.end.clock()}" + if (next.start.atZone(ua.olex.alerts.model.outageZone).toLocalDate() != now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()) ", tomorrow" else "",
                    leading = { EntryIcon(Glyph.TIMER) }, onClick = onSchedule)
            } else FamilyRow(place, "No outage scheduled", null, leading = { EntryIcon(Glyph.TIMER) }, onClick = onSchedule)
        },
    ))
}
