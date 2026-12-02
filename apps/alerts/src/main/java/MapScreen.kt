package ua.olex.alerts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.UkraineMap
import ua.olex.family.EmptyState
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.Surfaces
import ua.olex.family.rememberHaptics
import java.time.Duration
import java.time.Instant

/** Every outline as a smoothed Compose path in map units, plus where its name goes (the centre of its largest ring) and how big it is. */
private class MapGeometry(val map: UkraineMap) {
    /** Rounded through the midpoints of the segments, so the simplified outlines read as a coastline and not as a polygon. */
    private fun MapOutline.path() = Path().apply {
        val n = xs.size
        fun mx(i: Int) = (xs[i % n] + xs[(i + 1) % n]) / 2f
        fun my(i: Int) = (ys[i % n] + ys[(i + 1) % n]) / 2f
        moveTo(mx(0), my(0))
        for (i in 1..n) quadraticTo(xs[i % n].toFloat(), ys[i % n].toFloat(), mx(i), my(i))
        close()
    }

    val oblastPaths = map.oblasts.map { it.path() }
    val raionPaths = map.raions.map { it.path() }
    private val bounds = HashMap<String, Rect>()
    val centres = HashMap<String, Offset>()
    private val hasRaions = map.raions.map { it.uid }.toSet()

    init {
        for (o in map.oblasts + map.raions) {
            val r = Rect(o.xs.min().toFloat(), o.ys.min().toFloat(), o.xs.max().toFloat(), o.ys.max().toFloat())
            val known = bounds[o.key]
            // The ring with the biggest box names the outline; islands and exclaves do not pull the label away.
            if (known == null || r.width * r.height > known.width * known.height) { bounds[o.key] = r; centres[o.key] = o.centre() }
        }
    }

    fun bounds(key: String): Rect? = bounds[key]
    fun hasRaions(uid: String) = uid in hasRaions

    /** Bounds of every ring of an oblast with its raions, for zooming to it. */
    fun oblastBounds(uid: String): Rect? = map.oblasts.filter { it.uid == uid }.map { Rect(it.xs.min().toFloat(), it.ys.min().toFloat(), it.xs.max().toFloat(), it.ys.max().toFloat()) }
        .reduceOrNull { a, b -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }

    private fun MapOutline.centre(): Offset {
        var a = 0.0; var cx = 0.0; var cy = 0.0
        for (i in xs.indices) {
            val j = (i + 1) % xs.size
            val cross = xs[i].toDouble() * ys[j] - xs[j].toDouble() * ys[i]
            a += cross; cx += (xs[i] + xs[j]) * cross; cy += (ys[i] + ys[j]) * cross
        }
        return if (a == 0.0) Offset(xs.average().toFloat(), ys.average().toFloat()) else Offset((cx / (3 * a)).toFloat(), (cy / (3 * a)).toFloat())
    }
}

/** The map's own colours: a quiet land so that alerts are the only loud thing on it, in both themes. */
private class MapColors(cs: androidx.compose.material3.ColorScheme) {
    val dark = cs.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF2B2F38) else Color(0xFFE4E7EF)
    val raionLine = if (dark) Color(0xFF1B1E24) else Color(0xFFF8F9FD)
    val oblastLine = if (dark) Color(0xFF8E94A3) else Color(0xFF8A90A0)
    val alert = if (dark) Color(0xFFFF5A52) else Color(0xFFD7261E)
    val alertEdge = if (dark) Color(0xFFFFB4AB) else Color(0xFF8C0009)
    val unknown = if (dark) Color(0xFF3A3E49) else Color(0xFFD3D7E2)
    val water = if (dark) Color(0xFF15171C) else Color(0xFFF4F6FB)
    val halo = if (dark) Color(0xFF15171C) else Color.White
    val ink = if (dark) Color(0xFFE3E5EC) else Color(0xFF2A2D35)
}

/** A threat in map units: [points] in the order the post names them, [region] when the last one is only an oblast. */
private class ThreatMarker(val threat: Threat, val points: List<Offset>, val region: Boolean)

