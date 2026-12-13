package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.MapOutline
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import java.net.URL
import java.time.Instant
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

internal data class ReplayFrame(val first: Long, val last: Long, val oblasts: JSONObject, val districts: JSONObject)
internal data class ReplayDay(val start: Long, val end: Long, val frames: List<ReplayFrame>)

/** One target in the relay's record of the day (relay/Targets.kt, targets-day.json.gz). [heading] in degrees, null when none was known. */
internal class ReplayTarget(val type: ua.olex.alerts.model.ThreatType, val lat: Double, val lon: Double, val count: Int, val confidence: String, val heading: Int?, val place: String)

/** The relay's targets, one picture a minute; a picture counts until two minutes after it was taken. */
internal class ReplayTargets(val frames: List<Pair<Long, List<ReplayTarget>>>) {
    fun at(time: Long): List<ReplayTarget> = frames.lastOrNull { it.first <= time }?.takeIf { time - it.first <= 120_000L }?.second.orEmpty()
}

private fun loadReplayTargets(): ReplayTargets {
    val connection = URL("https://92.5.67.232/civil/targets-day.json.gz").openConnection() as HttpsURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 12000
    connection.instanceFollowRedirects = false
    try {
        check(connection.responseCode == 200)
        val bytes = GZIPInputStream(connection.inputStream).use { it.readNBytes(8 * 1024 * 1024 + 1) }
        require(bytes.size <= 8 * 1024 * 1024)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("version") == 1)
        val rows = json.getJSONArray("frames")
        return ReplayTargets(List(rows.length()) { index ->
            val row = rows.getJSONArray(index)
            val list = row.getJSONArray(1)
            row.getLong(0) to (0 until list.length()).mapNotNull { k ->
                val t = list.getJSONArray(k)
                val type = runCatching { ua.olex.alerts.model.ThreatType.valueOf(t.getString(0)) }.getOrNull() ?: return@mapNotNull null
                ReplayTarget(type, t.getDouble(1), t.getDouble(2), t.getInt(3), t.getString(4), t.getInt(5).takeIf { it >= 0 }, t.optString(6))
            }
        })
    } finally { connection.disconnect() }
}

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

/** An area's state in one observation: the district's own value where the feed gives one, else its oblast's. */
private class Area(val state: AirAlertState, val level: AirAlertLevel?)

private fun ReplayFrame.area(outline: MapOutline): Area {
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
    return Area(state, level)
}

/** Whether an oblast was under alert (all or part of it) in this observation. */
private fun ReplayFrame.underAlert(uid: String): Boolean = oblasts.optJSONArray(uid)?.optString(0).let { it == "ACTIVE" || it == "PARTIAL" }

/** The observation at [at]: the last one seen before it, if it was still being seen up to two minutes earlier (the relay reads every 10 to 40 s). */
internal fun ReplayDay.frameAt(at: Long): ReplayFrame? {
    var low = 0; var high = frames.size - 1; var found = -1
    while (low <= high) { val mid = (low + high) ushr 1; if (frames[mid].first <= at) { found = mid; low = mid + 1 } else high = mid - 1 }
    val frame = frames.getOrNull(found) ?: return null
    return frame.takeIf { at - it.last <= 120_000L }
}

/** An oblast under alert in the observation, as the list under the replay map says it. */
private class ReplayLine(val uid: String, val title: String, val summary: String, val level: AirAlertLevel?)

