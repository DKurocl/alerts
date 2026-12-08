package ua.olex.alerts

import androidx.compose.foundation.layout.Row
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
    val rows: List<QueueSchedule>,
    val source: SourceStatus,
    val refreshing: Boolean,
    val access: ReminderAccess,
    /** Every stored schedule (kept for two years), for comparing a day with the ones before and for the statistics. */
    val past: List<QueueSchedule> = emptyList(),
    /** What Ukrenergo says about the grid, for the card on top. */
    val grid: ua.olex.alerts.model.GridStatus? = null,
)

internal class ScheduleActions(
    val onRefresh: () -> Unit,
    val onQueue: (QueueId) -> Unit,
    val onSaveManual: (LocalDate, QueueId, String) -> String?,
    val onClearManual: (LocalDate, QueueId) -> Unit,
    val onNotifications: () -> Unit,
    val onExact: () -> Unit,
    val onBackgroundRefresh: (Boolean) -> Unit,
    val onOfficialQueue: () -> Unit,
    /** Draws the card, copies it to the clipboard and opens the share sheet. */
    val onShareImage: (ShareCard) -> Unit,
    val onOpenUrl: (String) -> Unit = {},
    /** Saves [text] as a file called [name] and opens the share sheet with it. */
    val onShareFile: (name: String, mime: String, text: String) -> Unit = { _, _, _ -> },
    val address: AddressLookup = NoAddressLookup,
)

internal enum class ScheduleRoute { SCHEDULE, QUEUE, LIST, EDIT, STATS }

