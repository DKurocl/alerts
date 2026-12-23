package ua.olex.alerts

import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import ua.olex.family.Load
import ua.olex.family.FamilyRow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import ua.olex.alerts.model.outageZone
import ua.olex.family.FamilyButton
import ua.olex.family.HeroCard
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
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.Symbol
import java.time.Duration
import java.time.Instant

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
        status == SourceStatus.UNAVAILABLE && age != null -> "Source unavailable."
        status == SourceStatus.UNAVAILABLE -> "Source unavailable. Pull down to retry."
        stale && age != null -> "Last update ${age.words()} ago"
        else -> null
    }
}

/** Refresh the visible civil status on either tab. The repository coalesces resume and background calls. */
@Composable
internal fun RefreshCivilAlerts(refresh: () -> Unit) = RefreshOnScreen(true) { refresh() }

/**
 * Calls [refresh] every [every] milliseconds while [active] and the app is on the screen. An effect alone does not stop with the screen: Compose
 * pauses drawing in the background, not coroutines, and [active] can no longer change there either.
 */
@Composable
internal fun RefreshOnScreen(active: Boolean, every: Long = 30_000, refresh: suspend () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val current by androidx.compose.runtime.rememberUpdatedState(refresh)
    LaunchedEffect(lifecycle, active, every) {
        if (active) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                current()
                kotlinx.coroutines.delay(every)
            }
        }
    }
}

