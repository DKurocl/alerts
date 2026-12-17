package ua.olex.alerts

import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import ua.olex.alerts.model.outageZone
import ua.olex.family.*

/**
 * The first entrance is one sweep. The cached value is a topic, never prose or clock times.
 * Rechecks, Back and resuming the app leave the text in place. A new day or queue starts afresh.
 */
@Composable
internal fun DailyBriefCard(state: AppState, visible: Boolean, onAsk: () -> Unit, onNano: () -> Unit,
    onPower: () -> Unit, onTomorrow: () -> Unit, onClasses: () -> Unit, engine: NanoEngine = BriefNano) {
    val today = BriefDay(state)
    val tomorrow = BriefDay(state, tomorrow = true)
    val enabled = state.schedule.settings?.nanoEnabled == true
    val evening = state.schedule.now.atZone(outageZone).hour >= 18
    val options = today.lines(tomorrow, evening)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val still = LocalPowerSave.current || LocalAnimationsDisabled.current
    val key = "${today.date}/${today.queue}"
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable(key) { mutableStateOf(false) }
    val pending = state.schedule.current == Load.Loading
    val choices = options.keys.toList()
    val prompt = focusPrompt(choices, evening)
    var lastRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<BriefTopic?>(null) }
    val request = "$key/$prompt"
    val useModel = enabled && !pending && choices.size > 1 && !LocalPowerSave.current
    LaunchedEffect(key, visible, lifecycle, still) {
        if (visible && shown != key) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (shown != key && !still) delay(SUMMARY_PASS_MS.toLong())
            shown = key
        }
    }
    LaunchedEffect(request, useModel, enabled, visible, lifecycle) {
        if (!enabled) {
            lastRequest = null
            selected = null
        }
        if (visible && useModel && lastRequest != request) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (lastRequest != request) {
                val pick = engine.choose(context, prompt, choices)
                selected = pick?.takeIf { it in options }
                lastRequest = request
            }
        }
    }
    val pick = selected?.takeIf { enabled && lastRequest == request && it in options }
    val text = today.summary(options[pick] ?: options.values.firstOrNull())
    val loading = !expanded && (pending || shown != key && !still)
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val shape = RoundedCornerShape(UiTokens.outerCorner)
    val details = updateTransition(expanded, label = "Daily brief details")
    val paper = if (colors.surface.luminance() > .5f) colors.surfaceContainerLowest else Surfaces.card
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).summaryReflow(details, animate = visible)) {
        Surface(color = paper, shape = shape, modifier = Modifier.fillMaxWidth()) {
            Column {
                Column(Modifier.fillMaxWidth().semantics {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }.clickable(onClickLabel = if (expanded) "Collapse brief" else "Expand brief") {
                    haptics.tick()
                    expanded = !expanded
                    shown = key
                }.padding(start = 20.dp, end = 20.dp, top = 19.dp, bottom = 15.dp),
                    verticalArrangement = Arrangement.spacedBy(if (loading) 10.dp else 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(24.dp)) {
                            Symbol(Glyph.TEXT_SNIPPET, Modifier.align(Alignment.BottomStart), size = 22.dp, filled = true)
                            Surface(Modifier.align(Alignment.TopEnd), color = paper,
                                shape = RoundedCornerShape(50)) {
                                Symbol(Glyph.AUTO_AWESOME, size = 12.dp, filled = true)
                            }
                        }
                        Text("Daily brief", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (!loading) Symbol(if (expanded) Glyph.EXPAND_LESS else Glyph.EXPAND_MORE, size = 24.dp)
                    }
                    if (loading) SummaryLines("Preparing daily brief", animate = visible)
                    else Text(text, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge.copy(
                        letterSpacing = 0.sp))
                }
                details.SummaryDetails(animate = visible) {
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (today.hasOverlap) Text(today.conflicts, style = MaterialTheme.typography.bodyMedium)
                        Text(today.source + if (pick != null) " · Highlight picked by Gemini Nano" else "",
                            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FamilyButton("Ask Alerts", onAsk, glyph = Glyph.SEARCH)
                            FamilyButton("On-device AI", onNano, kind = ButtonKind.TEXT)
                        }
                    }
                }
            }
        }
        details.SummaryDetails(animate = visible) {
            Column(Modifier.padding(top = UiTokens.rowGap), verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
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
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