@Composable
internal fun ScheduleApp(
    state: ScheduleState,
    actions: ScheduleActions,
    modifier: Modifier = Modifier,
    initialRoute: ScheduleRoute = ScheduleRoute.SCHEDULE,
    initialDay: Int = 0,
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
            ScheduleRoute.STATS -> PowerStatsPage(state, back)
            null, ScheduleRoute.SCHEDULE -> PageScaffold(
                title = "Power",
                onBack = null,
                modifier = modifier.swipeSwitch(onNext = if (day == 0) ({ day = 1 }) else null, onPrevious = if (day == 1) ({ day = 0 }) else null),
                bottomBar = bottomBar,
                actions = {
                    HeaderAction(Glyph.SHARE, "Share as a picture", { actions.onShareImage(powerCard(state, date)) })
                },
                onRefresh = actions.onRefresh,
                busy = state.refreshing || state.source == SourceStatus.CHECKING,
            ) {
                ConnectedChoice(listOf("Today", "Tomorrow"), day, { day = it }, Modifier.fillMaxWidth())
                // Today and tomorrow switch like two views of one page: each side computes its own day, so the leaving one keeps its content.
                ua.olex.family.ChoiceContent(day) { shown ->
                    val date = today.plusDays(shown.toLong())
                    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
                    val midnight = date.atStartOfDay(outageZone).toInstant()
                    val carryOver = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
                        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
                    if (queue == null) {
                        NoQueue(enabled = state.settings != null, onAddress = { route = ScheduleRoute.QUEUE }, onList = { listFromAddress = false; route = ScheduleRoute.LIST })
                        AllQueues(state, date, null, actions.onQueue)
                    } else {
                        if (row == null) {
                            NoSchedule(state, carryOver, date, actions.onRefresh)
                        } else {
                            val updated = row.fetchedAt.atZone(outageZone).format(updateFormat)
                            val note = when {
                                row.manual -> "Manual schedule, saved $updated"
                                state.source == SourceStatus.UNAVAILABLE -> "Source unavailable, checked $updated"
                                else -> null
                            }
                            PowerHero(date, queue, windowsOf(state, date, queue), state.now, shown == 0, note, scheduleHeading(row.manual, state.source)) { route = ScheduleRoute.QUEUE }
                            val intervals = windowsOf(state, date, queue).sortedBy { it.start }
                            if (intervals.isNotEmpty()) FamilyGroup("Outage intervals", intervals.map { interval -> { p ->
                                FamilyRow(p, interval.label(date), if (interval.kind == OutageKind.POSSIBLE) "Possible outage" else "Planned outage")
                            } })
                            PowerFacts(state, date, queue, shown == 0) { day = 1 - day }
                        }
                        state.grid?.let { GridCard(it, state.now) { actions.onOpenUrl("https://t.me/Ukrenergo") } }
                        AllQueues(state, date, queue, null)
                        // The statistics are the page's second answer: a row that says the headline number, not an unlabelled icon in the header.
                        val month = androidx.compose.runtime.remember(state.past, state.rows, queue, today) { powerStats(state.past + state.rows, queue, today.minusDays(29), today) }
                        FamilyGroup(null, listOfNotNull<@Composable (ua.olex.family.RowPlace) -> Unit>(
                            { p -> FamilyRow(p, "Statistics", month?.let { "Power on ${Math.round(it.powerShare * 100)}% of the last ${it.days.size} days" } ?: "Hours off, records, all subqueues",
                                leading = { EntryIcon(Glyph.INSIGHTS) }, onClick = { route = ScheduleRoute.STATS }) },
                            { p -> FamilyRow(p, "Enter schedule manually", null, leading = { EntryIcon(Glyph.EDIT) }, onClick = { route = ScheduleRoute.EDIT }) },
                            if (row?.manual == true) { p -> FamilyRow(p, "Use provider schedule", "Forget the times entered by hand", leading = { EntryIcon(Glyph.REFRESH) }, onClick = { actions.onClearManual(date, queue) }) } else null,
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
        Text("Use your address or select the subqueue on your electricity bill.")
        ua.olex.family.FamilyButton("Find by address", onAddress, kind = ua.olex.family.ButtonKind.PRIMARY, enabled = enabled)
        ua.olex.family.FamilyButton("Choose", onList, enabled = enabled)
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
            unavailable -> "Khmelnytskoblenergo does not answer. You can enter the times yourself."
            else -> "There is no schedule for ${date.format(dayFormat)} yet. It appears here when it is published."
        },
        action = if (checking) null else "Try again", onAction = onRefresh,
    )
    if (carryOver.isNotEmpty()) DayTimeline(date, carryOver, state.now)
}

/** Each subqueue's outages on [date], with what runs over midnight from the day before; null where nothing is published. */
internal fun queueDay(state: ScheduleState, date: LocalDate): Map<QueueId, List<OutageInterval>?> {
    val midnight = date.atStartOfDay(outageZone).toInstant()
    return QueueId.all.associateWith { queue ->
        val day = state.rows.firstOrNull { it.date == date && it.queue == queue } ?: return@associateWith null
        val carry = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
            ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
        mergeOutages(carry + day.intervals)
    }
}

/** The picture for sharing: all twelve subqueues as bars for [date], the same for everyone, nothing of the sender's own marked. */
internal fun powerCard(state: ScheduleState, date: LocalDate): ShareCard.Power {
    val start = date.atStartOfDay(outageZone).toInstant()
    val span = Duration.between(start, date.plusDays(1).atStartOfDay(outageZone).toInstant()).toMillis().toFloat()
    fun share(at: Instant) = (Duration.between(start, at).toMillis() / span).coerceIn(0f, 1f)
    val days = queueDay(state, date)
    val rows = days.map { (q, windows) ->
        ShareCard.Power.Row(q.toString(), windows.orEmpty().filter { it.kind == OutageKind.PLANNED }.map { share(it.start)..share(it.end) }, published = windows != null)
    }
    val now = state.now.takeIf { it >= start && it < date.plusDays(1).atStartOfDay(outageZone).toInstant() }?.let(::share)
    // The owner's subqueue gets its own answer on top: the planned outages in words.
    val mine = state.settings?.queue
    val summary = mine?.let { q -> days[q]?.filter { it.kind == OutageKind.PLANNED }?.let { w -> if (w.isEmpty()) "No outages planned" else "Off " + w.joinToString(", ") { it.label(date).replace("-", " to ") } } }
    val records = state.rows.filter { it.date == date }
    val selected = records.firstOrNull { it.queue == mine }
    val source = when {
        records.isEmpty() -> "Schedule not published"
        records.any { it.manual } -> "Includes manual schedule"
        else -> "Khmelnytskoblenergo"
    }
    val checked = records.minOfOrNull { it.fetchedAt }?.atZone(outageZone)?.format(
        java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))
    val detail = listOfNotNull(date.format(dayFormat), source, checked?.let { "Data as of $it" }).joinToString(" · ")
    return ShareCard.Power("Khmelnytska power schedule", detail, rows, mine?.toString(),
        if (mine != null && selected == null) "Schedule not published for this subqueue" else summary, now)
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
