package ua.olex.family

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * A short message after something happened, shown as a Snackbar above the bottom bar, never as a Toast. [show] may be called from anywhere (an activity,
 * a result callback); the newest message replaces the one on screen. Put one [MessageHost] over the app's pages.
 */
class Messages {
    internal val queue = Channel<String>(Channel.UNLIMITED)
    fun show(text: String) { queue.trySend(text) }
}

@Composable
fun MessageHost(messages: Messages, above: Dp = 0.dp, modifier: Modifier = Modifier) {
    val state = remember { SnackbarHostState() }
    LaunchedEffect(messages) {
        messages.queue.receiveAsFlow().collect { text ->
            state.currentSnackbarData?.dismiss()
            state.showSnackbar(text)
        }
    }
    Box(modifier) {
        SnackbarHost(state, Modifier.align(Alignment.BottomCenter).padding(bottom = above))
    }
}
