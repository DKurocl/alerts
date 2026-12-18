package ua.olex.alerts

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import ua.olex.family.ChoicePage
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
    fun parent(current: ScheduleRoute?): ScheduleRoute? =
        if (current == ScheduleRoute.LIST && listFromAddress) ScheduleRoute.QUEUE else null
    val back = { route = parent(route) ?: ScheduleRoute.SCHEDULE }
    ua.olex.family.PageHost(route.takeUnless { it == ScheduleRoute.SCHEDULE }, ::parent,
        { if (it == null) 0 else if (parent(it) == null) 1 else 2 }, back) { shown ->
        when (shown) {
            ScheduleRoute.QUEUE -> QueuePage(queue, actions.address, actions.onQueue, { listFromAddress = true; route = ScheduleRoute.LIST }, back)
            ScheduleRoute.LIST -> ChoicePage(
                title = "Outage subqueue",
                options = QueueId.all.map(QueueId::toString),
                selected = queue?.let { QueueId.all.indexOf(it) } ?: -1,
                onDismiss = back,
                footer = "As shown by Khmelnytskoblenergo for your address.",
                onSelect = { actions.onQueue(QueueId.all[it]) },
            )
            ScheduleRoute.EDIT -> if (queue != null) {
                EditSchedule(date, row, back) { text -> actions.onSaveManual(date, queue, text) }
            }
            ScheduleRoute.STATS -> LocalPage(state.archive, "Statistics", "Reading schedule history", messages, back) {
                PowerStatsPage(state, back)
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
                // Today and tomorrow switch like two views of one page: each side computes its own day, so the leaving one keeps its content.
                val scroll = androidx.compose.runtime.key(day) { rememberScrollState() }
                ua.olex.family.ChoiceContent(day, Modifier.weight(1f).verticalScroll(scroll)) { shown ->
                    val date = today.plusDays(shown.toLong())
                    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
                    val midnight = date.atStartOfDay(outageZone).toInstant()
                    val carryOver = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
                        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
                    if (queue == null) {
                        if (shown == 1 && state.rows.none { it.date == date }) {
                            NoSchedule(state, emptyList(), date, actions.onRefresh)
                        }
                        NoQueue(enabled = state.settings != null, onAddress = { route = ScheduleRoute.QUEUE }, onList = { listFromAddress = false; route = ScheduleRoute.LIST })
                        AllQueues(state, date, null, actions.onQueue)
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
                            PowerHero(date, queue, intervals, state.now, shown == 0, note, scheduleHeading(row.manual, state.source)) { route = ScheduleRoute.QUEUE }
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
                                val allPlanned = upcoming.all { it.kind == OutageKind.PLANNED }
                                FamilyGroup(if (focus != null) "Later today" else if (allPlanned) "Planned outages" else "Outages", upcoming.map { interval -> { p ->
                                    val kind = when {
                                        allPlanned && focus == null -> null
                                        interval.kind == OutageKind.POSSIBLE -> "Possible"
                                        else -> "Planned"
                                    }
                                    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
                                    val span = interval.label(date).replace("-", " to ")
                                    FamilyRow(p, span, kind.takeIf { large },
                                        trailing = if (large || kind == null) null else ({
                                            Text(kind, style = MaterialTheme.typography.labelLarge,
                                                color = if (interval.kind == OutageKind.POSSIBLE) MaterialTheme.colorScheme.onSurfaceVariant
                                                    else MaterialTheme.colorScheme.primary)
                                        }))
                                } })
                            }
                            if (upcoming.isNotEmpty() || focus != null) PowerGap(date, intervals, state.now.takeIf { shown == 0 })
                            if (past.isNotEmpty()) EarlierToday(date, past.map { interval -> { p ->
                                FamilyRow(p, interval.label(date).replace("-", " to "), if (interval.kind == OutageKind.POSSIBLE) "Possible" else "Planned")
                            } })
                        }
                        state.grid?.let { GridCard(it, state.now) { actions.onOpenUrl("https://t.me/Ukrenergo") } }
                        state.gridFailure?.let { GridReadProblem(it) }
                        AllQueues(state, date, queue, null, options = listOfNotNull<@Composable (RowPlace) -> Unit>(
                            { p -> FamilyRow(p, "Enter schedule manually", null, leading = { EntryIcon(Glyph.EDIT) }, onClick = { route = ScheduleRoute.EDIT }) },
                            if (row?.manual == true) { p -> FamilyRow(p, "Use provider schedule", "Forget the times entered by hand", leading = { EntryIcon(Glyph.REFRESH) }, onClick = { actions.onClearManual(date, queue) }) } else null,
                            if (row != null) otherDayRow(state, date, queue, shown == 0) { day = 1 - day } else null,
                        ))
                    }
                }
            }
        }
    }
}

/** No subqueue chosen yet: one card that asks for it, with the two ways to answer, and nothing else on the page asking. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoQueue(enabled: Boolean, onAddress: () -> Unit, onList: () -> Unit) {
    ua.olex.family.HeroCard {
        Text("Choose your subqueue", style = MaterialTheme.typography.headlineSmall)
        ua.olex.family.FamilyButton("Find by address", onAddress, kind = ua.olex.family.ButtonKind.PRIMARY, enabled = enabled)
        ua.olex.family.FamilyButton("Choose from list", onList, enabled = enabled)
    }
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
        action = if (checking) null else "Try again", onAction = onRefresh,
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
    row: QueueSchedule?,
    onBack: () -> Unit,
    onSave: (String) -> String?,
) {
    var input by rememberSaveable(date.toString()) {
        mutableStateOf(row?.takeIf { it.manual }?.editorText().orEmpty())
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    PageScaffold(title = "Manual schedule", onBack = onBack, modifier = Modifier.imePadding()) {
        GroupTitle(date.format(dayFormat))
        OutlinedTextField(input, { input = it; error = null }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
            label = { Text("Outage times") }, minLines = 3, isError = error != null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            supportingText = { Text(error ?: "Example 08:00-10:00; 19:00-22:00. Paste a schedule post or enter No outages.") })
        ua.olex.family.FamilyButton("Save schedule",
            onClick = {
                error = onSave(input)
                if (error == null) onBack()
            },
            enabled = input.isNotBlank(),
            kind = ua.olex.family.ButtonKind.PRIMARY,
        )
    }
}

internal val dayFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
internal val longDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
internal val shortDayFormat = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
internal val updateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
internal val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

internal fun OutageInterval.label(date: LocalDate): String {
    val from = start.atZone(outageZone)
    val to = end.atZone(outageZone)
    val finish = if (to.toLocalDate() > date && to.toLocalTime() == java.time.LocalTime.MIDNIGHT)
        "24:00" else to.format(timeFormat)
    return "${from.format(timeFormat)}-$finish"
}

private fun QueueSchedule.editorText(): String {
    if (intervals.isEmpty()) return "No outages"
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