/** What the dots mean, only for the kinds on the map now, and where they come from. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TargetsNote(threats: List<Threat>) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        threats.map { it.type }.distinct().forEach { type ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                ThreatGlyph(type, 18.dp, halo = cs.surface)
                Text(type.label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
    Text("Targets are approximate, read from the Air Force channel.", style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
}

/** What a tap on the map selects: a raion ("<uid>/<name>") or an oblast without raions ("<uid>"). */
private fun AirSnapshot.stateOf(key: String): AirAlertState {
    val uid = key.substringBefore('/')
    val oblast = states[uid] ?: AirAlertState.UNKNOWN
    if ('/' !in key) return oblast
    return when (raionActive(key)) {
        true -> AirAlertState.ACTIVE
        false -> AirAlertState.NO_ALERT_REPORTED
        null -> oblast
    }
}

/** Ukraine with its 126 raions, coloured by alert state, that zooms and pans. No map SDK, no tiles, no network. */
@Composable
internal fun MapScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val geometry by produceState<MapGeometry?>(null) {
        value = withContext(Dispatchers.Default) { MapGeometry(UkraineMap.parse(context.assets.open("map.txt").bufferedReader().use { it.readText() })) }
    }
    val air = state.air
    val home = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val homeKey = "$HOME_OBLAST/$home"
    // Nothing is selected until the owner taps: the map starts as a clean picture, with no names and no card.
    var selected by rememberSaveable { mutableStateOf("") }
    var showTargets by rememberSaveable { mutableStateOf(true) }
    // While the map is open the Air Force channel is read every 45 seconds; closed, nothing is fetched.
    LaunchedEffect(Unit) { while (true) { actions.onRefreshThreats(); kotlinx.coroutines.delay(45_000) } }
    PageScaffold("Map", onBack = null, modifier = modifier, bottomBar = bottomBar, actions = {
        val g = geometry
        if (air != null && g != null) HeaderAction(Glyph.SHARE, "Share the map as a picture", { actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now)) })
    }) {
        val g = geometry
        if (air == null || g == null) {
            if (air == null) EmptyState(Glyph.MAP, "No alert data yet", "The map fills in as soon as the first answer arrives.")
            return@PageScaffold
        }
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        MapCard(g, air, state.schedule.now, colours, homeKey, selected, state.threats, showTargets, { showTargets = !showTargets }) { selected = it }
        Legend(colours, "Checked " + air.checkedAt.checkedAt(state.schedule.now))
        if (showTargets && state.threats.isNotEmpty()) TargetsNote(state.threats)
        Selection(g, air, state, selected, homeKey, onSelect = { selected = it }, onMakeHome = actions.onRaion)
    }
}

