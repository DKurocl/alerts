package ua.olex.alerts

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.UkraineMap
import ua.olex.family.PageScaffold
import java.net.URL
import java.time.Instant
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

internal data class ReplayFrame(val first: Long, val last: Long, val oblasts: JSONObject, val districts: JSONObject)
internal data class ReplayDay(val start: Long, val end: Long, val frames: List<ReplayFrame>)

private fun loadReplay(): ReplayDay {
    val connection = URL("https://92.5.67.232/civil/day.json.gz").openConnection() as HttpsURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 12000
    connection.instanceFollowRedirects = false
    try {
        check(connection.responseCode == 200)
        val bytes = GZIPInputStream(connection.inputStream).use { it.readNBytes(16 * 1024 * 1024 + 1) }
        require(bytes.size <= 16 * 1024 * 1024)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("version") == 1)
        val rows = json.getJSONArray("frames")
        val start = json.getLong("start")
        val end = json.getLong("end")
        require(end > start && end - start <= 86_400_000)
        return ReplayDay(start, end, List(rows.length()) { index ->
            val row = rows.getJSONArray(index)
            ReplayFrame(row.getLong(0), row.getLong(1), row.getJSONObject(2), row.getJSONObject(3))
        })
    } finally { connection.disconnect() }
}

private fun ReplayFrame.card(map: UkraineMap): ShareCard.Map {
    val shapes = (map.oblasts + map.raions).map { outline ->
        val district = outline.raion != null
        val entry = oblasts.optJSONArray(outline.uid)
        val useDistrict = district && districts.has(outline.key)
        val oblastState = entry?.optString(0)
        val value = when {
            useDistrict -> districts.getString(outline.key)
            !district || oblastState == "ACTIVE" || oblastState == "NO_ALERT_REPORTED" -> oblastState
            else -> null
        }
        val state = when (value) {
            "RED", "YELLOW", "ACTIVE" -> AirAlertState.ACTIVE
            "PARTIAL" -> AirAlertState.PARTIAL
            "CLEAR", "NO_ALERT_REPORTED" -> AirAlertState.NO_ALERT_REPORTED
            else -> AirAlertState.UNKNOWN
        }
        val level = when (if (useDistrict) value else entry?.optString(1)) {
            "RED" -> AirAlertLevel.RED
            "YELLOW" -> AirAlertLevel.YELLOW
            else -> null
        }
        ShareCard.Map.Shape(outline.xs, outline.ys, state, district, level)
    }
    return ShareCard.Map("Civil alert replay", "Public regional feed · Relay observation", map.width, map.height, shapes)
}

@Composable
internal fun CivilReplay(map: UkraineMap?, onBack: () -> Unit, modifier: Modifier = Modifier, source: () -> ReplayDay = ::loadReplay) {
    var attempt by remember { mutableIntStateOf(0) }
    var day by remember { mutableStateOf<ReplayDay?>(null) }
    var failed by remember { mutableStateOf(false) }
    var position by rememberSaveable { mutableLongStateOf(-1L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        failed = false
        try {
            val result = withContext(Dispatchers.IO) { source() }
            position = if (position < 0) result.frames.lastOrNull()?.last ?: result.end else position.coerceIn(result.start, result.end)
            day = result
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val data = day
    val frame = data?.frames?.lastOrNull { position in it.first..it.last }
    LaunchedEffect(playing, data) {
        if (playing && data != null) {
            while (position < data.end) {
                delay(350)
                position = minOf(position + 60000L, data.end)
            }
            playing = false
        }
    }
    PageScaffold("Map replay", onBack, modifier, scroll = false) {
        if (data == null) {
            Text(if (failed) "Replay unavailable" else "Loading observations")
            if (failed) TextButton(onClick = { attempt++ }) { Text("Retry") }
            return@PageScaffold
        }
        val scheme = MaterialTheme.colorScheme
        val context = LocalContext.current
        val image = produceState<android.graphics.Bitmap?>(null, frame, map, scheme) {
            value = null
            if (frame != null && map != null) value = withContext(Dispatchers.Default) {
                ShareImage.render(frame.card(map), SharePalette.of(scheme, SharePalette.font(context)))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            if (frame == null) Text("No observation at this time")
            else androidx.compose.runtime.key(frame) {
                image.value?.let { Image(it.asImageBitmap(), "Recorded civil alert map", Modifier.fillMaxSize()) }
            }
        }
        Text(Instant.ofEpochMilli(position).dayClock(), style = MaterialTheme.typography.titleMedium)
        Slider(value = ((position - data.start).toDouble() / (data.end - data.start)).toFloat().coerceIn(0f, 1f),
            onValueChange = { playing = false; position = data.start + ((data.end - data.start) * it.toDouble()).toLong() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = {
                if (!playing && position >= (data.frames.lastOrNull()?.last ?: data.end)) position = data.frames.firstOrNull()?.first ?: data.start
                playing = !playing
            }, enabled = data.frames.isNotEmpty()) { Text(if (playing) "Pause" else "Play") }
            TextButton(onClick = onBack) { Text("Now") }
        }
    }
}
