package ua.olex.alerts

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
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
