package ua.olex.alerts

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.outageZone
import ua.olex.family.*

@Composable
internal fun DailyBriefCard(state: AppState, visible: Boolean, onAsk: () -> Unit, onNano: () -> Unit,
    onPower: () -> Unit, onTomorrow: () -> Unit, onClasses: () -> Unit, engine: NanoEngine = BriefNano) {
    // Fresh air readings must not rebuild the timetable or outage summaries.
    val today = remember(state.schedule, state.timetable) { BriefDay(state) }
    val tomorrow = remember(state.schedule, state.timetable) { BriefDay(state, tomorrow = true) }
    val enabled = state.schedule.settings?.nanoEnabled == true
    val evening = state.schedule.now.atZone(outageZone).hour >= 18
    val options = remember(today, tomorrow, evening) { today.lines(tomorrow, evening) }
    val key = "${today.date}/${today.queue}"
    val pending = state.schedule.current == Load.Loading
    val choices = options.keys.toList()
    val pick = rememberBriefTopic("$key/$evening", focusPrompt(choices, evening), choices,
        engine, enabled, visible, pending)
    val text = today.summary(options[pick] ?: options.values.firstOrNull())
    FamilyBrief(if (evening) "Evening brief" else "Daily brief", text, key, pending, visible, today.source, pick != null, onNano,
        askLabel = "Ask Alerts", onAsk = onAsk, contextLine = today.conflicts.takeIf { today.hasOverlap }) {
        FamilyGroup(null, buildList<@Composable (RowPlace) -> Unit> {
            if (today.changed) add { p -> FamilyRow(p, "What changed", today.changeAnswer, leading = { EntryIcon(Glyph.UPDATE) }, onClick = onPower) }
            if (today.canPlan) add { p -> FamilyRow(p, "Time to charge", today.charge, leading = { EntryIcon(Glyph.BATTERY_CHARGING_FULL) }, onClick = onPower) }
            else add { p -> FamilyRow(p, "Power schedule", "View saved times and sources", leading = { EntryIcon(Glyph.BOLT) }, onClick = onPower) }
            if (!today.inTerm) add { p -> FamilyRow(p, "Timetable", "Review your term or import a new one", leading = { EntryIcon(Glyph.MENU_BOOK) }, onClick = onClasses) }
            add { p -> FamilyRow(p, "Tomorrow", tomorrow.headline + (if (tomorrow.changed) "\n${tomorrow.changeAnswer}" else ""),
                leading = { EntryIcon(Glyph.SUNNY) }, onClick = onTomorrow) }
            add { p -> FamilyRow(p, "Last 7 days", weekInsight(state.schedule), leading = { EntryIcon(Glyph.INSIGHTS) }) }
        })
        Text("Kyiv time · Outage plans apply to your subqueue. Actual power may vary by address.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
}