private fun ReplayDay.lines(frame: ReplayFrame, map: ua.olex.alerts.model.UkraineMap): List<ReplayLine> {
    val index = frames.indexOf(frame)
    return oblastNames.keys.filter { frame.underAlert(it) }.map { uid ->
        val whole = frame.oblasts.optJSONArray(uid)?.optString(0) == "ACTIVE"
        val names = map.raionNames(uid)
        val inAlert = names.map { frame.districts.optString("$uid/$it") }.filter { it == "RED" || it == "YELLOW" || it == "ACTIVE" }
        val level = when {
            "RED" in inAlert -> AirAlertLevel.RED
            "YELLOW" in inAlert -> AirAlertLevel.YELLOW
            frame.oblasts.optJSONArray(uid)?.optString(1) == "YELLOW" -> AirAlertLevel.YELLOW
            frame.oblasts.optJSONArray(uid)?.optString(1) == "RED" -> AirAlertLevel.RED
            else -> null
        }
        // The alert began at the first of the observations in a row that had it, when that is inside the recorded day.
        var first = index
        while (first > 0 && frames[first - 1].underAlert(uid) && frames[first].first - frames[first - 1].last <= 120_000L) first--
        val since = if (first > 0) "since " + Instant.ofEpochMilli(frames[first].first).clock() else null
        val extent = if (whole || names.isEmpty()) "whole oblast" else "${inAlert.size} of ${names.size} raions"
        val levelName = when (level) { AirAlertLevel.RED -> "Red level"; AirAlertLevel.YELLOW -> "Yellow level"; null -> null }
        ReplayLine(uid, oblastNames[uid] ?: uid, listOfNotNull(levelName, extent, since).joinToString(" · "), level)
    }.sortedBy { it.title }
}

/**
 * The day the relay recorded, on the same map as the live one: drawn straight from the outlines at every step of the slider, so dragging it
 * shows each observation at once. Under the map, which oblasts were under alert then; the slider and the buttons stay at the bottom.
 */
