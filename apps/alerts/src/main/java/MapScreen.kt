package ua.olex.alerts

import androidx.compose.animation.core.Animatable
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

/** Every outline as a Compose path in map units, plus where its name goes (the centre of its largest ring) and how big it is. */
private class MapGeometry(val map: UkraineMap) {
    private fun MapOutline.path() = Path().apply {
        moveTo(xs[0].toFloat(), ys[0].toFloat())
        for (i in 1 until xs.size) lineTo(xs[i].toFloat(), ys[i].toFloat())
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
    var selected by rememberSaveable { mutableStateOf(homeKey) }
    PageScaffold("Map", onBack = null, modifier = modifier, bottomBar = bottomBar, actions = {
        val g = geometry
        if (air != null && g != null) HeaderAction(Glyph.SHARE, "Share the map as a picture", { actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now)) })
    }) {
        val g = geometry
        if (air == null || g == null) {
            if (air == null) EmptyState(Glyph.MAP, "No alert data yet", "The map fills in as soon as the first answer arrives.")
            return@PageScaffold
        }
        MapCard(g, air, homeKey, selected) { selected = it }
        Legend()
        Selection(g, air, state, selected, homeKey, onSelect = { selected = it }, onMakeHome = actions.onRaion)
    }
}

@Composable
private fun MapCard(g: MapGeometry, air: AirSnapshot, homeKey: String, selected: String, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    val map = g.map
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var focus by remember { mutableStateOf<Rect?>(null) }
    var focusToken by remember { mutableFloatStateOf(0f) }
    val progress = remember { Animatable(0f) }
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys

    fun clamp(o: Offset, s: Float) = Offset(o.x.coerceIn(box.width * (1 - s), 0f), o.y.coerceIn(box.height * (1 - s), 0f))

    // Zooming to a region: a spring from where the map is now to a view that centres the region with some air around it.
    LaunchedEffect(focusToken, box) {
        val target = focus ?: return@LaunchedEffect
        if (box.width == 0) return@LaunchedEffect
        val base = box.width / map.width.toFloat()
        val s1 = minOf(box.width / (target.width * base), box.height / (target.height * base) ).times(0.78f).coerceIn(1f, 8f)
        val o1 = clamp(Offset(box.width / 2f - target.center.x * base * s1, box.height / 2f - target.center.y * base * s1), s1)
        val s0 = scale; val o0 = offset
        progress.snapTo(0f)
        progress.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 260f)) {
            scale = s0 + (s1 - s0) * value
            offset = Offset(o0.x + (o1.x - o0.x) * value, o0.y + (o1.y - o0.y) * value)
        }
    }

    val summary = if (under.isEmpty()) "No oblast reports an alert" else "Alerts in ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}"
    Surface(color = Surfaces.card, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Box {
            Canvas(Modifier.fillMaxWidth().aspectRatio(map.width.toFloat() / map.height).clip(RoundedCornerShape(28.dp)).onSizeChanged { box = it }
                .semantics { contentDescription = "Map of Ukraine by raion. $summary" }
                .pointerInput(map) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val s = (scale * zoom).coerceIn(1f, 8f)
                        offset = clamp((offset - centroid) * (s / scale) + centroid + pan, s)
                        scale = s
                    }
                }
                .pointerInput(map) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            val s = if (scale > 2f) 1f else (scale * 2.6f).coerceAtMost(8f)
                            offset = clamp((offset - tap) * (s / scale) + tap, s); scale = s
                        },
                        onTap = { tap ->
                            val k = (map.width / size.width.toFloat()) / scale
                            map.at((tap.x - offset.x) * k, (tap.y - offset.y) * k)?.let { onSelect(it.key); haptics.tick() }
                        },
                    )
                }) {
                val base = size.width / map.width
                val total = base * scale
                fun colour(o: MapOutline): Color = when (air.stateOf(o.key)) {
                    AirAlertState.ACTIVE -> cs.error
                    AirAlertState.PARTIAL -> cs.tertiary
                    AirAlertState.NO_ALERT_REPORTED -> cs.secondaryContainer
                    AirAlertState.UNKNOWN -> cs.surfaceContainerHighest
                }
                withTransform({ translate(offset.x, offset.y); scale(total, total, Offset.Zero) }) {
                    map.oblasts.forEachIndexed { i, o ->
                        if (!g.hasRaions(o.uid)) drawPath(g.oblastPaths[i], colour(o))
                        else drawPath(g.oblastPaths[i], cs.secondaryContainer)
                    }
                    map.raions.forEachIndexed { i, o ->
                        drawPath(g.raionPaths[i], colour(o))
                        drawPath(g.raionPaths[i], cs.surface, style = Stroke(width = 0.9.dp.toPx() / total))
                    }
                    map.oblasts.forEachIndexed { i, o ->
                        drawPath(g.oblastPaths[i], cs.outline, style = Stroke(width = 1.1.dp.toPx() / total))
                    }
                    // The selected area and the owner's raion get their own lines on top.
                    val homePath = map.raions.indexOfFirst { it.key == homeKey }.takeIf { it >= 0 }
                    if (homePath != null) drawPath(g.raionPaths[homePath], cs.primary, style = Stroke(width = 1.8.dp.toPx() / total))
                    val chosen = if ('/' in selected) map.raions.indices.filter { map.raions[it].key == selected }.map { g.raionPaths[it] }
                    else map.oblasts.indices.filter { map.oblasts[it].key == selected }.map { g.oblastPaths[it] }
                    chosen.forEach { drawPath(it, cs.onSurface, style = Stroke(width = 2.6.dp.toPx() / total)) }
                }
                // Names stay one size whatever the zoom: oblasts when zoomed out, raions once there is room for them.
                val style = TextStyle(color = cs.onSurface, fontSize = 11.sp)
                val showRaions = scale >= 2.4f
                val labelled = HashSet<String>()
                for (o in if (showRaions) map.raions else map.oblasts) {
                    if (!labelled.add(o.key)) continue
                    val b = g.bounds(o.key) ?: continue
                    if (b.width * total < 46 * density || (!showRaions && g.hasRaions(o.uid) && b.width * total < 70 * density)) continue
                    val c = g.centres[o.key] ?: continue
                    val p = Offset(c.x * total + offset.x, c.y * total + offset.y)
                    if (p.x < 0 || p.y < 0 || p.x > size.width || p.y > size.height) continue
                    val text = if (showRaions) o.raion.orEmpty().removeSuffix(" район") else oblastNames[o.uid] ?: continue
                    val layout = measurer.measure(text, style, maxLines = 1)
                    drawText(layout, topLeft = Offset(p.x - layout.size.width / 2f, p.y - layout.size.height / 2f))
                }
                // The owner's place: a ring and a dot at the centre of the raion.
                g.centres[homeKey]?.let { c ->
                    val p = Offset(c.x * total + offset.x, c.y * total + offset.y)
                    drawCircle(cs.surface, 7.dp.toPx(), p); drawCircle(cs.primary, 5.dp.toPx(), p); drawCircle(cs.onPrimary, 1.8.dp.toPx(), p)
                }
            }
            Row(Modifier.align(Alignment.BottomEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapChip("My area") { focus = g.oblastBounds(HOME_OBLAST); focusToken += 1f; onSelect(homeKey) }
                MapChip("Ukraine") { focus = Rect(0f, 0f, map.width.toFloat(), map.height.toFloat()); focusToken += 1f }
            }
        }
    }
}

@Composable
private fun MapChip(label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
        modifier = Modifier.semantics { contentDescription = "Zoom to $label" }) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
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
    FamilyGroup("Selected", buildList<@Composable (ua.olex.family.RowPlace) -> Unit> {
        add { p -> FamilyRow(p, name + if (raion != null) ", ${oblastNames[uid] ?: uid}" else "", summary + ". Checked " + air.checkedAt.checkedAt(now),
            leading = { EntryIcon(look(chosen).glyph) }) }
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
            leading = { EntryIcon(Glyph.WARNING) }, onClick = { onSelect(id) })
    } }) else FamilyGroup(null, listOf { p -> FamilyRow(p, "Quiet everywhere", "No oblast reports an alert", leading = { EntryIcon(Glyph.CHECK_CIRCLE) }) })
}

@Composable
private fun Legend() {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(cs.error to "Alert", cs.secondaryContainer to "None reported", cs.surfaceContainerHighest to "Unknown", cs.primary to "You").forEach { (c, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(c))
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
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
