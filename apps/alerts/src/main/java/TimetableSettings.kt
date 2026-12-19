package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.TextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import ua.olex.family.ConnectedChoice
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.SwitchRow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.olex.alerts.model.TimetableData
import ua.olex.alerts.sources.TimetableImport
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val termDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val termDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

internal fun termRange(first: java.time.LocalDate, last: java.time.LocalDate): String {
    val start = first.format(if (first.year == last.year) termDay else termDate)
    return "$start to ${last.format(termDate)}"
}

/** Everything about the timetable that is not the timetable itself: where it came from, importing a new one, week order, reminders. */
@Composable
internal fun TimetablePage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val timetable = state.timetable
    val today = state.schedule.now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    val imported = settings?.timetableJson != null
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    if (confirmReset && imported) ConfirmChange("Use the built-in timetable?", "Replace",
        "This removes the imported timetable from this phone. You can import it again from the original file.",
        { confirmReset = false }) {
        confirmReset = false
        actions.onResetTimetable()
    }
    PageScaffold("Timetable", onBack) {
        ua.olex.family.HeroCard {
            Text(if (imported) "Imported timetable" else "Built-in timetable", style = MaterialTheme.typography.titleSmall)
            Text(timetable.group.ifEmpty { "Current term" }, style = MaterialTheme.typography.headlineMedium)
            Text(termRange(timetable.termStart, timetable.termEnd), style = MaterialTheme.typography.bodyLarge)
        }
        FamilyGroup("Import a new timetable", buildList<@Composable (RowPlace) -> Unit> {
            add { p -> FamilyRow(p, "From a file", "JSON or the timetable page", leading = { EntryIcon(Glyph.FOLDER_OPEN) }, onClick = actions.onPickTimetable) }
            add { p -> FamilyRow(p, "Paste text", "Timetable JSON or HTML", leading = { EntryIcon(Glyph.EDIT) }, onClick = { go(Overlay.IMPORT_TIMETABLE) }) }
            if (imported) add { p -> FamilyRow(p, "Use the built-in timetable", "Forget the imported one", leading = { EntryIcon(Glyph.REFRESH) }, onClick = { confirmReset = true }) }
        })
        FamilyGroup("University", listOf(
            { p -> FamilyRow(p, "Open university portal", "isu1.khmnu.edu.ua", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.schedule.onOpenUrl("https://isu1.khmnu.edu.ua/isu/") }) },
            { p -> FamilyRow(p, "Moodle", "msn.khmnu.edu.ua", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.schedule.onOpenUrl("https://msn.khmnu.edu.ua/") }) },
        ))
        FamilyGroup("Calendar", listOf(
            { p -> FamilyRow(p, "Export to a calendar", "Every class of the term as an .ics file", leading = { EntryIcon(Glyph.SAVE_ALT) },
                onClick = { actions.schedule.onShareFile("alerts-classes.ics", "text/calendar", ClassCalendar.build(timetable, settings?.weekShift == true, settings?.fridayOffset ?: 0, timetable.group.ifEmpty { "Classes" })) }) },
        ))
        FamilyGroup("Weeks", listOf(
            { p -> SwitchRow(p, "Swap numerator and denominator", "If the faculty changes the order", settings?.weekShift == true, enabled = settings != null, onChange = actions.onWeekShift) },
        ))
        if (timetable.cycles) {
            val friday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))
            val current = timetable.fridayRepeats(friday, settings?.fridayOffset ?: 0)
            if (current != null && timetable.inTerm(friday)) {
                GroupTitle("Friday ${friday.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))} follows")
                val cycle = timetable.data.fridayCycle
                ConnectedChoice(cycle.map { DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) }, cycle.indexOf(current),
                    { picked -> actions.onFridayOffset((settings?.fridayOffset ?: 0) + picked - cycle.indexOf(current)) }, Modifier.fillMaxWidth())
            }
        }
        FamilyGroup("Reminders", listOf(
            { p -> SwitchRow(p, "Class reminders", "10 minutes before", settings?.classReminders != false, enabled = settings != null, onChange = actions.onClassReminders) },
        ))
    }
}

internal const val TIMETABLE_LIMIT = 2_000_000

internal fun reviewTimetable(input: String): Result<TimetableData> = try {
    require(input.length <= TIMETABLE_LIMIT && input.toByteArray().size <= TIMETABLE_LIMIT) { "Use a timetable up to 2 MB." }
    Result.success(TimetableImport.parse(input))
} catch (e: IllegalArgumentException) {
    Result.failure(e)
} catch (_: RuntimeException) {
    Result.failure(IllegalArgumentException("Check the dates and lesson times in the original timetable."))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ImportTimetableSheet(visible: Boolean, file: TimetableData?, actions: AppActions, onBack: () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    ua.olex.family.FamilyEditorSheet(visible || file != null, onBack) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
            TimetableImportContent(file, actions, onBack)
        }
    }
}

@Composable
internal fun TimetableImportContent(file: TimetableData?, actions: AppActions, onBack: () -> Unit) {
    // A pasted web page can exceed Android's saved state transaction limit.
    val draftSaver = remember { androidx.compose.runtime.saveable.Saver<String, String>(
        save = { it.takeIf { text -> text.length <= 32_000 } }, restore = { it }) }
    var input by rememberSaveable(stateSaver = draftSaver) { mutableStateOf("") }
    var oversized by rememberSaveable { mutableStateOf(false) }
    // A rejected short draft and its explanation must survive the same configuration change.
    var validation by rememberSaveable { mutableStateOf<String?>(null) }
    val error = if (oversized && input.isEmpty()) "This draft was too large to restore. Paste it again or choose a file." else validation
    var preview by remember(file) { mutableStateOf(file) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val candidate = preview
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        if (candidate != null) {
            Text("Review timetable", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            FamilyGroup(null, listOf(
                { p -> FamilyRow(p, candidate.group.ifBlank { "Group not specified" },
                    termRange(candidate.termStart, candidate.termEnd)) },
                { p -> FamilyRow(p, if (candidate.lessons.size == 1) "1 timetable entry" else "${candidate.lessons.size} timetable entries",
                    "This replaces the current timetable and updates class reminders.") }
            ))
            ua.olex.family.FamilyButton("Import timetable", {
                actions.onImportTimetable(candidate)
                onBack()
            }, Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.PRIMARY)
            if (file == null) ua.olex.family.FamilyButton("Edit text", { preview = null }, Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.TEXT)
            else ua.olex.family.FamilyButton("Cancel", onBack, Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.TEXT)
        } else {
            Text("Paste a timetable", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            TextField(input, { input = it; oversized = it.length > 32_000; validation = null }, Modifier.fillMaxWidth().heightIn(min = 200.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), colors = editorColors(),
                label = { Text("Timetable JSON or page") }, minLines = 5, maxLines = 10, isError = error != null, readOnly = busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                supportingText = { Text(error ?: "JSON v1 or rozklad.html, up to 2\u00a0MB.") })
            ua.olex.family.FamilyButton(if (busy) "Checking" else "Review timetable", {
                val text = input
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.Default) { reviewTimetable(text) }
                    busy = false
                    result.onSuccess { preview = it }.onFailure { validation = it.message ?: "Check the timetable format." }
                }
            }, Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.PRIMARY, glyph = Glyph.SEARCH,
                busy = busy, enabled = !busy && input.isNotBlank())
            ua.olex.family.FamilyButton("Choose a file instead", actions.onPickTimetable, Modifier.fillMaxWidth(),
                kind = ua.olex.family.ButtonKind.TEXT, enabled = !busy)
        }
    }
}
