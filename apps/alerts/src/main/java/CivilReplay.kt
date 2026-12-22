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
import ua.olex.alerts.model.ThreatType
import java.net.URL
import java.time.Instant
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

internal data class ReplayFrame(val first: Long, val last: Long, val oblasts: JSONObject, val districts: JSONObject)
internal data class ReplayDay(val start: Long, val end: Long, val frames: List<ReplayFrame>)

/** Keep the category for the row icon. The archive cannot verify positions. */
internal data class ReplayReport(val type: ThreatType, val place: String, val direction: ReportDirection, val rowId: Int = 0, val neptun: Boolean = false) {
    val title = "${type.label} · $place"
}

internal class ReplayReports(frames: List<Pair<Long, List<ReplayReport>>>) {
    private val ordered = frames.sortedBy { it.first }
    fun at(time: Long): List<ReplayReport> {
        val match = ordered.binarySearchBy(time) { it.first }
        val frame = ordered.getOrNull(if (match >= 0) match else -match - 2) ?: return emptyList()
        return if (time - frame.first in 0L..120_000L) frame.second else emptyList()
    }
}

internal fun replayReports(json: JSONObject): ReplayReports {
    val version = json.getInt("version")
    require(version == 1 || (version == 2 && json.optString("provider") == "NEPTUN"))
    val rows = json.getJSONArray("frames")
    return ReplayReports(List(rows.length()) { index ->
        val row = rows.getJSONArray(index)
        val list = row.getJSONArray(1)
        row.getLong(0) to (0 until list.length()).mapNotNull { k ->
            val entry = list.optJSONArray(k) ?: return@mapNotNull null
            val type = ThreatType.entries.find { it.name == entry.optString(0) }
                ?: return@mapNotNull null
            // Version 2 rows are NEPTUN's own publications; a fused row (version 1) marks a target NEPTUN also reported, for the credit only.
            val credit = entry.optString(9) == "NEPTUN"
            val neptun = version == 2 && credit
            if ((!neptun && (type == ThreatType.AIRCRAFT || entry.optString(4) !in setOf("MEDIUM", "HIGH"))) ||
                entry.isNull(6) || entry.optBoolean(8, false)) return@mapNotNull null
            val place = ua.olex.alerts.model.Translit.latin(entry.optString(6)).trim()
            if (place.isEmpty()) return@mapNotNull null
            val lon = entry.optDouble(2).takeIf { it in -180.0..180.0 }
            val lat = entry.optDouble(1).takeIf { it in -90.0..90.0 }
            // A name alone cannot identify a locality. Keep ambiguous mentions separate.
            val missing = lon == null || lat == null
            val scope = entry.optString(7, "")
            val toward = scope == "toward"
            val role = if (toward) ua.olex.alerts.model.PointRole.TO else ua.olex.alerts.model.PointRole.AT
            val key = ReportKey(type, role, place.lowercase(), if (missing || neptun) "row:$k" else scope, lon, lat)
            val label = when (scope) {
                "toward" -> "Toward $place"
                "region" -> "Area: $place"
                "advisory" -> "Advisory · $place"
                else -> place
            }
            key to ReplayReport(type, label, ReportDirection.from(entry.optDouble(5, -1.0)), k, credit)
        }.groupBy({ it.first }, { it.second }).values.map { group ->
            group.first().copy(direction = ReportDirection.ofGroup(group.map { it.direction }))
        }
    })
}

private fun loadReplayReports(): ReplayReports {
    val connection = URL("https://92.5.67.232/civil/targets-day.json.gz").openConnection() as HttpsURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 12000
    connection.instanceFollowRedirects = false
    try {
        check(connection.responseCode == 200)
        val bytes = GZIPInputStream(connection.inputStream).use { it.readNBytes(8 * 1024 * 1024 + 1) }
        require(bytes.size <= 8 * 1024 * 1024)
        return replayReports(JSONObject(bytes.toString(Charsets.UTF_8)))
    } finally { connection.disconnect() }
}