@Composable
internal fun CivilReplay(geometry: MapGeometry?, onBack: () -> Unit, modifier: Modifier = Modifier, source: () -> ReplayDay = ::loadReplay,
    targetSource: () -> ReplayTargets = ::loadReplayTargets) {
    var attempt by remember { mutableIntStateOf(0) }
    var day by remember { mutableStateOf<ReplayDay?>(null) }
    // The targets are a bonus: without them (an older relay, a restart) the replay is the alert map alone.
    var targets by remember { mutableStateOf<ReplayTargets?>(null) }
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
        targets = try { withContext(Dispatchers.IO) { targetSource() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val data = day
    val frame = data?.frameAt(position)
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
        if (data == null || geometry == null) {
            Text(if (failed) "Replay unavailable" else "Loading observations")
            if (failed) TextButton(onClick = { attempt++ }) { Text("Retry") }
            return@PageScaffold
        }
        val map = geometry.map
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        val raionAreas = remember(frame, map) { frame?.let { f -> map.raions.map { f.area(it) } } }
        val oblastAreas = remember(frame, map) { frame?.let { f -> map.oblasts.map { f.area(it) } } }
        val lines = remember(frame, data, map) { frame?.let { data.lines(it, map) }.orEmpty() }
        val shownTargets = remember(targets, position / 60_000) { targets?.at(position).orEmpty() }
        val described = if (frame == null) "No observation" else if (lines.isEmpty()) "No oblast under alert" else "Alerts in " + lines.joinToString(", ") { it.title }
        Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().aspectRatio(map.width.toFloat() / map.height)) {
            Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).semantics { contentDescription = "Recorded civil alert map. $described" }) {
                val total = minOf(size.width * 0.94f / map.width, size.height * 0.94f / map.height)
                val o = Offset((size.width - map.width * total) / 2, (size.height - map.height * total) / 2)
                fun fill(area: Area?): Color = when (area?.state) {
                    AirAlertState.ACTIVE -> colours.alertFill(area.level)
                    AirAlertState.PARTIAL -> colours.alertFill(area.level).over(colours.land, 0.55f)
                    AirAlertState.NO_ALERT_REPORTED -> colours.land
                    else -> colours.unknown
                }
                fun edge(area: Area): Color = if (area.level == AirAlertLevel.YELLOW) colours.yellowEdge else colours.alertEdge
                withTransform({ translate(o.x, o.y); scale(total, total, Offset.Zero) }) {
                    map.oblasts.forEachIndexed { i, ob -> drawPath(geometry.oblastPaths[i], if (geometry.hasRaions(ob.uid)) colours.land else fill(oblastAreas?.get(i))) }
                    val line = Stroke(width = 0.7.dp.toPx() / total, join = StrokeJoin.Round)
                    map.raions.indices.forEach { i ->
                        val area = raionAreas?.get(i)
                        if (area?.state != AirAlertState.ACTIVE) {
                            drawPath(geometry.raionPaths[i], fill(area))
                            drawPath(geometry.raionPaths[i], colours.raionLine.copy(alpha = colours.raionLine.alpha * 0.3f), style = line)
                        }
                    }
                    // As on the live map: every alert area outlined wide in its edge, then filled over, so it reads as one shape.
                    val wide = Stroke(width = 2.8.dp.toPx() / total, join = StrokeJoin.Round)
                    val active = map.raions.indices.filter { raionAreas?.get(it)?.state == AirAlertState.ACTIVE }
                    val whole = map.oblasts.indices.filter { !geometry.hasRaions(map.oblasts[it].uid) && oblastAreas?.get(it)?.state == AirAlertState.ACTIVE }
                    active.forEach { drawPath(geometry.raionPaths[it], edge(raionAreas!![it]).copy(alpha = 0.8f), style = wide) }
                    whole.forEach { drawPath(geometry.oblastPaths[it], edge(oblastAreas!![it]).copy(alpha = 0.8f), style = wide) }
                    active.forEach { drawPath(geometry.raionPaths[it], fill(raionAreas!![it])) }
                    whole.forEach { drawPath(geometry.oblastPaths[it], fill(oblastAreas!![it])) }
                    val border = Stroke(width = 1.05.dp.toPx() / total, join = StrokeJoin.Round)
                    map.oblasts.indices.forEach { drawPath(geometry.oblastPaths[it], colours.oblastLine.copy(alpha = 0.75f), style = border) }
                }
                for (t in shownTargets) {
                    val (x, y) = map.project(t.lon, t.lat)
                    val alpha = if (t.confidence == "LOW") 0.55f else 1f
                    drawThreat(t.type, Offset(x * total + o.x, y * total + o.y), 9.dp.toPx(), t.heading?.toFloat(), colours.ink.copy(alpha = alpha), colours.halo.copy(alpha = alpha))
                }
            }
        }
        // The list takes the room between the map and the controls, so the slider never moves as the oblasts change.
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (shownTargets.isNotEmpty()) {
                item(key = "targets") { ua.olex.family.GroupTitle("Archived reports") }
                itemsIndexed(shownTargets, key = { i, _ -> "t$i" }) { i, t ->
                    ua.olex.family.FamilyRow(RowPlace(i == 0, i == shownTargets.lastIndex),
                        t.type.label + (if (t.count > 1) " ×${t.count}" else "") + " near " + ua.olex.alerts.model.Translit.latin(t.place),
                        when (t.confidence) { "HIGH" -> "High"; "MEDIUM" -> "Medium"; else -> "Low" } + " confidence",
                        leading = { ThreatGlyph(t.type, 24.dp, t.heading?.toFloat()) })
                }
            }
            item(key = "title") { ua.olex.family.GroupTitle("Under alert") }
            when {
                frame == null -> item(key = "none") { ua.olex.family.FamilyRow(RowPlace.Alone, "No observation at this time", "The relay recorded nothing here") }
                lines.isEmpty() -> item(key = "calm") { ua.olex.family.FamilyRow(RowPlace.Alone, "No air alerts", "No oblast reported one") }
                else -> itemsIndexed(lines, key = { _, it -> it.uid }) { i, it ->
                    ua.olex.family.FamilyRow(RowPlace(i == 0, i == lines.lastIndex), it.title, it.summary,
                        leading = { LevelDot(colours.alertFill(it.level), if (it.level == AirAlertLevel.YELLOW) colours.yellowEdge else colours.alertEdge) })
                }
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
