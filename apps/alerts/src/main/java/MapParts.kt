package ua.olex.alerts

import androidx.core.content.edit
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.mutableIntStateOf
import ua.olex.family.RowPlace
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.MapOutline
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.UkraineMap
import ua.olex.family.EmptyState
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.rememberHaptics
import java.time.Duration
import java.time.Instant

/**
 * A target as the map draws it: the rules' [mark], its place in map units ([at]), the way it points (degrees clockwise from north, null
 * when nothing says), and the place it heads to ([towards]) for the dashed line. [region] when the post named only an oblast.
 */
internal class TargetDot(val mark: ua.olex.alerts.model.TargetMark, val at: Offset, val heading: Float?, val towards: Offset?, val region: Boolean) {
    val threat: Threat get() = mark.threat
}

/** Degrees clockwise from north from [a] to [b] in map units (y grows southward). */
internal fun bearing(a: Offset, b: Offset): Float? {
    val d = b - a
    if (d.getDistance() < 0.5f) return null
    return ((Math.toDegrees(Math.atan2(d.x.toDouble(), -d.y.toDouble())) + 360) % 360).toFloat()
}

/** How the map says how far a target can be trusted. */
internal fun confidenceWords(m: ua.olex.alerts.model.TargetMark): String {
    m.threat.relay?.let { r ->
        val names = r.sources.take(3).joinToString(", ") + if (r.sources.size > 3) " and ${r.sources.size - 3} more" else ""
        val level = when (m.confidence) {
            ua.olex.alerts.model.Confidence.CONFIRMED -> if (r.official) "High: the Air Force reports it" else "High"
            ua.olex.alerts.model.Confidence.LIKELY -> "Medium"
            ua.olex.alerts.model.Confidence.UNVERIFIED -> if (m.age <= ua.olex.alerts.model.TargetRules.GRACE) "Not confirmed by an alert yet" else "Low"
        }
        return "$level. Reported by $names" + if (r.kindGuessed) ". Kind not named" else ""
    }
    return when (m.confidence) {
        ua.olex.alerts.model.Confidence.CONFIRMED -> "Confirmed: the alert here is for " + m.causes.filter { m.threat.type in it.targets }.joinToString(", ") { it.label.lowercase() }
        ua.olex.alerts.model.Confidence.LIKELY -> if (m.causes.isEmpty()) "Area under alert" else "Area under alert for " + m.causes.joinToString(", ") { it.label.lowercase() }
        ua.olex.alerts.model.Confidence.UNVERIFIED -> "Not confirmed by an alert yet"
    }
}

/** The same in a list row, where the kind is already in the title: one short word on how sure. */
internal fun confidenceShort(m: ua.olex.alerts.model.TargetMark): String {
    m.threat.relay?.let { r ->
        val sources = if (r.sources.size == 1) "1 source" else "${r.sources.size} sources"
        val level = when (m.confidence) {
            ua.olex.alerts.model.Confidence.CONFIRMED -> "high"
            ua.olex.alerts.model.Confidence.LIKELY -> "medium"
            ua.olex.alerts.model.Confidence.UNVERIFIED -> if (m.age <= ua.olex.alerts.model.TargetRules.GRACE) "not confirmed yet" else "low"
        }
        return "$sources, $level"
    }
    return when (m.confidence) {
        ua.olex.alerts.model.Confidence.CONFIRMED -> "Confirmed"
        ua.olex.alerts.model.Confidence.LIKELY -> "Area under alert"
        ua.olex.alerts.model.Confidence.UNVERIFIED -> "Not confirmed yet"
    }
}

/** A report title describes the published kind and place. */
internal fun targetTitle(m: ua.olex.alerts.model.TargetMark, g: MapGeometry): String =
    m.threat.type.label + " " + placeWords(m, g)

/** What is wrong with where the targets come from, as a title and a line, or null when nothing is. */
internal fun sourceProblem(relayDown: Boolean, channels: Pair<Int, Int>?): Pair<String, String>? = when {
    relayDown -> "Monitoring relay not answering" to "Showing the Air Force channel only"
    channels != null && channels.second * 2 < channels.first -> "Few monitoring channels answer" to "${channels.second} of ${channels.first}: targets may be missing"
    else -> null
}

/** Who read the targets and when, for the switch in Map details and the empty list. */
internal fun targetSource(readAt: Instant?, channels: Pair<Int, Int>?, now: Instant): String = when {
    readAt == null -> "Not read yet"
    channels != null -> "${channels.second} of ${channels.first} monitoring channels, read " + readAt.checkedAt(now)
    else -> "Air Force channel read " + readAt.checkedAt(now)
}