@Composable
private fun MapCard(g: MapGeometry, air: AirSnapshot, now: Instant, colours: MapColors, homeKey: String, selected: String, threats: List<Threat>, showTargets: Boolean, onToggleTargets: () -> Unit, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    val map = g.map
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val spring = remember { Animatable(0f) }
    val still = ua.olex.family.LocalPowerSave.current
    // The pulse redraws the map every frame, so it runs only while something is actually under alert, and never in power save.
    val anyAlert = air.states.values.any { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }
    val pulse = if (still || !anyAlert) 1f else rememberInfiniteTransition(label = "Alert pulse").animateFloat(0.78f, 1f,
        infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "Alert pulse value").value
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys

    // The country is fitted inside the card with a margin; zoomed in, the map fills it and cannot be dragged away.
    fun base() = (box.width * 0.96f) / map.width
    fun clamp(o: Offset, s: Float): Offset {
        val cw = map.width * base() * s; val ch = map.height * base() * s
        val x = if (cw <= box.width) (box.width - cw) / 2 else o.x.coerceIn(box.width - cw, 0f)
        val y = if (ch <= box.height) (box.height - ch) / 2 else o.y.coerceIn(box.height - ch, 0f)
        return Offset(x, y)
    }

    suspend fun animateTo(s1: Float, o1: Offset) {
        val s0 = scale; val o0 = clamp(offset, scale)
        spring.snapTo(0f)
        spring.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 300f)) {
            scale = s0 + (s1 - s0) * value
            offset = Offset(o0.x + (o1.x - o0.x) * value, o0.y + (o1.y - o0.y) * value)
        }
    }

    /** A view that centres [target] with some air around it. */
    fun viewOf(target: Rect): Pair<Float, Offset> {
        val b = base()
        val s = minOf(box.width / (target.width * b), box.height / (target.height * b)).times(0.8f).coerceIn(1f, 9f)
        return s to clamp(Offset(box.width / 2f - target.center.x * b * s, box.height / 2f - target.center.y * b * s), s)
    }

    /** Each threat in map units: a place by its coordinates, an oblast by its centre. A post that names two places is a movement. */
    val markers = remember(threats, g) {
        threats.mapNotNull { t ->
            val points = t.points.mapNotNull { p ->
                val lon = p.lon; val lat = p.lat
                if (lon != null && lat != null) map.project(lon, lat).let { Offset(it.first, it.second) } else p.uid?.let { g.centres[it] }
            }
            if (points.isEmpty()) null else ThreatMarker(t, points, t.points.last().lon == null)
        }
    }
    val liveMarkers by androidx.compose.runtime.rememberUpdatedState(if (showTargets) markers else emptyList())

    var request by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    LaunchedEffect(request) { request?.invoke() }

    val targetWords = if (showTargets) markers.take(5).joinToString(". ", prefix = if (markers.isEmpty()) "" else ". Targets: ") { m ->
        m.threat.type.label + " near " + (m.threat.points.last().name.let { n -> if (m.threat.points.last().uid != null) n else ua.olex.alerts.model.Translit.latin(n) }) + ", " + Duration.between(m.threat.at, now).words() + " ago"
    } else ""
    val summary = (if (under.isEmpty()) "No oblast reports an alert" else "Alerts in ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}") + targetWords
    val chosenState = if (selected.startsWith("t:")) AirAlertState.NO_ALERT_REPORTED else air.stateOf(selected)
    Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Box {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.08f).clip(RoundedCornerShape(28.dp)).onSizeChanged { box = it }
                .semantics { contentDescription = "Map of Ukraine by raion. $summary" }
                .pointerInput(map) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val o = clamp(offset, scale)
                        val s = (scale * zoom).coerceIn(1f, 9f)
                        offset = clamp((o - centroid) * (s / scale) + centroid + pan, s)
                        scale = s
                    }
                }
                .pointerInput(map) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            val o = clamp(offset, scale)
                            val s = if (scale > 2f) 1f else (scale * 2.6f).coerceAtMost(9f)
                            offset = clamp((o - tap) * (s / scale) + tap, s); scale = s
                        },
                        onTap = { tap ->
                            val o = clamp(offset, scale); val total = base() * scale
                            val near = liveMarkers.minByOrNull { (it.points.last() * total + o - tap).getDistance() }
                            if (near != null && (near.points.last() * total + o - tap).getDistance() < 24 * density) {
                                onSelect("t:" + near.threat.id)
                            } else {
                                val hit = map.at((tap.x - o.x) / total, (tap.y - o.y) / total)
                                onSelect(if (hit == null || hit.key == selected) "" else hit.key)
                            }
                            haptics.tick()
                        },
                    )
                }) {
                val total = base() * scale
                val o = clamp(offset, scale)
                fun fill(outline: MapOutline): Color = when (air.stateOf(outline.key)) {
                    AirAlertState.ACTIVE -> colours.alert.copy(alpha = pulse)
                    AirAlertState.PARTIAL -> colours.alert.copy(alpha = 0.55f)
                    AirAlertState.NO_ALERT_REPORTED -> colours.land
                    AirAlertState.UNKNOWN -> colours.unknown
                }
                withTransform({ translate(o.x, o.y); scale(total, total, Offset.Zero) }) {
                    map.oblasts.forEachIndexed { i, ob -> drawPath(g.oblastPaths[i], if (g.hasRaions(ob.uid)) colours.land else fill(ob)) }
                    map.raions.forEachIndexed { i, r ->
                        drawPath(g.raionPaths[i], fill(r))
                        drawPath(g.raionPaths[i], colours.raionLine, style = Stroke(width = 0.8.dp.toPx() / total, join = StrokeJoin.Round))
                    }
                    map.oblasts.forEachIndexed { i, ob ->
                        drawPath(g.oblastPaths[i], colours.oblastLine.copy(alpha = 0.75f), style = Stroke(width = 1.05.dp.toPx() / total, join = StrokeJoin.Round))
                    }
                    // Alerts get a darker edge, so the shape reads even at a glance in sunlight.
                    map.raions.forEachIndexed { i, r -> if (air.stateOf(r.key) == AirAlertState.ACTIVE) drawPath(g.raionPaths[i], colours.alertEdge.copy(alpha = 0.7f), style = Stroke(width = 1.2.dp.toPx() / total, join = StrokeJoin.Round)) }
                    map.oblasts.forEachIndexed { i, ob -> if (!g.hasRaions(ob.uid) && air.stateOf(ob.key) == AirAlertState.ACTIVE) drawPath(g.oblastPaths[i], colours.alertEdge.copy(alpha = 0.7f), style = Stroke(width = 1.2.dp.toPx() / total, join = StrokeJoin.Round)) }
                    // The selected area: a white halo under a dark line, like a sticker.
                    val chosen = if (selected.isEmpty()) emptyList() else if ('/' in selected) map.raions.indices.filter { map.raions[it].key == selected }.map { g.raionPaths[it] }
                    else map.oblasts.indices.filter { map.oblasts[it].key == selected }.map { g.oblastPaths[it] }
                    chosen.forEach {
                        drawPath(it, colours.halo, style = Stroke(width = 3.4.dp.toPx() / total, join = StrokeJoin.Round))
                        drawPath(it, colours.ink, style = Stroke(width = 1.5.dp.toPx() / total, join = StrokeJoin.Round))
                    }
                }
                // Names: biggest areas first, alerts before calm, and none that would sit on another; each with a halo so it reads on any fill.
                // Names only appear once the map is zoomed far enough for raions to be big; at the default zoom there is no text on it.
                val showRaions = scale >= 3.2f
                val candidates = (if (!showRaions) emptyList() else map.raions).distinctBy { it.key }.mapNotNull { r ->
                    val b = g.bounds(r.key) ?: return@mapNotNull null
                    val c = g.centres[r.key] ?: return@mapNotNull null
                    val p = Offset(c.x * total + o.x, c.y * total + o.y)
                    if (p.x < 6 || p.y < 6 || p.x > size.width - 6 || p.y > size.height - 6) return@mapNotNull null
                    if (b.width * total < (if (showRaions) 52 else 56) * density) return@mapNotNull null
                    Triple(r, p, b.width * b.height * (if (air.stateOf(r.key) == AirAlertState.ACTIVE) 4f else 1f))
                }.sortedByDescending { it.third }
                // The floating controls and the info card are reserved, so no name is drawn under them.
                val taken = arrayListOf(
                    Rect(size.width - 146 * density, 0f, size.width, 62 * density),
                    Rect(0f, size.height - 78 * density, size.width * 0.74f, size.height),
                )
                for ((r, p, _) in candidates) {
                    if (r.key == homeKey) continue // the marker is the label
                    val text = if (showRaions) ua.olex.alerts.model.Translit.latin(r.raion.orEmpty().removeSuffix(" район")) else oblastNames[r.uid] ?: continue
                    val onAlert = air.stateOf(r.key) == AirAlertState.ACTIVE
                    val ink = if (onAlert) Color.White else colours.ink
                    val halo = if (onAlert) colours.alertEdge else colours.halo
                    val size12 = if (onAlert || r.key == selected) 12.sp else 11.sp
                    val weight = if (onAlert || r.key == selected) FontWeight.SemiBold else FontWeight.Medium
                    val fill = measurer.measure(text, TextStyle(color = ink, fontSize = size12, fontWeight = weight), maxLines = 1)
                    val rect = Rect(p.x - fill.size.width / 2f - 3, p.y - fill.size.height / 2f - 2, p.x + fill.size.width / 2f + 3, p.y + fill.size.height / 2f + 2)
                    if (rect.left < 4 || rect.right > size.width - 4 || rect.top < 4 || rect.bottom > size.height - 4) continue
                    if (taken.any { it.overlaps(rect) }) continue
                    taken += rect
                    // A halo from the same text shifted a pixel and a half every way: reliable on every renderer, unlike stroked text.
                    val edge = measurer.measure(text, TextStyle(color = halo, fontSize = size12, fontWeight = weight), maxLines = 1)
                    val spread = 1.5f * density / 2.6f
                    for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(edge, topLeft = Offset(rect.left + 3 + dx * spread, rect.top + 2 + dy * spread))
                    drawText(fill, topLeft = Offset(rect.left + 3, rect.top + 2))
                }
                // Targets as the Air Force channel words them: a dot at the latest place, an arrow when the post gives a movement, fading as it ages.
                for (m in liveMarkers) {
                    val age = Duration.between(m.threat.at, now).toMinutes().coerceAtLeast(0) / 45f
                    val colour = threatColour(m.threat.type).copy(alpha = (1f - 0.55f * age).coerceIn(0.4f, 1f))
                    val pts = m.points.map { it * total + o }
                    val tip = pts.last()
                    // Where it came from: a faint dashed trail; where it is heading: the silhouette itself turns that way.
                    var heading = m.threat.heading?.toFloat() ?: 0f
                    if (pts.size >= 2) {
                        val tail = pts.first()
                        drawLine(colour.copy(alpha = colour.alpha * 0.7f), tail, tip, strokeWidth = 1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
                        val d = tip - tail
                        if (d.getDistance() > 1f) heading = Math.toDegrees(Math.atan2(d.x.toDouble(), -d.y.toDouble())).toFloat()
                    }
                    if (m.region) drawCircle(colour.copy(alpha = colour.alpha * 0.16f), 22.dp.toPx(), tip)
                    val selectedNow = selected == "t:" + m.threat.id
                    if (selectedNow) drawCircle(colours.ink.copy(alpha = 0.9f), 17.dp.toPx(), tip, style = Stroke(width = 1.6.dp.toPx()))
                    drawThreat(m.threat.type, tip, 11.dp.toPx(), heading, colour, colours.halo.copy(alpha = colour.alpha))
                }
                // The owner's place: a ring and a dot at the centre of the raion.
                g.centres[homeKey]?.let { c ->
                    val p = Offset(c.x * total + o.x, c.y * total + o.y)
                    drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(cs.primary, 4.2.dp.toPx(), p)
                }
            }
            // Zoom controls along the top edge, above the country, so they never sit on it at the default zoom.
            Row(Modifier.align(Alignment.TopEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (threats.isNotEmpty()) MapButton(Glyph.TARGET, if (showTargets) "Hide targets" else "Show targets", onToggleTargets)
                // One button: to my oblast, and back to the whole country once there.
                MapButton(if (scale > 1.5f) Glyph.FULLSCREEN else Glyph.LOCATION_ON, if (scale > 1.5f) "Show all of Ukraine" else "Zoom to my oblast") {
                    request = {
                        if (scale > 1.5f) animateTo(1f, clamp(Offset.Zero, 1f))
                        else g.oblastBounds(HOME_OBLAST)?.let { val (s, off) = viewOf(it); animateTo(s, off) }
                    }
                }
            }
            // What is selected, floating over the foot of the map.
            val threat = markers.firstOrNull { selected == "t:" + it.threat.id }?.threat
            val title = if (threat != null) threat.type.label else if ('/' in selected) selected.substringAfter('/').raionShort() + " raion" else oblastNames[selected.substringBefore('/')]?.let { "$it oblast" } ?: selected
            val since = air.activeRaions?.get(selected)
            val line = if (threat != null) Duration.between(threat.at, now).words() + " ago. " + threat.text.dropWhile { !it.isLetter() && it != '"' }
                else if (chosenState == AirAlertState.ACTIVE) "Alert" + (since?.let { " for ${Duration.between(it, now).words()}" } ?: "") else look(chosenState).headline
            if (selected.isNotEmpty()) Surface(color = cs.surface.copy(alpha = 0.93f), shape = RoundedCornerShape(20.dp), shadowElevation = 2.dp,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).fillMaxWidth(0.72f)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (threat != null) ThreatGlyph(threat.type, 26.dp, threat.heading?.toFloat() ?: 0f, cs.surface)
                    else Box(Modifier.size(10.dp).clip(CircleShape).background(if (chosenState == AirAlertState.ACTIVE) colours.alert else if (chosenState == AirAlertState.UNKNOWN) colours.unknown else colours.oblastLine))
                    Column {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(line, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2)
                    }
                }
            }
        }
    }
}

