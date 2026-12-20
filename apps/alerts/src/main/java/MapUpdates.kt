package ua.olex.alerts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.MapOutline
import ua.olex.alerts.sources.TelegramChannel
import ua.olex.alerts.sources.TgPost
import ua.olex.family.*
import java.time.Instant

internal data class CivilObservation(val first: Long, val last: Long, val reading: RecordedArea?)

// These are observation intervals. Neither edge is an official start or end time.
internal fun ReplayDay.observations(area: MapOutline): List<CivilObservation> {
    val out = mutableListOf<CivilObservation>()
    var edge = start
    for (frame in frames) {
        require(frame.first <= frame.last)
        if (frame.last < start || frame.first > end) continue
        val first = maxOf(start, frame.first)
        val last = minOf(end, frame.last)
        require(first >= edge)
        if (first - edge > CONTINUOUS_MS) out += CivilObservation(edge, first, null)
        val observed = frame.area(area)
        val value = if (observed.state == AirAlertState.ACTIVE) observed else observed.copy(level = null)
        val prev = out.lastOrNull()
        if (prev?.reading == value) out[out.lastIndex] = prev.copy(last = last)
        else out += CivilObservation(first, last, value)
        edge = last
    }
    if (out.isNotEmpty() && end - edge > CONTINUOUS_MS) out += CivilObservation(edge, end, null)
    return out.asReversed()
}

private const val CHANNEL = "kpszsu"
private val postId = Regex("$CHANNEL/[1-9][0-9]{0,18}")

internal fun publicBulletins(posts: List<TgPost>): List<TgPost> = posts
    .filter { postId.matches(it.id) && it.text.isNotBlank() }
    .sortedByDescending { it.at }
    .distinctBy { it.id }

private fun CivilObservation.caption(): String {
    val a = Instant.ofEpochMilli(first)
    val b = Instant.ofEpochMilli(last)
    return when {
        a == b -> a.dayClock()
        reading == null || a.dayClock() == b.dayClock() -> {
            val date = a.dayClock().substringBeforeLast(",")
            val endDate = b.dayClock().substringBeforeLast(",")
            val next = if (date == endDate) "" else "$endDate, "
            "$date, ${a.reportTime(a)} to $next${b.reportTime(b)}"
        }
        else -> a.dayClock() + " to " + b.checkedAt(a)
    }
}

private fun CivilObservation.description() = when (reading?.state) {
    null -> "Observation gap" to Glyph.HISTORY
    AirAlertState.UNKNOWN -> "Status unavailable" to Glyph.HELP
    AirAlertState.PARTIAL -> "Part of the oblast under alert" to Glyph.WARNING
    AirAlertState.NO_ALERT_REPORTED -> "No alert reported" to Glyph.CHECK_CIRCLE
    AirAlertState.ACTIVE -> when (reading.level) {
        AirAlertLevel.YELLOW -> "Alert · Yellow level"
        AirAlertLevel.RED -> "Alert · Red level"
        null -> "Alert reported"
    } to Glyph.WARNING
}

@Composable
internal fun MapUpdates(
    area: MapOutline?, initialTab: Int, onBack: () -> Unit, onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    history: () -> ReplayDay = ::loadReplay,
    channel: () -> List<TgPost> = { TelegramChannel(CHANNEL).latest() },
) {
    BackHandler(onBack = onBack)
    var tab by rememberSaveable { mutableIntStateOf(initialTab) }
    var rows by remember(area?.key) { mutableStateOf<List<CivilObservation>?>(null) }
    var posts by remember { mutableStateOf<List<TgPost>?>(null) }
    var error by remember(tab, area?.key) { mutableStateOf(false) }
    var busy by remember(tab) { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    val localScroll = rememberLazyListState()
    val channelScroll = rememberLazyListState()
    // Only the active, explicitly opened tab requests anything. Discard both snapshots on exit.
    fun refresh() {
        if (!busy) {
            if (tab == 0) rows = null else posts = null
            request++
        }
    }
    LaunchedEffect(tab, request, if (tab == 0) area?.key else null) {
        error = false
        busy = true
        try {
            if (tab == 0) {
                if (area != null && rows == null) rows = withContext(Dispatchers.IO) { history().observations(area) }
            } else if (posts == null) {
                posts = withContext(Dispatchers.IO) { publicBulletins(channel()) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        } finally {
            busy = false
        }
    }
    PageScaffold("Map updates", onBack, modifier, scroll = false, onRefresh = ::refresh, busy = busy) {
        ConnectedChoice(listOf("Area log", "Air Force"), tab, { tab = it }, Modifier.padding(bottom = 8.dp))
        ChoiceContent(tab, Modifier.weight(1f), gap = 0.dp) { shown ->
            val local = shown == 0
            val observed = rows.orEmpty()
            val messages = posts.orEmpty()
            LazyColumn(state = if (local) localScroll else channelScroll) {
                item {
                    if (local) {
                        val region = oblastNames[area?.uid]
                        val name = area?.raion?.let {
                            listOfNotNull(it.raionShort() + " raion", region).joinToString(" · ")
                        } ?: region
                        GroupTitle(name ?: "Area unavailable")
                        Text("Observed by Alerts relay · Kyiv time", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                    } else {
                        FamilyRow(RowPlace.Alone, "Air Force of Ukraine", "@$CHANNEL · Open channel",
                            trailing = { EntryIcon(Glyph.OPEN_IN_NEW) }) { onOpen("https://t.me/$CHANNEL") }
                        GroupTitle("Public posts · Kyiv time")
                    }
                }
                when {
                    local && area == null -> item { GroupTitle("No area selected") }
                    error && tab == shown -> item {
                        FamilyRow(RowPlace.Alone, if (local) "Area log unavailable" else "Channel unavailable",
                            "Retry", leading = { EntryIcon(Glyph.REFRESH) }, onClick = ::refresh)
                    }
                    local && rows == null || !local && posts == null -> item { GroupTitle("Loading…") }
                    local && observed.isEmpty() -> item { GroupTitle("No observations recorded") }
                    local -> itemsIndexed(observed) { index, row ->
                        val (label, glyph) = row.description()
                        FamilyRow(RowPlace(index == 0, index == observed.lastIndex), label, row.caption(),
                            leading = { EntryIcon(glyph) })
                    }
                    messages.isEmpty() -> item { GroupTitle("No text posts in the preview") }
                    else -> itemsIndexed(messages, key = { _, post -> post.id }) { index, post ->
                        FamilyRow(RowPlace(index == 0, index == messages.lastIndex), post.at.dayClock(), post.text,
                            trailing = { EntryIcon(Glyph.OPEN_IN_NEW) }) { onOpen("https://t.me/${post.id}") }
                    }
                }
            }
        }
    }
}
