package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val termDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Everything about the timetable that is not the timetable itself: where it came from, importing a new one, week order, reminders. */
@Composable
internal fun TimetablePage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val timetable = state.timetable
    val today = state.schedule.now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    val imported = settings?.timetableJson != null
    PageScaffold("Timetable", onBack) {
        FamilyGroup("Current", listOf(
            { p -> FamilyRow(p, timetable.group.ifEmpty { "Timetable" },
                "${timetable.termStart.format(termDate)} to ${timetable.termEnd.format(termDate)}. " + if (imported) "Imported" else "Built in") },
        ))
        FamilyGroup("Import a new timetable", buildList<@Composable (RowPlace) -> Unit> {
            add { p -> FamilyRow(p, "From a file", "JSON or the timetable page", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = actions.onPickTimetable) }
            add { p -> FamilyRow(p, "Paste text", null, leading = { EntryIcon(Glyph.EDIT) }, onClick = { go(Overlay.IMPORT_TIMETABLE) }) }
            if (imported) add { p -> FamilyRow(p, "Use the built-in timetable", "Forget the imported one", leading = { EntryIcon(Glyph.REFRESH) }, onClick = actions.onResetTimetable) }
        })
        FamilyGroup("University", listOf(
            { p -> FamilyRow(p, "Timetable site", "isu1.khmnu.edu.ua", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.schedule.onOpenUrl("https://isu1.khmnu.edu.ua/isu/") }) },
            { p -> FamilyRow(p, "Student portal", "msn.khmnu.edu.ua", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.schedule.onOpenUrl("https://msn.khmnu.edu.ua/") }) },
        ))
        FamilyGroup("Calendar", listOf(
            { p -> FamilyRow(p, "Export to a calendar", "Every class of the term as an .ics file",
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ImportTimetableSheet(visible: Boolean, actions: AppActions, onBack: () -> Unit) {
    ua.olex.family.FamilyEditorSheet(visible, onBack) {
        var input by rememberSaveable { mutableStateOf("") }
        var error by rememberSaveable { mutableStateOf<String?>(null) }
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            Text("Paste a timetable", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)

            OutlinedTextField(input, { input = it; error = null }, Modifier.fillMaxWidth().heightIn(min = 200.dp),
                label = { Text("Timetable JSON or page") }, minLines = 8, isError = error != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                supportingText = { Text(error ?: "Format: docs/TIMETABLE.md") })
            ua.olex.family.FamilyButton("Import", {
                error = actions.onImportTimetable(input)
                if (error == null) onBack()
            }, kind = ua.olex.family.ButtonKind.PRIMARY, enabled = input.isNotBlank())
            ua.olex.family.FamilyButton("Choose a file instead", actions.onPickTimetable)
        }
    }
}
