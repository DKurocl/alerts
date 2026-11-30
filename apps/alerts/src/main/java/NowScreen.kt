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
        status == SourceStatus.UNAVAILABLE && age != null -> "alerts.in.ua is unreachable. Last known ${age.words()} ago, so this may be out of date."
        status == SourceStatus.UNAVAILABLE -> "alerts.in.ua is unreachable and nothing is stored yet."
        stale && age != null -> "Last checked ${age.words()} ago. Open the app or switch to Live monitoring for fresher answers."
        else -> null
    }
}

@Composable
internal fun NowScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, onSchedule: () -> Unit, modifier: Modifier = Modifier) {
    val settings = state.schedule.settings
    val now = state.schedule.now
    LaunchedEffect(Unit) { actions.onRefreshAir() }
    PageScaffold("Alerts", onBack = null, modifier = modifier, bottomBar = bottomBar,
        actions = {
            HeaderAction(Glyph.REFRESH, "Refresh", { actions.onRefreshAir(); actions.schedule.onRefresh() })
            HeaderAction(Glyph.SETTINGS, "Settings", onSettings)
        }) {
        val value = state.air?.states?.get(HOME_OBLAST)
        val hasAnswer = state.air != null
        StatusCard(value.takeIf { hasAnswer }, since = sinceText(state, value), checked = state.air?.checkedAt?.checkedAt(now), noToken = settings?.hasToken == false)
        airProblem(state.airStatus, state.air, now, settings?.mode)?.let { problem ->
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Source problem", problem, leading = { EntryIcon(Glyph.WARNING) }) })
        }
        if (settings?.hasToken == false) {
            FamilyGroup(null, listOf { place -> FamilyRow(place, "Add your alerts.in.ua token", "Alerts needs the free token to read alerts. Tap to add it.", leading = { EntryIcon(Glyph.VPN_KEY) }, onClick = onSettings) })
        }
        PowerGroup(state, onSchedule)
    }
}

private fun sinceText(state: AppState, value: AirAlertState?): String? {
    val periods = state.history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST } ?: return null
    val active = value == AirAlertState.ACTIVE || value == AirAlertState.PARTIAL
    val since = ua.olex.alerts.model.stateSince(periods, active) ?: return null
    val length = Duration.between(since, state.schedule.now).words()
    return if (active) "For $length, since ${since.clock()}" else "Quiet for $length"
}

@Composable
private fun StatusCard(value: AirAlertState?, since: String?, checked: String?, noToken: Boolean) {
    val cs = MaterialTheme.colorScheme
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val (container, content) = when (value) {
        AirAlertState.ACTIVE -> cs.errorContainer to cs.onErrorContainer
        AirAlertState.PARTIAL -> cs.tertiaryContainer to cs.onTertiaryContainer
        AirAlertState.NO_ALERT_REPORTED -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
    val paper by animateColorAsState(container, spec, label = "Alert paper")
    val ink by animateColorAsState(content, spec, label = "Alert ink")
    val look = look(if (noToken) null else value)
    val headline = if (noToken) "Alerts are off" else look.headline
    val detail = if (noToken) "Add a token to see alerts" else look.detail
    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$headline. $detail. Khmelnytska oblast" }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(if (noToken) Glyph.LOCK else look.glyph, size = 40.dp, color = ink, filled = true)
                Text("Khmelnytska oblast", style = MaterialTheme.typography.titleMedium)
            }
            Text(headline, style = MaterialTheme.typography.displaySmall)
            Text(detail, style = MaterialTheme.typography.bodyLarge)
            if (since != null) Text(since, style = MaterialTheme.typography.titleMedium)
            if (checked != null) Text("alerts.in.ua, checked $checked", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PowerGroup(state: AppState, onSchedule: () -> Unit) {
    val queue = state.schedule.settings?.queue
    val now = state.schedule.now
    if (queue == null) {
        FamilyGroup("Power", listOf { place -> FamilyRow(place, "Choose your subqueue", "Outage times need your Khmelnytskoblenergo subqueue", leading = { EntryIcon(Glyph.BOLT) }, onClick = onSchedule) })
        return
    }
    val rows = state.schedule.rows
    val power = scheduledPowerAt(rows.toDays(), queue, now)
    val (current, next) = outagesAround(rows, queue, now)
    val source = rows.filter { it.queue == queue }.maxByOrNull { it.fetchedAt }
    val where = source?.let { (if (it.manual) "Your manual schedule" else "Khmelnytskoblenergo") + ", ${it.fetchedAt.checkedAt(now)}" }
    FamilyGroup("Power, subqueue $queue", listOf(
        { place ->
            val (title, line) = when (power) {
                ScheduledPower.PLANNED_OUTAGE -> "Power is off" to listOfNotNull("Planned outage" + (current?.let { " until ${it.end.clock()}" } ?: ""), where).joinToString(". ")
                ScheduledPower.POSSIBLE_OUTAGE -> "Power may be off" to listOfNotNull("A possible outage is scheduled now", where).joinToString(". ")
                ScheduledPower.NO_SCHEDULED_OUTAGE -> "Power is on" to listOfNotNull("No outage scheduled now", where).joinToString(". ")
                ScheduledPower.UNKNOWN -> "Power unknown" to "No schedule for today yet. Tap to open the schedule."
            }
            FamilyRow(place, title, line, leading = { EntryIcon(if (power == ScheduledPower.PLANNED_OUTAGE) Glyph.POWER_SETTINGS_NEW else Glyph.BOLT) }, onClick = onSchedule)
        },
        { place ->
            if (next != null) {
                val wait = Duration.between(now, next.start)
                FamilyRow(place, "Next outage in ${wait.words()}", "${next.start.clock()} to ${next.end.clock()}" + if (next.start.atZone(ua.olex.alerts.model.outageZone).toLocalDate() != now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()) ", tomorrow" else "",
                    leading = { EntryIcon(Glyph.TIMER) }, onClick = onSchedule)
            } else FamilyRow(place, "No outage scheduled", "Nothing planned in the schedules Alerts has", leading = { EntryIcon(Glyph.TIMER) }, onClick = onSchedule)
        },
    ))
}