@Composable
internal fun NowScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onSettings: () -> Unit, onSchedule: () -> Unit, onClasses: () -> Unit, modifier: Modifier = Modifier, onMap: () -> Unit, onManageToken: () -> Unit, onAsk: () -> Unit, visible: Boolean) {
    val settings = state.schedule.settings
    val now = state.schedule.now
    RefreshCivilAlerts(actions.onRefreshAir)
    // During a home alert the page also reads the relay's targets, for the home channel's word that no targets remain near home.
    val homeAlert = state.air?.home(settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION) == AirAlertState.ACTIVE && !state.hasCachedAir
    RefreshOnScreen(homeAlert && visible, refresh = actions.onRefreshThreats)
    val largeText = LocalDensity.current.fontScale > 1.3f
    val small = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width < 380 * LocalDensity.current.density
    val date = now.atZone(outageZone).toLocalDate()
    val raion = settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val live = state.air?.home(raion)
    val stale = state.hasCachedAir
    val known = !stale && live != null && live != AirAlertState.UNKNOWN
    val local = state.air
    val uncertainDistrict = local?.hasUnspecifiedRaion(HOME_OBLAST) == true
    val look = look(live)
    val current = when {
        uncertainDistrict -> "Alert in the oblast"
        live == AirAlertState.ACTIVE -> "Air alert"
        live == AirAlertState.PARTIAL -> "Alert in another raion"
        else -> look.headline
    }
    val checking = state.airStatus == SourceStatus.CHECKING
    val status = when {
        known -> current
        checking && local == null -> "Checking alerts"
        else -> "Current status unknown"
    }
    val tone = state.homeTone(live)
    val cs = MaterialTheme.colorScheme
    val ink = tone?.ink ?: cs.onSecondaryContainer
    val symbol = if (stale) Glyph.HISTORY else if (checking && local == null) Glyph.UPDATE else look.glyph
    PageScaffold("Now", onBack = null, modifier = modifier, bottomBar = bottomBar,
        subtitle = date.format(shortDayFormat),
        actions = {
            HeaderAction(Glyph.AUTO_AWESOME, "Ask Alerts", onAsk)
            HeaderAction(Glyph.SETTINGS, "Settings", onSettings)
        },
        onRefresh = { actions.onRefreshAir(); actions.schedule.onRefresh() },
        busy = state.schedule.refreshing || checking) {
        // The live text and its safety colour must change on the same frame.
        val surface = tone?.paper ?: cs.secondaryContainer
        val calm = known && live == AirAlertState.NO_ALERT_REPORTED
        if (calm) {
            HomeStatus(status, "${raion.raionShort()} raion · Checked ${local.checkedAt.checkedAt(now)}",
                symbol, surface, ink, tone?.accent ?: ink, onMap)
        } else key(surface) {
            HeroCard(modifier = Modifier.clip(RoundedCornerShape(ua.olex.family.UiTokens.outerCorner)).openHomeMap(onMap),
                container = surface) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!small || !largeText) Symbol(symbol, size = 24.dp, color = tone?.accent ?: ink)
                    Text("${raion.raionShort()} raion", Modifier.weight(1f), style = if (small && largeText) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium, color = ink)
                    Symbol(Glyph.CHEVRON_RIGHT, color = ink)
                }
                Text(status, modifier = Modifier.semantics {
                    // Polite: TalkBack reads a change of status that happens while the screen is open, without cutting off what it is reading.
                    liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                    if (known && live == AirAlertState.ACTIVE) local.levelOf("$HOME_OBLAST/$raion")?.let { stateDescription = levelWord(it) }
                }, style = if (largeText) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, color = ink)
                if (known) {
                    val area = when {
                        uncertainDistrict -> "District unknown"
                        live == AirAlertState.PARTIAL -> local.homeRaions().joinToString(", ") { it.raionShort() }.takeIf { it.isNotBlank() }
                        local.states[HOME_OBLAST] == AirAlertState.ACTIVE -> "Whole oblast"
                        else -> null
                    }
                    val detail = listOfNotNull(area, sinceText(state, live)).joinToString(" · ")
                    if (detail.isNotEmpty()) TimingSummary(detail, ink)
                    causeText(state, live)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink) }
                    if (live == AirAlertState.ACTIVE) {
                        state.reports.homeSky(now, local.activeRaions?.get("$HOME_OBLAST/$raion"))?.let { sky ->
                            Text(sky.short, style = MaterialTheme.typography.titleSmall, color = ink)
                            Text(sky.detail, style = MaterialTheme.typography.bodyMedium, color = ink)
                        }
                    }
                } else if (stale && live != null && live != AirAlertState.UNKNOWN) {
                    Text("Last known · $current · ${local.checkedAt.checkedAt(now)}", style = MaterialTheme.typography.bodyLarge, color = ink)
                }
                if (known) {
                    Text("Checked " + local.checkedAt.checkedAt(now), style = MaterialTheme.typography.bodyMedium, color = ink)
                }
                if (!known) {
                    airProblem(state.airStatus, local, now, settings?.mode)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink) }
                    when (state.airStatus) {
                        SourceStatus.UNAUTHORIZED -> FamilyButton("Check token", onManageToken, glyph = Glyph.SETTINGS)
                        SourceStatus.CHECKING, SourceStatus.RATE_LIMITED -> Unit
                        else -> FamilyButton("Retry", actions.onRefreshAir, glyph = Glyph.REFRESH)
                    }
                }
            }
        }
        val events = androidx.compose.runtime.remember(now, settings, state.timetable, state.schedule.current, state.schedule.source) {
            dayEvents(state)
        }
        val stacked = stackedAgenda()
        // All currently running events, or all those starting together, share first place.
        val focus = foregroundEvents(events, now)
        // Keep the live agenda visible above the optional brief during an alert, a failed
        // reading or an ongoing event. Stable keys preserve the brief when priorities change.
        val briefFirst = calm && !stacked && focus.none { it.start <= now }
        for (brief in listOf(briefFirst, !briefFirst)) key(brief) {
            if (brief) {
                if (settings?.showBrief != false) {
                    DailyBriefCard(state, visible)
                }
            } else if (focus.isNotEmpty()) {
                val first = focus.first()
                val title = if (first.start <= now) "In progress" else "Up next in ${Duration.between(now, first.start).compactClock()}"
                EventGroup(title, focus, stacked, onClasses, onSchedule, prominent = true)
            }
        }
        val later = events.drop(focus.size)
        if (later.isNotEmpty()) EventGroup("Later today", later, stacked, onClasses, onSchedule)
        val queue = settings?.queue
        val schedule = state.schedule
        val published = queue != null && schedule.rows.any { it.queue == queue && it.date == date }
        if (events.none { it.power } || !published) {
            val headline = when {
                settings == null -> "Checking schedule"
                queue == null -> "Choose your subqueue"
                schedule.current == Load.Loading -> "Reading saved schedules"
                schedule.current is Load.Failed -> "Saved schedule unavailable"
                !published && (schedule.refreshing || schedule.source == SourceStatus.CHECKING) -> "Checking schedule"
                !published && schedule.source == SourceStatus.UNAVAILABLE -> "Schedule unavailable"
                // The day is published but this subqueue's row could not be read: unknown, never "no outages".
                !published && schedule.rows.any { it.date == date } -> "Schedule unavailable"
                !published -> "No schedule for today yet"
                else -> "No more outages listed today"
            }
            val caption = if (queue == null) "Power schedule" else "Subqueue $queue · View schedule"
            FamilyRow(ua.olex.family.RowPlace.Alone, headline, caption, leading = { EntryIcon(Glyph.BOLT) }, onClick = onSchedule)
        }
        if (events.none { !it.power } && settings != null) {
            state.timetable.upcoming(now, settings.weekShift, settings.fridayOffset)?.let { slot ->
                FamilyRow(ua.olex.family.RowPlace.Alone, classWhen(slot, now), slot.lesson.displaySubject,
                    leading = { EntryIcon(Glyph.MENU_BOOK) }, onClick = onClasses)
            }
        }
        schedule.gridFailure?.let { GridReadProblem(it) }
        schedule.grid?.let { gridLine(it, now) }?.let { line ->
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

// Regional history does not establish a start or a continuous all-clear for a district.
internal fun sinceText(state: AppState, value: AirAlertState?): String? {
    if (value != AirAlertState.ACTIVE || state.hasCachedAir) return null
    val since = state.raionSince() ?: return null
    val now = state.schedule.now
    if (since > now || since > (state.air?.checkedAt ?: return null)) return null
    return "Since ${since.checkedAt(now)} · ${Duration.between(since, now).words()}"
}

internal data class DayEvent(
    val start: Instant, val end: Instant, val title: String, val detail: String, val power: Boolean,
)

/** Every row has exactly one destination. Overlaps describe a saved subqueue, never a classroom. */
internal fun dayEvents(state: AppState): List<DayEvent> {
    val schedule = state.schedule
    val settings = schedule.settings ?: return emptyList()
    val now = schedule.now
    val date = now.atZone(outageZone).toLocalDate()
    val lessons = state.timetable.slots(date, settings.weekShift, settings.fridayOffset).filter { it.end > now }
    val events = lessons.map { slot ->
        val lesson = slot.lesson
        val room = lesson.room.takeIf { it.isNotBlank() }?.let { "Room $it" } ?: "Room not announced"
        DayEvent(slot.start, slot.end, "${lesson.kind.label} · $room", lesson.displaySubject, false)
    }.toMutableList()
    settings.queue?.let { queue ->
        val start = date.atStartOfDay(outageZone).toInstant()
        val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
        val relevant = schedule.rows.filter { it.queue == queue && it.date in date.minusDays(1)..date }
        val listed = mergeOutages(relevant.flatMap { it.intervals })
        for (interval in listed.filter { it.end > now && it.start < end }) {
            val possible = interval.kind == OutageKind.POSSIBLE
            val overlaps = lessons.count { it.start < interval.end && it.end > interval.start }
            val overlap = when (overlaps) {
                0 -> null
                1 -> "Overlaps one class"
                else -> "Overlaps $overlaps classes"
            }
            val manual = relevant.any { row -> row.manual && row.intervals.any { it.kind == interval.kind && it.start < interval.end && it.end > interval.start } }
            val source = scheduleHeading(manual, schedule.source)
            val note = listOfNotNull("Subqueue $queue", source, overlap).joinToString(" · ")
            events.add(DayEvent(maxOf(start, interval.start), interval.end, if (possible) "Possible outage" else "Planned outage", note, true))
        }
    }
    return events.sortedWith(compareBy<DayEvent> { it.start > now }.thenBy { it.start }.thenBy { it.power })
}

/** The input is in agenda order, with ended items already removed. */
internal fun foregroundEvents(events: List<DayEvent>, now: Instant): List<DayEvent> {
    val first = events.firstOrNull() ?: return emptyList()
    return events.takeWhile { it.start <= maxOf(now, first.start) }
}

@Composable
private fun EventGroup(
    title: String, events: List<DayEvent>, stacked: Boolean, onClasses: () -> Unit, onSchedule: () -> Unit,
    prominent: Boolean = false,
) {
    FamilyGroup(title, events.map { event -> { place ->
        val from = event.start.clock()
        val tomorrow = event.end.atZone(outageZone).toLocalDate() > event.start.atZone(outageZone).toLocalDate()
        val end = event.end.clock()
        val inline = stacked || tomorrow
        val times = "$from to $end" + if (tomorrow) " tomorrow" else ""
        val title = if (stacked) event.title.replace("Room ", "Room\u00a0") else event.title
        FamilyRow(place, if (inline) times else title, if (inline) "$title\n${event.detail}" else event.detail,
            leading = if (inline) null else ({
                AgendaTime(from, end, prominent)
            }),
            trailing = if (inline || !prominent) null else ({ EntryIcon(Glyph.CHEVRON_RIGHT) }),
            onClick = if (event.power) onSchedule else onClasses)
    } })
}