@Composable
private fun MapButton(glyph: Glyph, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f), shadowElevation = 2.dp,
        modifier = Modifier.size(40.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) { ua.olex.family.Symbol(glyph, size = 22.dp) }
    }
}

/** The selected raion or oblast in words, its oblast beside it, and where alerts are right now. */
@Composable
private fun Selection(g: MapGeometry, air: AirSnapshot, state: AppState, selected: String, homeKey: String, onSelect: (String) -> Unit, onMakeHome: (String) -> Unit) {
    val now = state.schedule.now
    val uid = selected.substringBefore('/')
    val raion = selected.substringAfter('/', "").takeIf { it.isNotEmpty() }
    val oblastState = air.states[uid] ?: AirAlertState.UNKNOWN
    val raionsOf = air.activeRaions?.keys?.filter { it.startsWith("$uid/") }.orEmpty()
    val total = g.map.raionNames(uid).size
    val name = raion ?: "${oblastNames[uid] ?: uid}"
    val chosen = air.stateOf(selected)
    val since = air.activeRaions?.get(selected)
    val summary = when {
        chosen == AirAlertState.ACTIVE && since != null -> "Alert for ${Duration.between(since, now).words()}, since ${since.clock()}"
        else -> look(chosen).headline
    }
    if (selected.isNotEmpty() && !selected.startsWith("t:")) FamilyGroup(null, buildList<@Composable (ua.olex.family.RowPlace) -> Unit> {
        if (raion != null && total > 1) add { p ->
            FamilyRow(p, "${oblastNames[uid] ?: uid} oblast", if (raionsOf.isEmpty()) look(oblastState).headline else "${raionsOf.size} of $total raions under alert",
                leading = { EntryIcon(Glyph.MAP) }, onClick = { onSelect(uid) })
        }
        if (uid == HOME_OBLAST && raion != null && selected != homeKey) add { p ->
            FamilyRow(p, "Make this my raion", "Alerts in it are the full alert; other raions of the oblast are a quiet notice", leading = { EntryIcon(Glyph.LOCATION_ON) }, onClick = { onMakeHome(raion) })
        }
    })
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys.sortedBy { oblastNames[it] }
    if (under.isNotEmpty()) FamilyGroup("Under alert now", under.map { id -> { p ->
        val on = air.activeRaions?.keys?.count { it.startsWith("$id/") }
        val all = g.map.raionNames(id).size
        FamilyRow(p, oblastNames[id] ?: id, when { air.states[id] == AirAlertState.ACTIVE -> "The whole oblast"; on != null && all > 0 -> "$on of $all raions"; else -> "Part of the oblast" },
            onClick = { onSelect(id) })
    } }) else FamilyGroup(null, listOf { p -> FamilyRow(p, "Quiet everywhere", "No oblast reports an alert", leading = { EntryIcon(Glyph.CHECK_CIRCLE) }) })
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Legend(colours: MapColors, checked: String) {
    val cs = MaterialTheme.colorScheme
    // Wraps instead of squeezing: at a large system font the legend takes two lines.
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(colours.alert to "Alert", colours.land to "Calm", colours.unknown to "Unknown", cs.primary to "You").forEach { (c, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(c))
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        Text(checked, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
    }
}

/** The picture for sharing: the map as it is now and the list of oblasts under alert. */
internal fun mapCard(map: UkraineMap, air: AirSnapshot, now: Instant): ShareCard.Map {
    fun argb(state: AirAlertState) = when (state) {
        AirAlertState.ACTIVE -> 0xFFC62828.toInt(); AirAlertState.PARTIAL -> 0xFFEF9A9A.toInt()
        AirAlertState.NO_ALERT_REPORTED -> 0xFFDCE6FF.toInt(); AirAlertState.UNKNOWN -> 0xFFE3E6EE.toInt()
    }
    val fills = buildList {
        map.oblasts.forEach { o -> add(ShareCard.Map.Shape(o.xs, o.ys, if (map.raions.none { it.uid == o.uid }) argb(air.stateOf(o.key)) else argb(AirAlertState.NO_ALERT_REPORTED), false)) }
        map.raions.forEach { o -> add(ShareCard.Map.Shape(o.xs, o.ys, argb(air.stateOf(o.key)), true)) }
    }
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys.sortedBy { oblastNames[it] }
    val lines = under.map { id ->
        val on = air.activeRaions?.keys?.count { it.startsWith("$id/") }; val all = map.raionNames(id).size
        (oblastNames[id] ?: id) + ": " + if (air.states[id] == AirAlertState.ACTIVE) "whole oblast" else if (on != null && all > 0) "$on of $all raions" else "part"
    }
    val clock = air.checkedAt.atZone(ua.olex.alerts.model.outageZone).format(timeFormat)
    return ShareCard.Map("Air alerts now", if (under.isEmpty()) "No oblast reports an alert. Checked $clock" else "${under.size} oblasts under alert. Checked $clock",
        map.width, map.height, fills, lines)
}
