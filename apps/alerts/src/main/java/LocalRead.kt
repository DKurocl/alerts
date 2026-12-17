package ua.olex.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import ua.olex.family.EmptyState
import ua.olex.family.Glyph
import ua.olex.family.Load
import ua.olex.family.LoadHost
import ua.olex.family.Messages
import ua.olex.family.PageScaffold
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens

/** A Room or DataStore subscription. Only a successful read may yield an empty collection. */
internal class LocalRead<T>(private val problem: String) {
    var state by mutableStateOf<Load<T>>(Load.Loading)
        private set
    val value get() = (state as? Load.Ready)?.value
    var interrupted by mutableStateOf(false)
        private set
    private val attempts = MutableStateFlow(0)

    fun retryIfNeeded() {
        if (interrupted) attempts.update { it + 1 }
    }

    suspend fun observe(stream: Flow<T>, messages: Messages, notifyFailure: Boolean = false) {
        attempts.collectLatest {
            if (state !is Load.Ready) state = Load.Loading
            stream.flowOn(Dispatchers.Default).catch {
                if (it is kotlinx.coroutines.CancellationException || it !is Exception) throw it
                interrupted = true
                val cached = state is Load.Ready
                if (cached || notifyFailure) messages.show(problem, "Retry", ::retryIfNeeded)
                if (!cached) state = Load.Failed(problem, ::retryIfNeeded)
            }.collect {
                interrupted = false
                state = Load.Ready(it)
            }
        }
    }
}

/** Keep the page bounds stable on a cold start. Restoring a loaded tab skips the placeholder. */
@Composable
internal fun <T> LocalPage(
    read: Load<T>, title: String, label: String, messages: Messages, back: (() -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    if (read is Load.Failed) {
        PageScaffold(title, onBack = back) {
            EmptyState(Glyph.ERROR, "Could not load", read.message, action = "Retry", onAction = read.retry)
        }
        return
    }
    LoadHost(read, messages, Modifier.fillMaxSize(), skeleton = {
        PageScaffold(title, onBack = back) {
            val scheme = MaterialTheme.colorScheme
            Box(Modifier.fillMaxWidth().height(148.dp)
                .background(scheme.surfaceContainerHigh, RoundedCornerShape(UiTokens.outerCorner))
                .semantics {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                })
            repeat(3) {
                Box(Modifier.fillMaxWidth().height(UiTokens.rowMinHeight)
                    .background(Surfaces.card, RoundedCornerShape(UiTokens.rowOuterCorner)))
            }
        }
    }, empty = {
        PageScaffold(title, onBack = back) {
            EmptyState(Glyph.INFO, "Nothing saved yet", "There are no saved records.")
        }
    }, content = content)
}
