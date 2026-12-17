package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.family.BriefAnswer
import ua.olex.family.FamilyAskPage
import ua.olex.family.Glyph
import ua.olex.family.NanoSettingsPage

private val examples = listOf(
    "When can I charge?" to Glyph.BATTERY_CHARGING_FULL,
    "Which classes overlap outages?" to Glyph.MENU_BOOK,
    "What changed?" to Glyph.UPDATE,
    "When is the next outage?" to Glyph.BOLT,
    "Where’s my next class?" to Glyph.SCHEDULE,
    "What’s planned tomorrow?" to Glyph.SUNNY,
    "How was power last week?" to Glyph.INSIGHTS,
)

@Composable
internal fun AskPage(state: AppState, back: () -> Unit, visible: Boolean, engine: NanoEngine = BriefNano) {
    FamilyAskPage(
        title = "Ask Alerts", placeholder = "Ask about your day", examples = examples,
        footer = "English · Kyiv time. Questions stay on this device. Actual power may vary.",
        enabled = state.schedule.settings?.nanoEnabled == true, visible = visible, back = back,
        engine = engine, topics = BriefTopic.entries,
        promptFor = { if (QuestionInput(it).supported) questionPrompt(it) else null },
        unavailable = {
            if (QuestionInput(it).sensitive) "Check Now for the current alert status. This brief can’t assess safety."
            else "Try a question about today’s or tomorrow’s classes, charging or planned outages."
        },
    ) { text, topic ->
        val input = QuestionInput(text)
        val answer = if (topic == null) input.resolve() else BriefQuestion(topic, input.tomorrow)
        answer?.let {
            val source = if (it.topic == BriefTopic.CLASSES) "Saved timetable" else
                state.schedule.settings?.queue?.let { queue -> "Subqueue $queue" } ?: "Kyiv time"
            BriefAnswer(it.heading, it.answer(state), source)
        }
    }
}

@Composable
internal fun NanoPage(enabled: Boolean, actions: AppActions, back: () -> Unit, visible: Boolean, engine: NanoEngine = BriefNano) {
    NanoSettingsPage(enabled, actions.onNano, back, visible, engine,
        purpose = "Gemini can highlight a detail in your brief and help Ask Alerts understand more questions.",
        facts = "Your timetable and power plans supply every time and total.",
        openLink = actions.onOpenUrl)
}