/** The dot that keys a row to the map: the area's fill inside its edge, so a light amber still shows on a light card. */
@Composable
internal fun LevelDot(fill: Color, edge: Color) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(fill).border(1.dp, edge, CircleShape))
}

/** An oblast under alert as a row says it: its name, then the level, how much of it and for how long. [key] is the area whose colour the dot takes. */
internal class OblastLine(val title: String, val summary: String, val key: String)

/** "Kehychivska hromada" from the name alerts.in.ua lists. */
/** Where a mark is, in words: "near Brovary", "towards Kharkiv", "over Sumy oblast". Settlements take the nearest town's English name. */
internal fun placeWords(m: ua.olex.alerts.model.TargetMark, g: MapGeometry): String {
    fun name(p: ua.olex.alerts.model.ThreatPoint): String {
        p.uid?.let { uid -> oblastNames[uid]?.let { return if (uid in setOf("29", "30", "31")) it else "$it oblast" } }
        val lon = p.lon; val lat = p.lat
        if (lon != null && lat != null) {
            val (x, y) = g.map.project(lon, lat)
            val reach = g.map.unitsPerKm * 20
            g.towns.minByOrNull { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) }
                ?.takeIf { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) <= reach * reach }?.let { return it.name }
        }
        return ua.olex.alerts.model.Translit.latin(p.name)
    }
    return when {
        m.approaching -> "towards " + name(m.destination ?: m.at)
        m.at.uid != null -> "over " + name(m.at)
        else -> "near " + name(m.at)
    }
}

internal fun hromadaName(name: String): String = ua.olex.alerts.model.Translit.latin(name) + " hromada"

/** Diagonal lines over [path], for an alert that is not an air raid (shelling, street fighting): never colour alone. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.hatch(path: Path, colour: Color, step: Float, width: Float) {
    val b = path.getBounds()
    clipPath(path) {
        var x = b.left - b.height
        while (x < b.right) { drawLine(colour, Offset(x, b.bottom), Offset(x + b.height, b.top), width); x += step }
    }
}

/** What a tap on the map selects: a raion ("<uid>/<name>") or an oblast without raions ("<uid>"). */

internal fun AirSnapshot.stateOf(key: String): AirAlertState {
    val uid = key.substringBefore('/')
    val oblast = states[uid] ?: AirAlertState.UNKNOWN
    // The feed calls an oblast ACTIVE only when all of it is under alert, so every raion of it is, whatever the raion list says.
    if ('/' !in key || oblast == AirAlertState.ACTIVE) return oblast
    return when (raionActive(key)) {
        true -> AirAlertState.ACTIVE
        false -> if (oblast == AirAlertState.UNKNOWN) oblast else AirAlertState.NO_ALERT_REPORTED
        null -> oblast
    }
}


/** How the card names an alert by its level. */
internal fun levelWord(level: ua.olex.alerts.model.AirAlertLevel?): String = when (level) {
    ua.olex.alerts.model.AirAlertLevel.RED -> "Red level alert"
    ua.olex.alerts.model.AirAlertLevel.YELLOW -> "Yellow level alert"
    null -> "Alert"
}

/** "4 min ago": how old a report is, in a list row and in the card of a chosen target. */
internal fun shortAge(at: Instant, now: Instant): String = if (at > now) at.checkedAt(now) else Duration.between(at, now).words() + " ago"

/**
 * The owner's raion on top of the map, in the tone the Now card uses for the same state ([homeTone]): amber for yellow and for warnings
 * elsewhere in the oblast, green when calm, neutral when the reading is old or unknown. The symbol differs too, and the text.
 */
@Composable
internal fun HomeStatus(title: String, summary: String, glyph: Glyph, paper: Color, ink: Color, mark: Color, still: Boolean) {
    val spec: androidx.compose.animation.core.FiniteAnimationSpec<Color> = if (still) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.defaultEffectsSpec()
    val tone by androidx.compose.animation.animateColorAsState(paper, spec, label = "Home tone")
    val text by androidx.compose.animation.animateColorAsState(ink, spec, label = "Home ink")
    val symbol by androidx.compose.animation.animateColorAsState(mark, spec, label = "Home mark")
    Surface(color = tone, shape = RoundedCornerShape(ua.olex.family.UiTokens.rowOuterCorner), modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(Modifier.heightIn(min = ua.olex.family.UiTokens.rowMinHeight).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ua.olex.family.Symbol(glyph, color = symbol)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium), color = text)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = text)
            }
        }
    }
}

