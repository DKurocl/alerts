package ua.olex.alerts

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.foundation.layout.size
import ua.olex.family.EmptyState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.Load
import ua.olex.family.Messages
import ua.olex.family.ConnectedChoice
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ReminderAccess(val notifications: Boolean = false, val exactAlarms: Boolean = false, val unrestricted: Boolean = true, val liveUpdates: Boolean = true,
    val airChannelEnabled: Boolean = true, val alarmChannelEnabled: Boolean = true)

internal data class ScheduleState(
    val now: Instant,
    val settings: AlertSettings?,
    val current: Load<List<QueueSchedule>>,
    val source: SourceStatus,
    val refreshing: Boolean,
    val access: ReminderAccess,
    /** Every stored schedule (kept for two years), for comparing a day with the ones before and for the statistics. */
    val archive: Load<List<QueueSchedule>> = Load.Loading,
    /** What Ukrenergo says about the grid, for the card on top. */
    val grid: ua.olex.alerts.model.GridStatus? = null,
    val gridFailure: Load.Failed? = null,
) {
    val rows get() = (current as? Load.Ready)?.value.orEmpty()
    val past get() = (archive as? Load.Ready)?.value.orEmpty()
}

internal class ScheduleActions(
    val onRefresh: () -> Unit,
    val onQueue: (QueueId) -> Unit,
    val onSaveManual: (LocalDate, QueueId, String) -> String?,
    val onClearManual: (LocalDate, QueueId) -> Unit,
    val onNotifications: () -> Unit,
    val onExact: () -> Unit,
    val onBackgroundRefresh: (Boolean) -> Unit,
    val onOfficialQueue: () -> Unit,
    /** Draws the card and opens the share sheet. */
    val onShareImage: (ShareCard) -> Unit,
    val onOpenUrl: (String) -> Unit = {},
    /** Saves [text] as a file called [name] and opens the share sheet with it. */
    val onShareFile: (name: String, mime: String, text: String) -> Unit = { _, _, _ -> },
    val address: AddressLookup = NoAddressLookup,
    val onSharePower: (LocalDate) -> Unit = {},
)

internal enum class ScheduleRoute { SCHEDULE, QUEUE, LIST, EDIT, STATS }

