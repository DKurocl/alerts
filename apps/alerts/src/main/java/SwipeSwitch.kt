package ua.olex.alerts

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import ua.olex.family.ChoiceContent
import ua.olex.family.rememberHaptics

/**
 * A swipe across the page does what a two-way switch at the top of it does, so the thumb never has to reach up for it: left for the next,
 * right for the previous. Anything inside the page that takes a horizontal drag itself (the day's cells) keeps it, because it gets the touch first.
 */
internal fun Modifier.swipeSwitch(onNext: (() -> Unit)?, onPrevious: (() -> Unit)?): Modifier = composed {
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    val haptics = rememberHaptics()
    val slop = LocalViewConfiguration.current.touchSlop * 12
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    pointerInput(slop, rtl) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                val action = if (total <= -slop) next else if (total >= slop) previous else null
                if (action != null) { haptics.tick(); action() }
            },
            onDragCancel = { total = 0f },
            onHorizontalDrag = { _, delta -> total += if (rtl) -delta else delta },
        )
    }
}

internal fun Modifier.periodSwipe(period: Int, last: Int, choose: (Int) -> Unit): Modifier = swipeSwitch(
    onNext = if (period < last) ({ choose(period + 1) }) else null,
    onPrevious = if (period > 0) ({ choose(period - 1) }) else null,
)

/** Keep the selector in place. Each new period starts at its summary, and only the viewport moves. */
@Composable
internal fun ColumnScope.PeriodResults(period: Int, retainContent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    ChoiceContent(period, Modifier.weight(1f).fillMaxWidth().clipToBounds(), retainContent = retainContent) {
        val scroll = androidx.compose.runtime.key(period) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** Power and Classes keep their selectors in view. Each panel owns its scroll and disclosure state. */
@Composable
internal fun ColumnScope.SchedulePanel(index: Int, scrollKey: Any, content: @Composable ColumnScope.(Int) -> Unit) {
    val panels = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    ChoiceContent(index, Modifier.weight(1f).fillMaxWidth().clipToBounds()) { shown ->
        panels.SaveableStateProvider(shown) {
            val scroll = androidx.compose.runtime.key(scrollKey) { rememberScrollState() }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { content(shown) }
        }
    }
}

/** Long histories expose the same first group and the same next action. Never truncate the archive. */
@Composable
internal fun <T> HistoryRows(title: String, entries: List<T>, row: @Composable (ua.olex.family.RowPlace, T) -> Unit) {
    var limit by rememberSaveable(entries) { mutableIntStateOf(7) }
    ua.olex.family.FamilyGroup(title, entries.take(limit).map { entry -> { place -> row(place, entry) } })
    if (limit < entries.size) {
        ua.olex.family.FamilyButton("Show more · $limit of ${entries.size}", { limit += 14 }, Modifier.fillMaxWidth())
    }
}