/** What a tap on the map chose, under the map where it hides nothing: in the selected tone, with the one action it may have. */
@Composable
internal fun ChosenCard(title: String, line: String, unfolded: Boolean, onToggle: () -> Unit, leading: @Composable () -> Unit, action: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onToggle, color = cs.secondaryContainer, shape = RoundedCornerShape(ua.olex.family.UiTokens.rowOuterCorner), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = ua.olex.family.UiTokens.rowMinHeight).padding(start = 16.dp, end = if (action != null) 8.dp else 16.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            leading()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium), color = cs.onSecondaryContainer, maxLines = if (unfolded) Int.MAX_VALUE else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onSecondaryContainer, minLines = 2, maxLines = if (unfolded) Int.MAX_VALUE else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            action?.invoke()
        }
    }
}

@Composable
internal fun MapButton(glyph: Glyph, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f), shadowElevation = 2.dp,
        modifier = modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) { ua.olex.family.Symbol(glyph, size = 22.dp) }
    }
}

internal const val ALERTS_IN_UA_MAP = "https://alerts.in.ua"
internal const val REGIONAL_MAP = "https://vadimklimenko.com/map/"

internal val AirSnapshot.mapAttribution: String?
    get() = if (activeRaions == null) ALERTS_IN_UA_MAP else null

internal val AirSnapshot.oblastsReportingAlerts: Set<String>
    get() = states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys +
        activeRaions.orEmpty().keys.map { it.substringBefore('/') }.filter { it in oblastNames }

/** A national all-clear requires a reading for every region. */
internal val AirSnapshot.hasFullCoverage: Boolean
    get() = oblastNames.keys.all { uid -> states.getOrDefault(uid, AirAlertState.UNKNOWN) != AirAlertState.UNKNOWN }

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** The picture for sharing: the map as it is now. */
/** [alertsInUa]: alerts.in.ua's list was read with the map, so its alerts may be on it and its volunteers are credited (their terms, 7.1). */
internal fun mapCard(map: UkraineMap, air: AirSnapshot, now: Instant, alertsInUa: Boolean = false, cached: Boolean = false): ShareCard.Map {
    val fills = buildList {
        fun shape(o: ua.olex.alerts.model.MapOutline, state: AirAlertState, raion: Boolean) =
            ShareCard.Map.Shape(o.xs, o.ys, state, raion, air.levelOf(o.key))
        map.oblasts.forEach { o -> add(shape(o, if (air.activeRaions == null || map.raions.none { it.uid == o.uid }) air.stateOf(o.key) else AirAlertState.NO_ALERT_REPORTED, false)) }
        if (air.activeRaions != null) map.raions.forEach { o -> add(shape(o, air.stateOf(o.key), true)) }
    }
    // Count the civil alert states represented in this reading.
    val under = air.oblastsReportingAlerts
    val checked = air.checkedAt.atZone(ua.olex.alerts.model.outageZone)
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))
    val count = under.size
    val provider = air.mapAttribution ?: ("Public regional feed" + if (alertsInUa) " and alerts.in.ua" else "")
    val isCached = cached || Duration.between(air.checkedAt, now) !in Duration.ofMinutes(-2)..Duration.ofMinutes(4)
    val age = if (isCached) "Cached" else "Checked"
    val summary = when {
        count == 0 && !air.hasFullCoverage -> "Incomplete alert data"
        count == 0 && isCached -> "No alerts at last check"
        count == 0 -> "No alerts reported"
        count == 1 -> "1 oblast under alert"
        else -> "$count oblasts under alert"
    }
    // A key for every colour the picture uses, so whoever gets it can read it without the app.
    val shown = fills.filter { it.state == AirAlertState.ACTIVE || it.state == AirAlertState.PARTIAL }
    val legend = buildList {
        val red = shown.filter { it.level != ua.olex.alerts.model.AirAlertLevel.YELLOW }
        if (red.isNotEmpty()) add(ShareCard.Map.Key(if (red.all { it.level == ua.olex.alerts.model.AirAlertLevel.RED }) "Red level" else "Red level or level unspecified", ua.olex.alerts.model.AirAlertLevel.RED))
        if (shown.any { it.level == ua.olex.alerts.model.AirAlertLevel.YELLOW }) add(ShareCard.Map.Key("Yellow level", ua.olex.alerts.model.AirAlertLevel.YELLOW))
        if (shown.any { it.state == AirAlertState.PARTIAL }) add(ShareCard.Map.Key("Part of an oblast", null, partial = true))
        if (fills.any { it.state == AirAlertState.UNKNOWN }) add(ShareCard.Map.Key("No data", null, unknown = true))
    }
    return ShareCard.Map("Air alerts in Ukraine", "$summary  ·  $age $checked\n$provider",
        map.width, map.height, fills, legend)
}
