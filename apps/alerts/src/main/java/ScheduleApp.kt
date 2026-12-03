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
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.toShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import ua.olex.family.EmptyState
import ua.olex.family.Symbol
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
import ua.olex.family.EntryIcon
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
    val address: AddressLookup = NoAddressLookup,
)

internal enum class ScheduleRoute { SCHEDULE, QUEUE, LIST, EDIT }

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
    val midnight = date.atStartOfDay(outageZone).toInstant()
    val carryOver = state.rows.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }
        ?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
    val back = { route = ScheduleRoute.SCHEDULE }
    when (route) {
        ScheduleRoute.QUEUE -> QueuePage(queue, actions.address, actions.onQueue, { route = ScheduleRoute.LIST }, back)
        ScheduleRoute.LIST -> ChoicePage(
            title = "Outage subqueue",
            options = QueueId.all.map(QueueId::toString),
            selected = queue?.let { QueueId.all.indexOf(it) } ?: -1,
            onDismiss = { route = ScheduleRoute.QUEUE },
            footer = "As shown by Khmelnytskoblenergo for your address.",
            onSelect = { actions.onQueue(QueueId.all[it]); route = ScheduleRoute.SCHEDULE },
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
            ConnectedChoice(listOf("Today", "Tomorrow"), day, { day = it }, Modifier.fillMaxWidth())
            if (queue == null) {
                NoQueue(enabled = state.settings != null, onAddress = { route = ScheduleRoute.QUEUE }, onList = { route = ScheduleRoute.LIST })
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
                    PowerHero(date, queue, windowsOf(state, date, queue), state.now, day == 0, note) { route = ScheduleRoute.QUEUE }
                    DayStats(state, queue, date)
                }
                state.grid?.let { GridCard(it, state.now) { actions.onOpenUrl("https://t.me/Ukrenergo") } }
                AllQueues(state, date, queue, null)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { route = ScheduleRoute.EDIT }) { Text("Enter schedule manually") }
                    if (row?.manual == true) TextButton(onClick = { actions.onClearManual(date, queue) }) { Text("Use provider schedule") }
                }
            }
        }
    }
}

/** No subqueue chosen yet: one card that asks for it, with the two ways to answer, and nothing else on the page asking. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoQueue(enabled: Boolean, onAddress: () -> Unit, onList: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, shape = RoundedCornerShape(40.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(80.dp).background(cs.primary, androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape()), contentAlignment = Alignment.Center) {
                Symbol(Glyph.BOLT, size = 36.dp, color = cs.onPrimary, filled = true)
            }
            Text("Which subqueue is yours?", style = MaterialTheme.typography.headlineMediumEmphasized)
            Text("Then this page tells you when the power goes and comes back.", style = MaterialTheme.typography.bodyLarge, color = cs.onPrimaryContainer.copy(alpha = 0.85f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddress, enabled = enabled, shapes = ButtonDefaults.shapes()) { Text("Find by address") }
                FilledTonalButton(onClick = onList, enabled = enabled, shapes = ButtonDefaults.shapes()) { Text("Choose") }
            }
        }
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
