package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.ChoicePage
import ua.olex.family.ConnectedChoice
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.Surfaces
import ua.olex.family.SwitchRow
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ReminderAccess(val notifications: Boolean = false, val exactAlarms: Boolean = false, val unrestricted: Boolean = true)

internal data class ScheduleState(
    val now: Instant,
    val settings: AlertSettings?,
    val rows: List<QueueSchedule>,
    val source: SourceStatus,
    val refreshing: Boolean,
    val access: ReminderAccess,
    /** Every stored schedule of the last 30 days, for comparing a day with the ones before. */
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
)

internal enum class ScheduleRoute { SCHEDULE, QUEUE, EDIT }

@Composable
internal fun ScheduleApp(
    state: ScheduleState,
    actions: ScheduleActions,
    modifier: Modifier = Modifier,
    initialRoute: ScheduleRoute = ScheduleRoute.SCHEDULE,
    bottomBar: @Composable () -> Unit = {},
) {
    var route by rememberSaveable(initialRoute) { mutableStateOf(initialRoute) }
    var day by rememberSaveable { mutableIntStateOf(0) }
    val today = state.now.atZone(outageZone).toLocalDate()
    val date = today.plusDays(day.toLong())
    val queue = state.settings?.queue
    val row = state.rows.firstOrNull { it.date == date && it.queue == queue }
    val midnight = date.atStartOfDay(outageZone).toInstant()
    val carryOver = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
    val back = { route = ScheduleRoute.SCHEDULE }
    when (route) {
        ScheduleRoute.QUEUE -> ChoicePage(
            title = "Outage subqueue",
            options = QueueId.all.map(QueueId::toString),
            selected = queue?.let { QueueId.all.indexOf(it) } ?: -1,
            onDismiss = back,
            footer = "Match the subqueue shown by Khmelnytskoblenergo for your address.",
            onSelect = { actions.onQueue(QueueId.all[it]) },
        )
        ScheduleRoute.EDIT -> if (queue != null) {
            EditSchedule(date, row, back) { text -> actions.onSaveManual(date, queue, text) }
        }
        ScheduleRoute.SCHEDULE -> PageScaffold(
            title = "Power",
            onBack = null,
            modifier = modifier,
            bottomBar = bottomBar,
            actions = {
                HeaderAction(Glyph.SHARE, "Share as a picture", { actions.onShareImage(powerCard(state, date, queue)) })
                HeaderAction(Glyph.REFRESH, "Refresh schedule", actions.onRefresh)
            },
        ) {
            FamilyRow(RowPlace.Alone, "Outage subqueue", queue?.toString() ?: "Choose your subqueue",
                enabled = state.settings != null, onClick = { route = ScheduleRoute.QUEUE })
            ConnectedChoice(listOf("Today", "Tomorrow"), day, { day = it }, Modifier.fillMaxWidth())
            if (queue == null) {
                AllQueues(state, date, null, actions.onQueue)
                FamilyRow(RowPlace.Alone, "Find your subqueue", "Khmelnytskoblenergo address lookup",
                    onClick = actions.onOfficialQueue)
            } else {
                state.grid?.let { GridCard(it, state.now) { actions.onOpenUrl("https://t.me/Ukrenergo") } }
                ScheduleForDay(state, date, row, carryOver)
                if (row != null) PowerNumbers(state, queue, date)
                FamilyGroup(null, buildList {
                    add { place -> FamilyRow(place, "Enter schedule manually", "Paste a post or enter time ranges",
                        onClick = { route = ScheduleRoute.EDIT }) }
                    if (row?.manual == true) add { place ->
                        FamilyRow(place, "Use provider schedule", "Remove the manual schedule for this day",
                            onClick = { actions.onClearManual(date, queue) })
                    }
                })
                AllQueues(state, date, queue, actions.onQueue)
            }
        }
    }
}

@Composable
private fun ScheduleForDay(state: ScheduleState, date: LocalDate, row: QueueSchedule?, carryOver: List<OutageInterval>) {
    GroupTitle(date.format(dayFormat))
    if (row == null) {
        val message = when {
            state.refreshing || state.source == SourceStatus.CHECKING -> "Checking for a published schedule."
            state.source == SourceStatus.UNAVAILABLE -> "Khmelnytskoblenergo is unavailable. You can enter the schedule manually."
            else -> "Khmelnytskoblenergo has not published a schedule for this day."
        }
        FamilyRow(RowPlace.Alone, "Schedule unavailable", message)
        if (carryOver.isNotEmpty()) OutageWindows(date, carryOver, state.now)
        return
    }

    val updated = row.fetchedAt.atZone(outageZone).format(updateFormat)
    val title = if (row.manual) "Manual schedule" else "Khmelnytskoblenergo"
    val summary = when {
        row.manual -> "Saved $updated"
        state.refreshing -> "Refreshing. Last checked $updated"
        state.source == SourceStatus.UNAVAILABLE -> "Source unavailable. Last checked $updated"
        else -> "Last checked $updated"
    }
    FamilyRow(RowPlace.Alone, title, summary)
    val windows = mergeOutages(carryOver + row.intervals)
    if (windows.isEmpty()) {
        FamilyRow(RowPlace.Alone, "No outages scheduled", if (row.manual) "From your manual schedule" else null)
    } else {
        OutageWindows(date, windows, state.now)
    }
}