internal fun loadReplay(): ReplayDay {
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
internal data class RecordedArea(val state: AirAlertState, val level: AirAlertLevel?)

internal fun ReplayFrame.area(outline: MapOutline): RecordedArea {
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
    return RecordedArea(state, level)
}

/** Whether an oblast was under alert (all or part of it) in this observation. */
private fun ReplayFrame.underAlert(uid: String): Boolean = oblasts.optJSONArray(uid)?.optString(0).let { it == "ACTIVE" || it == "PARTIAL" }

// Match PublicMapHistory's continuity limit. An outage of the collector is unknown for the entire gap.
internal const val CONTINUOUS_MS = 30_000L

internal fun ReplayFrame.complete(): Boolean = oblastNames.keys.all { uid ->
    when (oblasts.optJSONArray(uid)?.optString(0)) {
        "ACTIVE", "PARTIAL", "NO_ALERT_REPORTED" -> true
        else -> false
    }
}

internal fun ReplayDay.frameAt(at: Long): ReplayFrame? {
    if (at !in start..end) return null
    var low = 0; var high = frames.size - 1; var found = -1
    while (low <= high) { val mid = (low + high) ushr 1; if (frames[mid].first <= at) { found = mid; low = mid + 1 } else high = mid - 1 }
    val frame = frames.getOrNull(found) ?: return null
    if (at <= frame.last) return frame
    val next = frames.getOrNull(found + 1) ?: return null
    return frame.takeIf { next.first - it.last <= CONTINUOUS_MS }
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
        while (first > 0 && frames[first - 1].underAlert(uid) && frames[first].first - frames[first - 1].last <= CONTINUOUS_MS) first--
        val knownStart = first > 0 && frames[first].first - frames[first - 1].last <= CONTINUOUS_MS &&
            frames[first - 1].oblasts.optJSONArray(uid)?.optString(0) == "NO_ALERT_REPORTED"
        val since = if (knownStart) "since " + Instant.ofEpochMilli(frames[first].first).clock() else null
        val extent = when {
            whole -> "Whole oblast"
            names.isEmpty() || inAlert.isEmpty() -> "Part of the oblast"
            else -> "${inAlert.size} of ${names.size} raions"
        }
        ReplayLine(uid, oblastNames[uid] ?: uid, listOfNotNull(extent, since).joinToString(" · "), level)
    }.sortedBy { it.title }
}

/**
 * The day the relay recorded, on the same map as the live one: drawn straight from the outlines at every step of the slider, so dragging it
 * shows each observation at once. Under the map, which oblasts were under alert then; the slider and the buttons stay at the bottom.
 */
