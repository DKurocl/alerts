package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import ua.olex.alerts.model.outageZone
import ua.olex.family.*

@Composable
internal fun DailyBriefCard(state: AppState, visible: Boolean, engine: NanoEngine = BriefNano) {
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
    FamilyBrief(if (evening) "Evening brief" else "Daily brief", text, key, pending, visible,
        source = today.source, modelPicked = pick != null)
}
