package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ua.olex.family.*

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
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focus = LocalFocusManager.current
    val nano = state.schedule.settings?.nanoEnabled == true
    // Deliberately not saveable. The question never goes to disk, analytics or the activity state.
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }
    val parsed = remember(submitted) { QuestionInput(submitted) }
    val local = parsed.resolve()
    val canAskNano = nano && local == null && parsed.supported
    var route by remember(generation, nano, submitted) { mutableStateOf<BriefTopic?>(null) }
    var pending by remember(generation, nano, submitted) { mutableStateOf(canAskNano) }
    LaunchedEffect(visible, generation, nano, submitted, lifecycle) {
        if (visible && canAskNano && pending) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (pending) {
                    route = engine.choose(context, questionPrompt(submitted), BriefTopic.entries)
                    pending = false
                }
            }
        }
    }
    fun submit(text: String) {
        if (text.isBlank()) return
        focus.clearFocus()
        query = text
        submitted = text
        generation++
    }
    val answer = local ?: route?.let { BriefQuestion(it, parsed.tomorrow) }
    val top = remember { BringIntoViewRequester() }
    LaunchedEffect(generation) {
        if (generation > 0) top.bringIntoView()
    }
    PageScaffold("Ask Alerts", back, modifier = Modifier.imePadding()) {
        PillField(query, { query = it.take(160); submitted = "" }, "Ask about your day", ImeAction.Search,
            modifier = Modifier.bringIntoViewRequester(top), onSearch = { submit(query) })
        if (query.isNotBlank() && (submitted.isEmpty() || pending || canAskNano && answer == null)) {
            FamilyButton(if (pending) "Checking" else if (submitted.isNotEmpty()) "Try again" else "Ask", { submit(query) }, Modifier.fillMaxWidth(),
                kind = ButtonKind.PRIMARY, glyph = Glyph.ARROW_FORWARD, busy = pending)
        }
        if (submitted.isNotEmpty() && !pending) {
            HeroCard(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                if (answer != null) {
                    Text(answer.heading, style = MaterialTheme.typography.titleMedium)
                    Text(answer.answer(state), style = MaterialTheme.typography.bodyLarge)
                    val source = if (answer.topic == BriefTopic.CLASSES) "Saved timetable" else
                        state.schedule.settings?.queue?.let { "Subqueue $it" } ?: "Kyiv time"
                    Text(source + if (route != null) " · Topic picked by Gemini Nano" else "", style = MaterialTheme.typography.labelMedium)
                } else {
                    Text(if (parsed.sensitive) "Check Now for the current alert status. This brief can’t assess safety."
                        else "Try a question about today’s or tomorrow’s classes, charging or planned outages.",
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        FamilyGroup("Try asking", examples.map { (question, glyph) ->
            { place -> FamilyRow(place, question, null, leading = { EntryIcon(glyph) }, onClick = { submit(question) }) }
        })
        Text("English · Kyiv time. Questions stay on this device. Actual power may vary.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun NanoPage(enabled: Boolean, actions: AppActions, back: () -> Unit, visible: Boolean, engine: NanoEngine = BriefNano) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember(enabled) { mutableStateOf(NanoStatus.CHECKING) }
    var retry by remember { mutableIntStateOf(0) }
    var download by remember(enabled) { mutableStateOf(false) }
    LaunchedEffect(enabled, visible, lifecycle, retry) {
        if (visible && enabled) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val requested = download
            download = false
            status = if (requested) NanoStatus.DOWNLOADING else NanoStatus.CHECKING
            status = engine.status(context, requested)
        }
    }
    PageScaffold("On-device AI", back) {
        HeroCard {
            Symbol(Glyph.AUTO_AWESOME, size = 32.dp)
            Text("Gemini Nano", style = MaterialTheme.typography.headlineSmall)
            Text("Gemini can highlight a detail in your brief and help Ask Alerts understand more questions.",
                style = MaterialTheme.typography.bodyLarge)
        }
        FamilyGroup(null, listOf { p ->
            SwitchRow(p, "Use on-device AI", "For ages 18 and up. By turning this on, you confirm you’re 18 or older.",
                enabled, onChange = actions.onNano)
        })
        if (enabled) {
            val message = when (status) {
                NanoStatus.CHECKING -> "Checking this device…"
                NanoStatus.READY -> "Ready on this device"
                NanoStatus.DOWNLOADABLE -> "Download required. Use Wi-Fi to avoid mobile data charges."
                NanoStatus.DOWNLOADING -> "Android is downloading the model. You can leave this page."
                NanoStatus.UNAVAILABLE -> "Unavailable on this device. Android may still be setting up AICore."
                NanoStatus.FAILED -> "Couldn’t reach the model. Try again later."
            }
            Text(message, Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge)
            if (status != NanoStatus.READY && status != NanoStatus.CHECKING) {
                val install = status == NanoStatus.DOWNLOADABLE
                FamilyButton(if (install) "Download model" else "Check again", {
                    download = install
                    retry++
                }, glyph = if (install) Glyph.CLOUD_DOWNLOAD else Glyph.REFRESH)
            }
        }
        FamilyGroup("How it works", listOf(
            { p -> FamilyRow(p, "Privacy",
                "Questions and topic choices are processed on this phone. Google processes usage and performance metrics.") },
            { p -> FamilyRow(p, "How answers are checked",
                "Your timetable and power plans supply every time and total. AI may pick the wrong topic. The brief works without it.") },
            { p -> FamilyRow(p, "Google ML Kit terms", null, trailing = { Symbol(Glyph.OPEN_IN_NEW) },
                onClick = { actions.onOpenUrl("https://developers.google.com/ml-kit/genai-terms") }) },
        ))
    }
}