@Composable
internal fun CivilReplay(geometry: MapGeometry?, onBack: () -> Unit, modifier: Modifier = Modifier, source: () -> ReplayDay = ::loadReplay,
    showReports: Boolean, reportSource: () -> ReplayReports = ::loadReplayReports, onOpenSource: (String) -> Unit = {}) {
    var attempt by remember { mutableIntStateOf(0) }
    var day by remember { mutableStateOf<ReplayDay?>(null) }
    var archive by remember { mutableStateOf<ReplayReports?>(null) }
    var reportsFailed by remember { mutableStateOf(false) }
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
    LaunchedEffect(day, showReports) {
        archive = null
        reportsFailed = false
        if (day != null && showReports) {
            try {
                archive = withContext(Dispatchers.IO) { reportSource() }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { reportsFailed = true }
        }
    }
    val data = day
    val frame = data?.frameAt(position)
    val lastObserved = data?.frames?.lastOrNull()?.last ?: data?.end ?: 0L
    LaunchedEffect(playing, data) {
        if (playing && data != null) {
            while (position < lastObserved) {
                delay(350)
                position = minOf(position + 60000L, lastObserved)
            }
            playing = false
        }
    }
    PageScaffold("Map replay", onBack, modifier, scroll = false,
        subtitle = if (data != null && position > 0) Instant.ofEpochMilli(position).dayClock() else null) {
        if (data == null || geometry == null) {
            Text(if (failed) "Replay unavailable" else "Loading observations")
            if (failed) ua.olex.family.FamilyButton("Retry", { attempt++ })
            return@PageScaffold
        }
        val map = geometry.map
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        val raionAreas = remember(frame, map) { frame?.let { f -> map.raions.map { f.area(it) } } }
        val oblastAreas = remember(frame, map) { frame?.let { f -> map.oblasts.map { f.area(it) } } }
        val lines = remember(frame, data, map) { frame?.let { data.lines(it, map) }.orEmpty() }
        val reports = remember(archive, position, frame, showReports) {
            if (showReports && frame != null) archive?.at(position).orEmpty() else emptyList()
        }
        val incomplete = frame != null && !frame.complete()
        val described = when {
            frame == null -> "No observation"
            lines.isEmpty() && incomplete -> "Incomplete alert data"
            lines.isEmpty() -> "No alerts reported"
            else -> (if (incomplete) "Incomplete alert data. " else "") + "Alerts in " + lines.joinToString(", ") { it.title }
        }
        // Keep playback controls reachable on short screens and when the system font is enlarged.
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(ua.olex.family.UiTokens.rowGap)) {
            item(key = "map") {
                Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().aspectRatio(map.width.toFloat() / map.height)) {
                    Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).semantics { contentDescription = "Recorded civil alert map. $described" }) {
                        val total = minOf(size.width * 0.94f / map.width, size.height * 0.94f / map.height)
                        val o = Offset((size.width - map.width * total) / 2, (size.height - map.height * total) / 2)
                        fun fill(area: RecordedArea?): Color = when (area?.state) {
                            AirAlertState.ACTIVE -> colours.alertFill(area.level)
                            AirAlertState.PARTIAL -> colours.alertFill(area.level).over(colours.land, 0.55f)
                            AirAlertState.NO_ALERT_REPORTED -> colours.land
                            else -> colours.unknown
                        }
                        fun edge(area: RecordedArea): Color = if (area.level == AirAlertLevel.YELLOW) colours.yellowEdge else colours.alertEdge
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
                    }
                }
            }
            if (lines.isNotEmpty()) item(key = "title") { ua.olex.family.GroupTitle("Under alert") }
            if (incomplete) item(key = "incomplete") {
                ua.olex.family.FamilyRow(RowPlace.Alone, "Incomplete alert data", "Some regions have no observation")
            }
            when {
                frame == null -> item(key = "none") { ua.olex.family.FamilyRow(RowPlace.Alone, "No observation at this time", "No regional data recorded") }
                lines.isEmpty() -> if (!incomplete) item(key = "calm") { ua.olex.family.FamilyRow(RowPlace.Alone, "No alerts reported", null) }
                else -> itemsIndexed(lines, key = { _, it -> it.uid }) { i, it ->
                    ua.olex.family.FamilyRow(RowPlace(i == 0, i == lines.lastIndex), it.title, it.summary,
                        leading = { LevelDot(colours.alertFill(it.level), if (it.level == AirAlertLevel.YELLOW) colours.yellowEdge else colours.alertEdge, it.level) })
                }
            }
            if (reports.isNotEmpty()) {
                item(key = "reports") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ua.olex.family.GroupTitle("Archived reports") }
                        if (reports.any { it.neptun }) NeptunCredit(onOpenSource)
                    }
                }
                itemsIndexed(reports, key = { _, report -> "post:${report.rowId}:${report.title}" }) { i, report ->
                    ua.olex.family.FamilyRow(RowPlace(i == 0, i == reports.lastIndex), report.title,
                        "Unverified place mention · ${report.direction.description}",
                        leading = { ReportSymbol(report.type, report.direction) })
                }
            } else if (showReports && reportsFailed) {
                item(key = "reports-error") { ua.olex.family.FamilyRow(RowPlace.Alone, "Archived reports unavailable", null) }
            }
        }
        val reading = Instant.ofEpochMilli(position).dayClock()
        ua.olex.family.FamilySlider("Replay time", reading, value = ((position - data.start).toDouble() / (data.end - data.start)).toFloat().coerceIn(0f, 1f),
            onChange = { playing = false; position = data.start + ((data.end - data.start) * it.toDouble()).toLong() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ua.olex.family.FamilyButton(if (playing) "Pause" else "Play", {
                if (!playing && position >= lastObserved) position = data.frames.firstOrNull()?.first ?: data.start
                playing = !playing
            }, enabled = data.frames.isNotEmpty())
            ua.olex.family.FamilyButton("Now", onBack, kind = ua.olex.family.ButtonKind.TEXT)
        }
    }
}