@Composable
private fun OutageWindows(date: LocalDate, windows: List<OutageInterval>, now: Instant) {
    DayTimeline(date, windows, now)
    FamilyGroup("Outage windows", windows.map { interval ->
        { place ->
            val label = if (interval.kind == OutageKind.PLANNED) "Planned outage" else "Possible outage"
            FamilyRow(place, interval.label(date), label)
        }
    })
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

/** The picture for sharing: all twelve subqueues as bars for [date], the owner's one marked and spelled out in times. */
internal fun powerCard(state: ScheduleState, date: LocalDate, queue: QueueId?): ShareCard.Power {
    val start = date.atStartOfDay(outageZone).toInstant()
    val span = Duration.between(start, date.plusDays(1).atStartOfDay(outageZone).toInstant()).toMillis().toFloat()
    fun share(at: Instant) = (Duration.between(start, at).toMillis() / span).coerceIn(0f, 1f)
    val days = queueDay(state, date)
    val rows = days.map { (q, windows) ->
        ShareCard.Power.Row(q.toString(), windows.orEmpty().filter { it.kind == OutageKind.PLANNED }.map { share(it.start)..share(it.end) }, q == queue)
    }
    val mine = queue?.let { days[it] }
    val windows = when {
        queue == null -> null
        mine == null -> "Subqueue $queue: not published yet"
        mine.isEmpty() -> "Subqueue $queue: no outages"
        else -> "Subqueue $queue: " + mine.joinToString(", ") { it.label(date) + if (it.kind == OutageKind.POSSIBLE) " (possible)" else "" }
    }
    val published = state.rows.filter { it.date == date && !it.manual }.maxOfOrNull { it.fetchedAt }
    val now = state.now.takeIf { it >= start && it < date.plusDays(1).atStartOfDay(outageZone).toInstant() }?.let(::share)
    return ShareCard.Power("Power outages", date.format(dayFormat), rows, windows, now,
        "Khmelnytskoblenergo" + (published?.let { ", checked " + it.atZone(outageZone).format(updateFormat) } ?: "") + ". Via Alerts")
}

/** Every subqueue of [date] as one bar each, so the whole oblast's day reads at a glance; tap a row to make it yours. */
@Composable
private fun AllQueues(state: ScheduleState, date: LocalDate, selected: QueueId?, onPick: (QueueId) -> Unit) {
    val byQueue = queueDay(state, date)
    if (byQueue.values.all { it == null }) {
        if (selected == null) ScheduleForDay(state, date, null, emptyList())
        return
    }
    GroupTitle(if (selected == null) "All subqueues, ${date.format(dayFormat)}" else "All subqueues")
    val cs = MaterialTheme.colorScheme
    Surface(color = Surfaces.card, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            byQueue.forEach { (queue, windows) ->
                val mine = queue == selected
                val words = when {
                    windows == null -> "not published"
                    windows.isEmpty() -> "no outages"
                    else -> windows.joinToString(", ") { it.label(date) }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(onClickLabel = "Use subqueue $queue") { onPick(queue) }
                        .background(if (mine) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .padding(horizontal = 16.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "Subqueue $queue: $words" + if (mine) ", yours" else "" },
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(queue.toString(), style = MaterialTheme.typography.titleSmall,
                        color = if (mine) cs.onSecondaryContainer else cs.onSurface, modifier = Modifier.width(28.dp))
                    DayBar(date, windows.orEmpty(), state.now, Modifier.weight(1f).height(10.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
private fun DayBar(date: LocalDate, intervals: List<OutageInterval>, now: Instant?, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val planned = MaterialTheme.colorScheme.primary
    val possible = MaterialTheme.colorScheme.tertiary
    val marker = MaterialTheme.colorScheme.onSurface
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val millis = Duration.between(start, end).toMillis().toFloat()
    Canvas(modifier.clip(RoundedCornerShape(50))) {
        drawRect(track)
        listOf(OutageKind.POSSIBLE, OutageKind.PLANNED).forEach { kind ->
            intervals.filter { it.kind == kind }.forEach { interval ->
                val left = (Duration.between(start, interval.start).toMillis() / millis).coerceIn(0f, 1f)
                val right = (Duration.between(start, interval.end).toMillis() / millis).coerceIn(0f, 1f)
                if (right > left) drawRect(if (kind == OutageKind.PLANNED) planned else possible,
                    Offset(size.width * left, 0f), Size(size.width * (right - left), size.height))
            }
        }
        // Where we are in the day: a 3 dp mark in the ink colour, over the bars.
        if (now != null && now >= start && now < end) {
            val x = size.width * (Duration.between(start, now).toMillis() / millis)
            drawRect(marker, Offset(x - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
        }
    }
}

@Composable
internal fun DayTimeline(date: LocalDate, intervals: List<OutageInterval>, now: Instant? = null) {
    Surface(color = Surfaces.card, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DayBar(date, intervals, now, Modifier.fillMaxWidth().height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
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
        Button(
            onClick = {
                error = onSave(input)
                if (error == null) onBack()
            },
            enabled = input.isNotBlank(),
            shapes = ButtonDefaults.shapes(),
        ) { Text("Save schedule") }
    }
}

internal val dayFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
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