@Composable
internal fun ScheduleApp(
    state: ScheduleState,
    actions: ScheduleActions,
    modifier: Modifier = Modifier,
    initialRoute: ScheduleRoute = ScheduleRoute.SCHEDULE,
    dayBrief: ((Boolean) -> BriefDay)? = null,
    initialDay: Int = 0,
    messages: Messages = androidx.compose.runtime.remember { Messages() },
    bottomBar: @Composable () -> Unit = {},
) {
    var route by rememberSaveable(initialRoute) { mutableStateOf(initialRoute) }
    var day by rememberSaveable { mutableIntStateOf(initialDay) }
    val today = state.now.atZone(outageZone).toLocalDate()
    val date = today.plusDays(day.toLong())
    val queue = state.settings?.queue
    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
    var listFromAddress by rememberSaveable { mutableStateOf(false) }
    var queueFromStats by rememberSaveable { mutableStateOf(false) }
    fun openQueue(fromStats: Boolean) {
        queueFromStats = fromStats
        route = ScheduleRoute.QUEUE
    }
    val scheduleKey = "$date/$queue"
    var confirmFor by rememberSaveable(scheduleKey, row?.manual) { mutableStateOf<String?>(null) }
    if (queue != null && row?.manual == true && confirmFor == scheduleKey) {
        ConfirmChange("Use provider schedule?", "Replace",
            "This removes your times for ${date.format(shortDayFormat)}, subqueue $queue. The provider schedule will appear when available.",
            { confirmFor = null }) {
            confirmFor = null
            actions.onClearManual(date, queue)
        }
    }
    fun parent(current: ScheduleRoute?): ScheduleRoute? =
        when {
            current == ScheduleRoute.LIST && listFromAddress -> ScheduleRoute.QUEUE
            current == ScheduleRoute.QUEUE && queueFromStats -> ScheduleRoute.STATS
            else -> null
        }
    fun depth(page: ScheduleRoute?): Int = if (page == null) 0 else 1 + depth(parent(page))
    val back = { route = parent(route) ?: ScheduleRoute.SCHEDULE }
    ua.olex.family.PageHost(route.takeUnless { it == ScheduleRoute.SCHEDULE }, ::parent,
        ::depth, back) { shown ->
        when (shown) {
            ScheduleRoute.QUEUE -> QueuePage(queue, actions.address, actions.onQueue, { listFromAddress = true; route = ScheduleRoute.LIST }, back)
            ScheduleRoute.LIST -> SubqueueList(queue, actions.onQueue, back)
            ScheduleRoute.EDIT -> if (queue != null) {
                EditSchedule(date, queue, row, back) { text -> actions.onSaveManual(date, queue, text) }
            }
            ScheduleRoute.STATS -> LocalPage(state.archive, "Statistics", "Reading schedule history", messages, back) {
                PowerStatsPage(state, onChooseQueue = { openQueue(true) }, onBack = back)
            }
            null, ScheduleRoute.SCHEDULE -> PageScaffold(
                title = "Power", subtitle = date.format(shortDayFormat),
                onBack = null,
                modifier = modifier.swipeSwitch(onNext = if (day == 0) ({ day = 1 }) else null, onPrevious = if (day == 1) ({ day = 0 }) else null),
                bottomBar = bottomBar, scroll = false,
                actions = {
                    HeaderAction(Glyph.SHARE, "Share as a picture", { actions.onSharePower(date) })
                    HeaderAction(Glyph.INSIGHTS, "Power statistics", { route = ScheduleRoute.STATS })
                },
                onRefresh = actions.onRefresh,
                busy = state.refreshing || state.source == SourceStatus.CHECKING,
            ) {
                ConnectedChoice(listOf("Today", "Tomorrow"), day, { day = it }, Modifier.fillMaxWidth())
                SchedulePanel(day, date) { shown ->
                    val date = today.plusDays(shown.toLong())
                    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
                    val midnight = date.atStartOfDay(outageZone).toInstant()
                    val carryOver = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
                        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
                    if (queue == null) {
                        if (shown == 1 && state.rows.none { it.date == date }) {
                            NoSchedule(state, emptyList(), date, actions.onRefresh)
                        }
                        NoQueue(enabled = state.settings != null, onAddress = { openQueue(false) }, onList = { listFromAddress = false; route = ScheduleRoute.LIST })
                        if (state.rows.any { it.date == date }) AllQueues(state, date, null, actions.onQueue)
                    } else {
                        if (row == null) {
                            NoSchedule(state, carryOver, date, actions.onRefresh)
                        } else {
                            val updated = row.fetchedAt.atZone(outageZone).format(updateFormat)
                            val note = when {
                                row.manual -> "Saved $updated"
                                state.source == SourceStatus.UNAVAILABLE -> "Source unavailable, checked $updated"
                                !row.isRecent(state.now) -> "Saved plan · Check for changes"
                                else -> null
                            }
                            val intervals = windowsOf(state, date, queue).sortedBy { it.start }
                            PowerHero(date, queue, intervals, state.now, shown == 0, note, scheduleHeading(row.manual, state.source)) { openQueue(false) }
                            val brief = dayBrief?.invoke(shown == 1)
                            if (brief != null && (brief.changed || brief.afterClass != null)) {
                                FamilyGroup(null, buildList {
                                    if (brief.changed) add { p -> FamilyRow(p, "What changed", brief.changeAnswer) }
                                    brief.afterClass?.let { window -> add { p -> FamilyRow(p, "Time to charge", window) } }
                                })
                            }
                            val focus = if (shown == 0) highlightedOutage(intervals, state.now) else null
                            val (past, upcoming) = intervals.filterNot { it == focus }.partition { it.end <= state.now }
                            if (upcoming.isNotEmpty()) {
                                FamilyGroup(if (focus != null) "Later today" else "Outages", upcoming.map { interval -> { p ->
                                    OutageRow(p, interval, date)
                                } })
                            }
                            if (upcoming.isNotEmpty() || focus != null) PowerGap(date, intervals, state.now.takeIf { shown == 0 })
                            if (past.isNotEmpty()) EarlierToday(date, past.map { interval -> { p ->
                                OutageRow(p, interval, date)
                            } })
                        }
                        state.grid?.let { GridCard(it, state.now) { actions.onOpenUrl("https://t.me/Ukrenergo") } }
                        state.gridFailure?.let { GridReadProblem(it) }
                        FamilyGroup(null, listOfNotNull<@Composable (RowPlace) -> Unit>(
                            { p -> FamilyRow(p, "Enter schedule manually", null, leading = { EntryIcon(Glyph.EDIT) }, onClick = { route = ScheduleRoute.EDIT }) },
                            if (row?.manual == true) { p -> FamilyRow(p, "Use provider schedule", "Forget the times entered by hand", leading = { EntryIcon(Glyph.REFRESH) }, onClick = { confirmFor = "$date/$queue" }) } else null,
                            if (row != null) otherDayRow(state, date, queue, shown == 0) { day = 1 - day } else null,
                        ))
                        if (state.rows.any { it.date == date }) AllQueues(state, date, queue, null)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoQueue(enabled: Boolean, onAddress: () -> Unit, onList: () -> Unit) {
    FamilyGroup("Choose your subqueue", listOf(
        { p -> FamilyRow(p, "Find by address", "Town, street and house number", enabled = enabled,
            leading = { EntryIcon(Glyph.LOCATION_ON) }, trailing = { EntryIcon(Glyph.CHEVRON_RIGHT) }, onClick = onAddress) },
        { p -> FamilyRow(p, "Choose from list", "All 12 subqueues", enabled = enabled,
            leading = { EntryIcon(Glyph.TUNE) }, trailing = { EntryIcon(Glyph.CHEVRON_RIGHT) }, onClick = onList) },
    ))
}

@Composable
private fun NoSchedule(state: ScheduleState, carryOver: List<OutageInterval>, date: LocalDate, onRefresh: () -> Unit) {
    val checking = state.refreshing || state.source == SourceStatus.CHECKING
    val unavailable = state.source == SourceStatus.UNAVAILABLE
    EmptyState(
        glyph = if (unavailable) Glyph.WARNING else Glyph.BOLT,
        title = when { checking -> "Checking"; unavailable -> "Schedule unavailable"; else -> "Not published yet" },
        line = when {
            checking -> "Looking for the schedule of ${date.format(dayFormat)}."
            unavailable -> "Could not reach Khmelnytskoblenergo."
            else -> "No schedule for ${date.format(dayFormat)} yet."
        },
        action = if (checking) null else "Retry", onAction = onRefresh,
    )
    if (carryOver.isNotEmpty()) {
        ua.olex.family.GroupTitle("From the schedule for ${date.minusDays(1).format(shortDayFormat)}")
        DayTimeline(date, carryOver, state.now)
    }
}

/** Each subqueue's outages on [date], with what runs over midnight from the day before; null where nothing is published. */
internal fun queueDay(state: ScheduleState, date: LocalDate): Map<QueueId, List<OutageInterval>?> = queueDay(state.rows, date)

private fun queueDay(rows: List<QueueSchedule>, date: LocalDate): Map<QueueId, List<OutageInterval>?> {
    val midnight = date.atStartOfDay(outageZone).toInstant()
    return QueueId.all.associateWith { queue ->
        val day = rows.firstOrNull { it.date == date && it.queue == queue } ?: return@associateWith null
        val carry = rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
            ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
        mergeOutages(carry + day.intervals)
    }
}

/** Only operator rows enter this export. Local overrides and the selected queue are private. */
internal fun powerCard(published: List<QueueSchedule>, date: LocalDate): ShareCard.Power {
    val records = published.filterNot { it.manual }
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val rows = queueDay(records, date).map { (queue, windows) ->
        val intervals = windows?.mapNotNull {
            val from = maxOf(start, it.start)
            val to = minOf(end, it.end)
            if (from >= to) null else it.copy(start = from, end = to)
        }
        val ranges = intervals?.groupBy { it.kind }?.toSortedMap(compareBy { it != OutageKind.PLANNED })?.entries?.joinToString("\n") { (kind, items) ->
            (if (kind == OutageKind.POSSIBLE) "Possible\n" else "") + items.joinToString("\n") { it.label(date) }
        }
        ShareCard.Power.Row(queue.toString(), ranges?.ifEmpty { "No outages planned" } ?: "Not published")
    }
    val checked = records.filter { it.date == date }.minOfOrNull { it.fetchedAt }?.atZone(outageZone)
        ?.format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))
    return ShareCard.Power(date.format(dayFormat), rows, checked)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditSchedule(
    date: LocalDate,
    queue: QueueId,
    row: QueueSchedule?,
    onBack: () -> Unit,
    onSave: (String) -> String?,
) {
    var noOutages by rememberSaveable(date, queue) {
        mutableStateOf(row?.manual == true && row.intervals.isEmpty())
    }
    var input by rememberSaveable(date, queue) {
        mutableStateOf(row?.takeIf { it.manual && it.intervals.isNotEmpty() }?.editorText().orEmpty())
    }
    var error by rememberSaveable(date, queue) { mutableStateOf<String?>(null) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val page = if (noOutages) 1 else 0
    fun changePage(index: Int) {
        focus.clearFocus()
        noOutages = index == 1
        error = null
    }
    PageScaffold(title = "Manual schedule", onBack = onBack,
        subtitle = "${date.format(shortDayFormat)} · Subqueue $queue",
        modifier = Modifier.imePadding().periodSwipe(page, 1, ::changePage)) {
        ConnectedChoice(listOf("Times", "No outages"), page, ::changePage, Modifier.fillMaxWidth())
        ua.olex.family.ChoiceContent(page) { shown ->
            if (shown == 1) {
                FamilyRow(RowPlace.Alone, "No planned outages", "This applies only to the selected day and subqueue.")
            } else {
                TextField(input, { input = it; error = null }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), colors = editorColors(),
                    label = { Text("Outage times") }, minLines = 3, maxLines = 6, isError = error != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    supportingText = { Text(error ?: "Enter a range like 08:00–10:00 or paste a schedule.") })
            }

            ua.olex.family.FamilyButton("Save schedule",
                onClick = {
                    error = onSave(if (shown == 1) "No outages" else input)
                    if (error == null) { focus.clearFocus(); onBack() }
                },
                modifier = Modifier.fillMaxWidth(), enabled = shown == 1 || input.isNotBlank(),
                kind = ua.olex.family.ButtonKind.PRIMARY,
            )
        }
    }
}

internal val dayFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
internal val longDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
internal val shortDayFormat = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
internal val updateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
internal val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

private fun OutageInterval.endClock(date: LocalDate): String {
    val to = end.atZone(outageZone)
    return if (to.toLocalDate() > date && to.toLocalTime() == java.time.LocalTime.MIDNIGHT)
        "24:00" else to.format(timeFormat)
}

internal fun OutageInterval.label(date: LocalDate): String = "${start.clock()}-${endClock(date)}"

@Composable
private fun OutageRow(place: RowPlace, interval: OutageInterval, date: LocalDate) {
    val start = interval.start.clock()
    val end = interval.endClock(date)
    val kind = if (interval.kind == OutageKind.POSSIBLE) "Possible outage" else "Planned outage"
    val duration = Duration.between(interval.start, interval.end).words()
    if (stackedAgenda()) {
        FamilyRow(place, "$start to $end", "$kind · $duration")
    } else {
        FamilyRow(place, kind, null, leading = { AgendaTime(start, end) },
            trailing = { Text(duration, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) })
    }
}

private fun QueueSchedule.editorText(): String {
    if (intervals.none { it.kind == OutageKind.POSSIBLE }) return intervals.joinToString("; ") { it.label(date) }
    return intervals.groupBy { it.kind }.entries.joinToString("\n") { (kind, windows) ->
        val heading = if (kind == OutageKind.POSSIBLE) "Possible outages" else "Planned outages"
        "$heading:\nSubqueue $queue - " + windows.joinToString("; ") { it.label(date) }
    }
}

@Composable
internal fun GridReadProblem(failure: Load.Failed) {
    FamilyRow(RowPlace.Alone, "Grid updates unavailable", "Tap to retry",
        leading = { EntryIcon(Glyph.REFRESH) }, onClick = failure.retry)
}
