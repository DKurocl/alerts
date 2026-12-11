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

/** Every outline as a smoothed Compose path in map units, plus where its name goes (the centre of its largest ring) and how big it is. */
/** A city or town to name on the map: [tier] 1 is an oblast capital, 2 a raion capital, 3 the place a hromada is named after. [x], [y] are in map units. */
internal class Town(val tier: Int, val x: Float, val y: Float, val name: String)

private fun parseTowns(text: String, map: UkraineMap): List<Town> = text.lineSequence().mapNotNull { line ->
    val f = line.split('|')
    if (f.size < 4) return@mapNotNull null
    val at = map.project(f[1].toDouble(), f[2].toDouble())
    Town(f[0].toInt(), at.first, at.second, f[3])
}.toList()

internal class MapGeometry(val map: UkraineMap, val hromadas: List<Hromada>, townsText: String = "") {
    val towns: List<Town> = parseTowns(townsText, map)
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
internal class MapColors(cs: androidx.compose.material3.ColorScheme) {
    val dark = cs.surface.luminance() < 0.5f
    // As on the maps of Google: light land on a tinted sea, borders barely there. The sea takes the theme's blue, the land stays quiet.
    // Sea and the land beyond the border: a fixed cool grey-blue, as maps draw water. Taken from the wallpaper it could match the page
    // and the map would lose its edge (a lavender wallpaper did exactly that).
    val water = if (dark) Color(0xFF1A2330) else Color(0xFFD5DEE8)
    val land = if (dark) androidx.compose.ui.graphics.lerp(cs.surfaceContainerHighest, cs.onSurface, 0.06f) else cs.surfaceContainerLowest
    val raionLine = cs.onSurfaceVariant.copy(alpha = if (dark) 0.22f else 0.2f)
    val oblastLine = cs.onSurfaceVariant.copy(alpha = 0.55f)
    // Two levels, as the feed marks them and as the other alert maps draw them: red near the front, where the warning is short, and amber
    // everywhere else; a level the feed does not give takes the red. Only the civil alert state: no oblast is drawn apart for who holds it.
    // The theme's own error red is a pastel in the dark theme (tone 80, made for text on dark): as a fill it washed every alert out to
    // pink, and the red and amber levels came within ΔE 11 of each other. A map fill needs a strong red, and the amber the same strength:
    // ΔE 23 apart in OKLab (18 for deuteranopia, 25 for protanopia), the red 3.2:1 against the land.
    val alert = if (dark) Color(0xFFE5383B) else cs.error
    val alertEdge = if (dark) Color(0xFFFF8A80) else cs.onErrorContainer
    // One strong amber in both themes, not the error container (a pale pink beside the red). On white land a strong amber is light (2:1),
    // so the light theme draws its boundary with a dark amber edge (4.1:1). ΔE 31 from the light red, 28 for deuteranopia.
    val yellow = Color(0xFFF5A524)
    val yellowEdge = if (dark) yellow else Color(0xFFAD7000)
    val unknown = androidx.compose.ui.graphics.lerp(land, water, 0.45f)

    fun levelOf(air: AirSnapshot, key: String): Color = alertFill(air.levelOf(key))

    fun alertFill(level: ua.olex.alerts.model.AirAlertLevel?): Color = when {
        level == ua.olex.alerts.model.AirAlertLevel.YELLOW -> yellow
        else -> alert
    }

    fun edgeOf(air: AirSnapshot, key: String): Color = when {
        air.levelOf(key) == ua.olex.alerts.model.AirAlertLevel.YELLOW -> yellowEdge
        else -> alertEdge
    }
    val halo = land
    val ink = cs.onSurface
}

/** This colour at [alpha] over [base], as one opaque colour: translucent fills would let the seams under them show through. */
internal fun Color.over(base: Color, alpha: Float): Color = androidx.compose.ui.graphics.lerp(base, this.copy(alpha = 1f), alpha)

/**
 * A target as the map draws it: the rules' [mark], its place in map units ([at]), the way it points (degrees clockwise from north, null
 * when nothing says), and the place it heads to ([towards]) for the dashed line. [region] when the post named only an oblast.
 */
private class TargetDot(val mark: ua.olex.alerts.model.TargetMark, val at: Offset, val heading: Float?, val towards: Offset?, val region: Boolean) {
    val threat: Threat get() = mark.threat
}

/** Degrees clockwise from north from [a] to [b] in map units (y grows southward). */
private fun bearing(a: Offset, b: Offset): Float? {
    val d = b - a
    if (d.getDistance() < 0.5f) return null
    return ((Math.toDegrees(Math.atan2(d.x.toDouble(), -d.y.toDouble())) + 360) % 360).toFloat()
}

/** How the map says how far a target can be trusted. */
private fun confidenceWords(m: ua.olex.alerts.model.TargetMark): String {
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
private fun confidenceShort(m: ua.olex.alerts.model.TargetMark): String {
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

/** A target's name in a row or a card: its kind, how many when more than one, and where ("Jet drone ×4 towards Horodnia"). */
private fun targetTitle(m: ua.olex.alerts.model.TargetMark, g: MapGeometry): String {
    val count = m.threat.relay?.count?.takeIf { it > 1 }?.let { " ×$it" } ?: ""
    return m.threat.type.label + count + " " + placeWords(m, g)
}

/** Who read the targets and when, for the switch in Map details and the empty list. */
private fun targetSource(readAt: Instant?, channels: Pair<Int, Int>?, now: Instant): String = when {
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
private class OblastLine(val title: String, val summary: String, val key: String)

/** "Kehychivska hromada" from the name alerts.in.ua lists. */
/** Where a mark is, in words: "near Brovary", "towards Kharkiv", "over Sumy oblast". Settlements take the nearest town's English name. */
private fun placeWords(m: ua.olex.alerts.model.TargetMark, g: MapGeometry): String {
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

private fun hromadaName(name: String): String = ua.olex.alerts.model.Translit.latin(name) + " hromada"

/** Diagonal lines over [path], for an alert that is not an air raid (shelling, street fighting): never colour alone. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.hatch(path: Path, colour: Color, step: Float, width: Float) {
    val b = path.getBounds()
    clipPath(path) {
        var x = b.left - b.height
        while (x < b.right) { drawLine(colour, Offset(x, b.bottom), Offset(x + b.height, b.top), width); x += step }
    }
}

/** What a tap on the map selects: a raion ("<uid>/<name>") or an oblast without raions ("<uid>"). */

private fun AirSnapshot.stateOf(key: String): AirAlertState {
    val uid = key.substringBefore('/')
    val oblast = states[uid] ?: AirAlertState.UNKNOWN
    // The feed calls an oblast ACTIVE only when all of it is under alert, so every raion of it is, whatever the raion list says.
    if ('/' !in key || oblast == AirAlertState.ACTIVE) return oblast
    return when (raionActive(key)) {
        true -> AirAlertState.ACTIVE
        false -> AirAlertState.NO_ALERT_REPORTED
        null -> oblast
    }
}

private object CivilMapGeometry {
    @Volatile var cached: MapGeometry? = null
        private set

    @Synchronized fun load(assets: android.content.res.AssetManager): MapGeometry =
        cached ?: MapGeometry(
            UkraineMap.parse(assets.open("map.txt").bufferedReader().use { it.readText() }),
            readHromadas(assets.open("hromadas.bin")),
            assets.open("towns.txt").bufferedReader().use { it.readText() }
        ).also { cached = it }
}

internal suspend fun prepareCivilMap(assets: android.content.res.AssetManager) {
    if (CivilMapGeometry.cached == null) withContext(Dispatchers.Default) { CivilMapGeometry.load(assets) }
}

/** Ukraine with its 126 raions, coloured by alert state, that zooms and pans. No map SDK, no tiles, no network. */
@Composable
internal fun MapScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, modifier: Modifier = Modifier, onHistory: () -> Unit = {}) {
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
    val geometry by produceState(CivilMapGeometry.cached) {
        if (value == null) value = withContext(Dispatchers.Default) { CivilMapGeometry.load(context.assets) }
    }
    var replay by rememberSaveable { mutableStateOf(false) }
    if (replay) {
        androidx.activity.compose.BackHandler { replay = false }
        CivilReplay(geometry, { replay = false }, modifier)
        return
    }
    val air = state.air
    val home = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val homeKey = "$HOME_OBLAST/$home"
    val stale = air != null && (state.airStatus == ua.olex.alerts.data.SourceStatus.UNAVAILABLE ||
        state.airStatus == ua.olex.alerts.data.SourceStatus.UNAUTHORIZED ||
        state.schedule.settings?.mode?.let { !air.isFresh(state.schedule.now, it) } == true)
    // Nothing is selected until the owner taps: the map starts as a clean picture, with no names and no card.
    var selected by rememberSaveable { mutableStateOf("") }
    // Targets are on unless the owner turned them off: every mark is checked against the alert map, so none outlives its alert.
    val targetPreferences = remember(context) { context.applicationContext.getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE) }
    var showTargets by remember { mutableStateOf(targetPreferences.getBoolean("targets", true)) }
    // While the map is open the Air Force channel is read every 45 seconds; closed, nothing is fetched.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { actions.onRefreshThreats(); kotlinx.coroutines.delay(20_000) } } }
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    val showDetails = detailsOpen && air != null && geometry != null
    PageScaffold(if (showDetails) "Map details" else "Map", onBack = if (showDetails) ({ detailsOpen = false }) else null, modifier = modifier, bottomBar = bottomBar, scroll = false,
        subtitle = air?.let {
            val checked = when {
                showDetails -> null
                stale -> "Alert status last checked " + it.checkedAt.checkedAt(state.schedule.now)
                else -> "Alerts checked " + it.checkedAt.checkedAt(state.schedule.now)
            }
            listOfNotNull(it.mapAttribution, checked).joinToString(" · ").ifEmpty { null }
        }, actions = {
        if (showDetails) return@PageScaffold
        if (air != null) HeaderAction(Glyph.SHARE, "Share the map as a picture", {
            shareScope.launch {
                val g = geometry ?: withContext(Dispatchers.Default) { CivilMapGeometry.load(context.assets) }
                actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now,
                    alertsInUa = state.detail?.let { Duration.between(it.checkedAt, state.schedule.now) <= Duration.ofMinutes(5) } == true))
            }
        })
        HeaderAction(Glyph.INSIGHTS, "Alert history", onHistory)
        HeaderAction(Glyph.HISTORY, "Map replay", { replay = true })
    }) {
        val g = geometry
        if (air == null) {
            EmptyState(Glyph.MAP, "No alert data yet",
                airProblem(state.airStatus, null, state.schedule.now, state.schedule.settings?.mode)
                    ?: "Waiting for the first regional alert reading.")
            return@PageScaffold
        }
        if (!showDetails) air.home(home).let { local ->
            val look = look(local)
            val status = when {
                local == AirAlertState.PARTIAL -> "Alert elsewhere in the oblast"
                air.activeRaions == null && air.states[HOME_OBLAST] == AirAlertState.PARTIAL -> "Alert in the oblast, district unknown"
                else -> look.headline
            }
            val started = air.activeRaions?.get(homeKey)?.takeIf { local == AirAlertState.ACTIVE && it <= air.checkedAt }
            val localStatus = if (started == null) status else "$status · since ${started.checkedAt(state.schedule.now)}"
            val tone = homeTone(local, stale)
            val ink = tone?.ink ?: MaterialTheme.colorScheme.onSecondaryContainer
            HomeStatus(home.raionShort() + " raion", if (stale) "Last known: " + localStatus.replaceFirstChar { it.lowercase() } else localStatus,
                if (stale) Glyph.HISTORY else look.glyph, tone?.paper ?: MaterialTheme.colorScheme.secondaryContainer, ink, tone?.accent ?: ink,
                ua.olex.family.LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current)
        }
        if (g == null) return@PageScaffold
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        MapCard(g, air, state.schedule.now, colours, homeKey, selected, state.threats, state.threatsReadAt, state.threatChannels, showTargets, { showTargets = !showTargets; targetPreferences.edit { putBoolean("targets", showTargets) } }, actions.onRaion, showDetails, { detailsOpen = it }, Modifier.weight(1f).padding(bottom = 8.dp),
            airKnown = !stale, detail = state.detail?.takeIf { java.time.Duration.between(it.checkedAt, state.schedule.now) <= java.time.Duration.ofMinutes(5) }, standDowns = state.standDowns) { selected = it }
    }
}

@Composable
private fun MapCard(g: MapGeometry, air: AirSnapshot, now: Instant, colours: MapColors, homeKey: String, selected: String, threats: List<Threat>, threatsReadAt: Instant?, threatChannels: Pair<Int, Int>?, showTargets: Boolean, onToggleTargets: () -> Unit, onMakeHome: (String) -> Unit, menuOpen: Boolean, setMenuOpen: (Boolean) -> Unit, modifier: Modifier = Modifier,
    airKnown: Boolean = true, detail: ua.olex.alerts.model.AlertDetail? = null, standDowns: List<ua.olex.alerts.model.StandDown> = emptyList(), onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val density = LocalDensity.current.density
    // Names on a map keep their size when the system font grows: they sit on a picture, not in a line of text.
    val mapFontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val measurer = rememberTextMeasurer()
    val map = g.map
    // The owner's neighbourhood is named first, so a far city never takes the place of the nearest one.
    val townOrder = remember(g, homeKey) {
        val home = g.centres[homeKey]
        g.towns.sortedWith(compareBy({ it.tier }, { t -> home?.let { (it.x - t.x) * (it.x - t.x) + (it.y - t.y) * (it.y - t.y) } ?: 0f }))
    }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val mapPreferences = remember(appContext) { appContext.getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE) }
    var cityLabels by remember { mutableStateOf(mapPreferences.getBoolean("cities", false)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val spring = remember { Animatable(0f) }
    val still = ua.olex.family.LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current
    // An alert is a solid colour: a pulse would redraw the whole map every frame for nothing the edge and the list do not already say.
    val pulse = 0.92f
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys

    // The country is fitted inside the card with a margin of 3 % each side; zoomed in, the map fills it and cannot be dragged away.
    fun base() = minOf(box.width * 0.94f / map.width, box.height * 0.94f / map.height)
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

    /** A place a post names in map units: a settlement by its coordinates, an oblast by its centre (or toward the side the post names). */
    fun pointOf(p: ua.olex.alerts.model.ThreatPoint): Offset? {
        val lon = p.lon; val lat = p.lat
        if (lon != null && lat != null) return map.project(lon, lat).let { Offset(it.first, it.second) }
        val uid = p.uid ?: return null
        val c = g.centres[uid] ?: return null
        val b = p.side
        val r = g.oblastBounds(uid)
        // "On the north of Chernihiv oblast": a little way from its middle toward that side, not at the middle.
        return if (b != null && r != null) Offset(c.x + Math.sin(Math.toRadians(b)).toFloat() * r.width * 0.27f, c.y - Math.cos(Math.toRadians(b)).toFloat() * r.height * 0.27f) else c
    }

    /**
     * Whether the alert map backs a report at [p]: under alert if its raion or any raion within 20 km is (a target near a border is often
     * reported by the town across it), or a hromada alert lies within 25 km; calm if the place is in Ukraine and none is; unknown when the
     * alert data is stale or the place is outside the map.
     */
    fun coverOf(p: ua.olex.alerts.model.ThreatPoint): ua.olex.alerts.model.Cover {
        if (!airKnown) return ua.olex.alerts.model.Cover.UNKNOWN
        val lon = p.lon; val lat = p.lat
        if (lon == null || lat == null) return when (p.uid?.let { air.states[it] }) {
            AirAlertState.ACTIVE, AirAlertState.PARTIAL -> ua.olex.alerts.model.Cover.ALERT
            AirAlertState.NO_ALERT_REPORTED -> ua.olex.alerts.model.Cover.CLEAR
            else -> ua.olex.alerts.model.Cover.UNKNOWN
        }
        val (x, y) = map.project(lon, lat)
        val r = 20f * map.unitsPerKm
        var inside = false
        for (i in 0..8) {
            val a = (i - 1) * Math.PI / 4
            val sx = if (i == 0) x else x + (r * Math.cos(a)).toFloat()
            val sy = if (i == 0) y else y + (r * Math.sin(a)).toFloat()
            val outline = map.at(sx, sy) ?: continue
            inside = true
            val state = air.stateOf(outline.key)
            if (state == AirAlertState.ACTIVE || (state == AirAlertState.PARTIAL && air.activeRaions == null)) return ua.olex.alerts.model.Cover.ALERT
        }
        if (detail?.hromadas?.any { h -> val hl = h.lon; val ht = h.lat
                hl != null && ht != null && ua.olex.alerts.model.AlertKind.AIR in h.kinds && ua.olex.alerts.model.Gazetteer.km(lon, lat, hl, ht) < 25 } == true)
            return ua.olex.alerts.model.Cover.ALERT
        return if (inside) ua.olex.alerts.model.Cover.CLEAR else ua.olex.alerts.model.Cover.UNKNOWN
    }

    /** The targets the rules keep, placed: a mark that only heads somewhere waits 12 km short of that place, on the side it comes from. */
    val markers = remember(threats, standDowns, air, detail, g, airKnown, now.epochSecond / 30) {
        ua.olex.alerts.model.TargetRules.marks(threats, now, standDowns, ::coverOf) { uid -> detail?.let { it.causes[uid].orEmpty() } }.mapNotNull { m ->
            val base = pointOf(m.at) ?: return@mapNotNull null
            val towards = m.destination?.let(::pointOf)
            val from = m.origin?.let(::pointOf)
            val heading = m.threat.heading?.toFloat() ?: towards?.let { bearing(base, it) } ?: from?.let { bearing(it, base) }
            val back = 12f * map.unitsPerKm
            val at = if (m.approaching && heading != null)
                base - Offset(Math.sin(Math.toRadians(heading.toDouble())).toFloat() * back, -Math.cos(Math.toRadians(heading.toDouble())).toFloat() * back)
            else base
            TargetDot(m, at, heading, if (m.approaching && heading != null) base else towards, m.at.lon == null)
        }.sortedBy { it.mark.confidence.ordinal }
    }
    val reportMarkers by androidx.compose.runtime.rememberUpdatedState(if (showTargets) markers else emptyList())

    /** Where it opens: around home, close enough to read, not the whole country with every name on it. */
    fun homeView(): Pair<Float, Offset> {
        val c = g.centres[homeKey] ?: return 1f to clamp(Offset.Zero, 1f)
        val b = base()
        // Close enough to read, and tall enough that the land fills the card instead of floating in the sea.
        val s = maxOf(2.4f, box.height / (map.height * b) * 1.04f).coerceAtMost(4f)
        return s to clamp(Offset(box.width / 2f - c.x * b * s, box.height / 2f - c.y * b * s), s)
    }
    var opened by remember { mutableStateOf(false) }


    var request by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    LaunchedEffect(request) { request?.invoke() }

    /** An oblast picked from a list: its card under the map, and the map flies to it. */
    fun chooseOblast(id: String) {
        onSelect(id)
        request = { g.oblastBounds(id)?.let { b -> val (s, off) = viewOf(b); animateTo(s, off) } }
    }
    /** A target picked from a list: its card, and the map flies close to it. */
    fun chooseTarget(d: TargetDot) {
        onSelect("t:" + d.threat.id)
        request = { val p = d.at; val r = map.width * 0.05f; val (s, off) = viewOf(Rect(p.x - r, p.y - r, p.x + r, p.y + r)); animateTo(s, off) }
    }
    fun oblastLine(id: String): OblastLine {
        val raions = air.activeRaions?.filterKeys { it.startsWith("$id/") }.orEmpty()
        val all = map.raionNames(id).size
        val start = raions.values.filterNotNull().minOrNull()
        val what = if (air.states[id] == AirAlertState.ACTIVE) "whole oblast"
            else if (air.activeRaions == null || all == 0) "districts unspecified" else "${raions.size} of $all raions"
        // The oblast's dot takes its loudest level: one red raion makes the oblast red.
        val loud = raions.keys.firstOrNull { air.levelOf(it) == ua.olex.alerts.model.AirAlertLevel.RED } ?: raions.keys.firstOrNull() ?: id
        val level = air.levelOf(loud)?.let { levelWord(it).removeSuffix(" alert") }
        val length = start?.let { "for " + Duration.between(it, now).words() }
        return OblastLine(oblastNames[id] ?: id, listOfNotNull(level, what, length).joinToString(" · "), loud)
    }

    // Back closes what the map opened (the list, then the chosen area) before it leaves the screen.
    androidx.activity.compose.BackHandler(enabled = menuOpen || selected.isNotEmpty()) { if (menuOpen) setMenuOpen(false) else onSelect("") }
    val targetWords = if (showTargets) markers.take(5).joinToString(". ", prefix = if (markers.isEmpty()) "" else ". Targets: ") { m ->
        m.threat.type.label + (if (m.mark.approaching) " heading to " else " near ") + ua.olex.alerts.model.Translit.latin(m.mark.at.name) + ", reported " + Duration.between(m.threat.at, now).words() + " ago"
    } else ""
    val summary = (if (under.isEmpty()) "No oblast reports an alert" else "Alerts in ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}") + targetWords
    val chosenState = if (selected.startsWith("t:")) AirAlertState.NO_ALERT_REPORTED else air.stateOf(selected)
    if (menuOpen) {
        val sorted = under.sortedBy { oblastNames[it] }
        var search by rememberSaveable { mutableStateOf("") }
        val matches = remember(townOrder, search) {
            val name = ua.olex.alerts.model.Translit.latin(search.trim())
            if (name.isBlank()) emptyList() else townOrder.filter { it.name.contains(name, ignoreCase = true) }
        }
        val communities = remember(g, search) {
            val name = ua.olex.alerts.model.Translit.latin(search.trim())
            if (name.isBlank()) emptyList() else g.hromadas.filter { it.name.contains(name, ignoreCase = true) }
        }
        Column(modifier.fillMaxWidth()) {
            ua.olex.family.ConnectedChoice(listOf("Alerts", "Targets"), tab, { tab = it }, Modifier.padding(bottom = 8.dp))
            androidx.compose.foundation.lazy.LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (tab == 0) {
                    item {
                        PillField(search, { search = it }, "Find a town or hromada", androidx.compose.ui.text.input.ImeAction.Search, Modifier.padding(bottom = 8.dp))
                    }
                    if (search.isNotBlank()) {
                        if (matches.isEmpty() && communities.isEmpty()) item { Text("No matching places", Modifier.padding(16.dp)) }
                        itemsIndexed(communities) { index, community ->
                            val centre = community.bounds.center
                            val area = remember(community) { map.at(centre.x, centre.y) }
                            FamilyRow(RowPlace(index == 0, index == communities.lastIndex), community.name,
                                listOfNotNull("Hromada", area?.let { oblastNames[it.uid] }).joinToString(" · ")) {
                                setMenuOpen(false)
                                onSelect("")
                                request = {
                                    val (s, off) = viewOf(community.bounds)
                                    if (still) { scale = s; offset = off } else animateTo(s, off)
                                }
                            }
                        }
                        itemsIndexed(matches) { index, town ->
                            val area = remember(town, map) { map.at(town.x, town.y) }
                            FamilyRow(RowPlace(index == 0, index == matches.lastIndex), town.name,
                                area?.let { oblastNames[it.uid] }) {
                                setMenuOpen(false)
                                onSelect(area?.key.orEmpty())
                                request = {
                                    val d = map.width * 0.05f
                                    val (s, off) = viewOf(Rect(town.x - d, town.y - d, town.x + d, town.y + d))
                                    if (still) { scale = s; offset = off } else animateTo(s, off)
                                }
                            }
                        }
                        return@LazyColumn
                    }
                    item {
                        ua.olex.family.SwitchRow(RowPlace.Alone, "Place names", "Oblasts, then towns as you zoom in", cityLabels) { enabled ->
                            cityLabels = enabled
                            mapPreferences.edit { putBoolean("cities", enabled) }
                        }
                    }

                    if (sorted.isEmpty()) item { Text("No active alerts reported.", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    // The same grouped rows as the targets, one group: the outer corners round, the joins tight.
                    itemsIndexed(sorted, key = { _, id -> id }) { i, id ->
                        val row = oblastLine(id)
                        FamilyRow(RowPlace(i == 0, i == sorted.lastIndex), row.title, row.summary, modifier = Modifier.padding(top = if (i == 0) 8.dp else 0.dp),
                            leading = { LevelDot(colours.levelOf(air, row.key), colours.edgeOf(air, row.key)) }) {
                            setMenuOpen(false); chooseOblast(id)
                        }
                    }
                } else {
                    item { ua.olex.family.SwitchRow(RowPlace.Alone, "Show targets", targetSource(threatsReadAt, threatChannels, now), showTargets) { onToggleTargets() } }
                    if (markers.isEmpty()) item { Text(if (air.states.values.none { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }) "No targets: no air alert anywhere." else "No current targets under an alert.",
                        style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    itemsIndexed(markers, key = { _, m -> m.threat.id }) { i, m ->
                        val t = m.threat
                        FamilyRow(RowPlace(i == 0, i == markers.lastIndex), targetTitle(m.mark, g), shortAge(t.at, now) + " · " + confidenceShort(m.mark),
                            modifier = Modifier.padding(top = if (i == 0) 8.dp else 0.dp),
                            leading = { ThreatGlyph(t.type, 24.dp, m.heading) }) {
                            setMenuOpen(false); chooseTarget(m)
                        }
                    }
                }
            }
        }
        return
    }
    // What a tap chose, said in a card under the map, where it hides nothing.
    val chosenDot = markers.firstOrNull { selected == "t:" + it.threat.id }
    val threat = chosenDot?.threat
    val chosenRaion = selected.substringAfter('/', "").takeIf { it.isNotEmpty() && !selected.startsWith("t:") }
    val chosenTitle = if (threat != null && chosenDot != null) targetTitle(chosenDot.mark, g) else if (threat != null) threat.type.label else if (chosenRaion != null) chosenRaion.raionShort() + " raion" else oblastNames[selected.substringBefore('/')]?.let { "$it oblast" } ?: selected
    val chosenSince = air.activeRaions?.get(selected)
    val causesHere = detail?.causesOf(selected).orEmpty()
    val hromadasHere = detail?.hromadas?.filter { it.raionKey == selected || (('/' !in selected) && it.raionKey.substringBefore('/') == selected) }.orEmpty()
    val groundHere = detail?.groundKinds?.get(selected).orEmpty()
    val extra = listOfNotNull(
        causesHere.takeIf { it.isNotEmpty() && chosenState == AirAlertState.ACTIVE }?.joinToString(", ", prefix = "For ") { it.label.lowercase() },
        groundHere.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label },
        hromadasHere.takeIf { it.isNotEmpty() }?.let { list -> list.take(2).joinToString(", ") { h -> hromadaName(h.name) + " (" + h.kinds.joinToString("/") { it.label.lowercase() } + ")" } + if (list.size > 2) " and ${list.size - 2} more" else "" },
    ).joinToString(". ")
    val chosenLine = if (threat != null && chosenDot != null) shortAge(threat.at, now).replaceFirstChar { it.uppercase() } + " · " + confidenceWords(chosenDot.mark) + "." +
        threat.text.dropWhile { !it.isLetter() && it != '"' }.replace('\n', ' ').let { if (it.isEmpty()) "" else " $it" }
        else if (chosenState == AirAlertState.ACTIVE) levelWord(air.levelOf(selected)) + (chosenSince?.let { " for ${Duration.between(it, now).words()}" } ?: "") + (if (extra.isEmpty()) "" else ". $extra")
        else look(chosenState).headline + (if (extra.isEmpty()) "" else ". $extra")
    val canMakeHome = chosenRaion != null && selected.substringBefore('/') == HOME_OBLAST && selected != homeKey
    val showChosen = selected.isNotEmpty() && (!selected.startsWith("t:") || threat != null)
    val makeHome: (@Composable () -> Unit)? = if (canMakeHome && chosenRaion != null) ({
        ua.olex.family.FamilyButton("My raion", { onMakeHome(chosenRaion) }, kind = ua.olex.family.ButtonKind.TEXT)
    }) else null
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // A choice on the map brings its card into view at the top of the list.
    LaunchedEffect(selected) { if (selected.isNotEmpty()) { if (still) listState.scrollToItem(0) else listState.animateScrollToItem(0) } }
    var legend by rememberSaveable { mutableStateOf(false) }
    if (legend) ua.olex.family.FamilyDialog("Map legend", { legend = false }, {
        androidx.compose.material3.TextButton(onClick = { legend = false }) { Text("Done") }
    }, {}) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Zoom in for hromada boundaries. Alert colours follow the reporting district or oblast.")
            Text("Boundaries: OCHA Ukraine, COD-AB · CC BY-IGO", style = MaterialTheme.typography.bodySmall)
            for ((label, fill) in listOf("Red level or level unspecified" to colours.alert,
                "Yellow level" to colours.yellow, "No alert reported" to colours.land, "No data" to colours.unknown)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(18.dp).background(fill, CircleShape))
                    Text(label)
                }
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
    // The card has the country's own shape, so the whole of Ukraine fills it with no empty sea above and below; the words go under it.
    Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().aspectRatio(map.width.toFloat() / map.height)) {
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).onSizeChanged { measured ->
                box = measured
                if (!opened && measured.width > 0 && measured.height > 0) {
                    val (initialScale, initialOffset) = homeView()
                    scale = initialScale
                    offset = initialOffset
                    opened = true
                }
            }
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
                            val s = (scale * 2f).coerceAtMost(9f)
                            offset = clamp((o - tap) * (s / scale) + tap, s); scale = s
                        },
                        onTap = { tap ->
                            val o = clamp(offset, scale); val total = base() * scale
                            val near = reportMarkers.minByOrNull { (it.at * total + o - tap).getDistance() }
                            if (near != null && (near.at * total + o - tap).getDistance() < 24 * density) {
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
                    AirAlertState.ACTIVE -> colours.levelOf(air, outline.key).copy(alpha = pulse)
                    AirAlertState.PARTIAL -> colours.levelOf(air, outline.key).copy(alpha = 0.55f)
                    AirAlertState.NO_ALERT_REPORTED -> colours.land
                    AirAlertState.UNKNOWN -> colours.unknown
                }
                withTransform({ translate(o.x, o.y); scale(total, total, Offset.Zero) }) {
                    map.oblasts.forEachIndexed { i, ob -> drawPath(g.oblastPaths[i], if (g.hasRaions(ob.uid)) colours.land else fill(ob)) }
                    // Raion seams are for reading a place, not for the first look: faint over the whole country, clearer as you zoom in.
                    val seam = 0.3f + 0.7f * ((scale - 1f) / 2.5f).coerceIn(0f, 1f)
                    map.raions.forEachIndexed { i, r ->
                        if (air.stateOf(r.key) != AirAlertState.ACTIVE) {
                            drawPath(g.raionPaths[i], fill(r))
                            drawPath(g.raionPaths[i], colours.raionLine.copy(alpha = colours.raionLine.alpha * seam), style = Stroke(width = 0.7.dp.toPx() / total, join = StrokeJoin.Round))
                        }
                    }
                    // An alert is one shape, not a mesh of raions: every alert area is outlined wide, then filled over its own neighbours,
                    // so only the outer edge of the whole stays and the seams inside vanish.
                    val edge = 1.4.dp.toPx() / total
                    val active = map.raions.indices.filter { air.stateOf(map.raions[it].key) == AirAlertState.ACTIVE }
                    val whole = map.oblasts.indices.filter { !g.hasRaions(map.oblasts[it].uid) && air.stateOf(map.oblasts[it].key) == AirAlertState.ACTIVE }
                    active.forEach { drawPath(g.raionPaths[it], colours.edgeOf(air, map.raions[it].key).copy(alpha = 0.8f), style = Stroke(width = edge * 2, join = StrokeJoin.Round)) }
                    whole.forEach { drawPath(g.oblastPaths[it], colours.edgeOf(air, map.oblasts[it].key).copy(alpha = 0.8f), style = Stroke(width = edge * 2, join = StrokeJoin.Round)) }
                    active.forEach { drawPath(g.raionPaths[it], colours.levelOf(air, map.raions[it].key).over(colours.land, pulse)) }
                    whole.forEach { drawPath(g.oblastPaths[it], colours.levelOf(air, map.oblasts[it].key).over(colours.land, pulse)) }
                    // alerts.in.ua (with the owner's token): a hromada under alert is a disc at its centre, the raion around it stays as it is;
                    // a hromada with no known centre tints its raion lightly. An alert that is not an air raid (shelling, street fighting) is
                    // hatched, so it never reads as an air raid and never by colour alone.
                    detail?.let { d ->
                        val hatchStep = 5.dp.toPx() / total; val hatchWidth = 1.dp.toPx() / total
                        for ((key, kinds) in d.groundKinds) if (kinds.isNotEmpty()) {
                            val paths = if ('/' in key) map.raions.indices.filter { map.raions[it].key == key }.map { g.raionPaths[it] } else map.oblasts.indices.filter { map.oblasts[it].key == key }.map { g.oblastPaths[it] }
                            paths.forEach { hatch(it, colours.alertEdge.copy(alpha = 0.7f), hatchStep, hatchWidth) }
                        }
                        for (h in d.hromadas) {
                            val raionActive = air.stateOf(h.raionKey) == AirAlertState.ACTIVE
                            val onlyAir = h.kinds == setOf(ua.olex.alerts.model.AlertKind.AIR)
                            if (raionActive && onlyAir) continue
                            val fillColour = colours.alertFill(h.level)
                            val lon = h.lon; val lat = h.lat
                            if (lon == null || lat == null) {
                                if (!raionActive) map.raions.indices.filter { map.raions[it].key == h.raionKey }.forEach { drawPath(g.raionPaths[it], fillColour.over(colours.land, 0.4f)) }
                                continue
                            }
                            val (hx, hy) = map.project(lon, lat)
                            val disc = Path().apply { addOval(Rect(Offset(hx, hy), 6f * map.unitsPerKm)) }
                            if (h.kinds.contains(ua.olex.alerts.model.AlertKind.AIR) || !raionActive) drawPath(disc, fillColour.over(colours.land, pulse))
                            drawPath(disc, colours.alertEdge.copy(alpha = 0.8f), style = Stroke(width = edge, join = StrokeJoin.Round))
                            if (!onlyAir) hatch(disc, colours.alertEdge.copy(alpha = 0.75f), hatchStep, hatchWidth)
                        }
                    }
                    // OCHA hromada boundaries once zoomed in, thin, only those in view.
                    if (scale >= 5f) {
                        val visible = Rect(-o.x / total, -o.y / total, (box.width - o.x) / total, (box.height - o.y) / total)
                        val stroke = Stroke(width = 0.65.dp.toPx() / total)
                        for (community in g.hromadas) if (community.bounds.overlaps(visible)) {
                            drawPath(community.outline, colours.ink.copy(alpha = 0.46f), style = stroke)
                        }
                    }
                    map.oblasts.forEachIndexed { i, ob ->
                        drawPath(g.oblastPaths[i], colours.oblastLine.copy(alpha = 0.75f), style = Stroke(width = 1.05.dp.toPx() / total, join = StrokeJoin.Round))
                    }
                    // The selected area: a white halo under a dark line, like a sticker.
                    val chosen = if (selected.isEmpty()) emptyList() else if ('/' in selected) map.raions.indices.filter { map.raions[it].key == selected }.map { g.raionPaths[it] }
                    else map.oblasts.indices.filter { map.oblasts[it].key == selected }.map { g.oblastPaths[it] }
                    chosen.forEach {
                        drawPath(it, colours.halo, style = Stroke(width = 3.4.dp.toPx() / total, join = StrokeJoin.Round))
                        drawPath(it, colours.ink, style = Stroke(width = 1.5.dp.toPx() / total, join = StrokeJoin.Round))
                    }
                }
                // Cities and towns, not raions: the capitals of oblasts at the default zoom, raion capitals once zoomed, then every town a hromada is named after.
                // A name never sits on another or under the controls, and each has a halo so it reads on any fill.
                val tierShown = if (scale >= 9f) 3 else if (scale >= 6f) 2 else if (scale >= 1.5f) 1 else 0
                val taken = arrayListOf(
                    Rect(0f, size.height - 62 * density, 146 * density, size.height),
                    Rect(size.width - 62 * density, size.height - 62 * density, size.width, size.height),
                )
                g.centres[homeKey]?.let { c -> val r = 10 * density; val hp = Offset(c.x * total + o.x, c.y * total + o.y); taken += Rect(hp.x - r, hp.y - r, hp.x + r, hp.y + r) }
                // A target sits over its place: names keep clear of it (and of the shaded circle a region target draws).
                for (m in reportMarkers) { val tip = m.at * total + o; val r = (if (m.region) 22 else 14) * density; taken += Rect(tip.x - r, tip.y - r, tip.x + r, tip.y + r) }
                // The whole country: oblasts by name, small and quiet (towns take over once zoomed). Off by default, like the towns: the owner
                // wants a clean map of shapes and alerts; the oblast is named in the card when tapped.
                if (cityLabels && tierShown == 0) for ((uid, name) in oblastNames) {
                    if (uid == "31" || uid == "30") continue
                    val c = g.centres[uid] ?: continue
                    val p = Offset(c.x * total + o.x, c.y * total + o.y)
                    // On an oblast filled by its alert the name turns white on a halo of the fill's own deep shade, as on Neptun; elsewhere it stays quiet ink.
                    val filled = air.stateOf(uid) == AirAlertState.ACTIVE
                    val ink = if (filled) Color.White else colours.ink.copy(alpha = 0.78f)
                    val halo = if (filled) androidx.compose.ui.graphics.lerp(colours.levelOf(air, uid), Color.Black, 0.62f) else colours.halo.copy(alpha = 0.85f)
                    val label = measurer.measure(name, TextStyle(color = ink, fontSize = 10.5f.div(mapFontScale).sp, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    // At the centre when it is free, else just above or below it (a target or the home dot often sits on the centre), else to the side.
                    val w = label.size.width.toFloat(); val h = label.size.height.toFloat()
                    val rect = listOf(Offset(0f, 0f), Offset(0f, -h), Offset(0f, h), Offset(0f, -1.6f * h), Offset(0f, 1.6f * h), Offset(w * 0.4f, 0f), Offset(-w * 0.4f, 0f))
                        .map { d -> Rect(p.x + d.x - w / 2f, p.y + d.y - h / 2f, p.x + d.x + w / 2f, p.y + d.y + h / 2f) }
                        .firstOrNull { r -> r.left >= 4 && r.right <= size.width - 4 && taken.none { it.overlaps(r) } } ?: continue
                    taken += rect
                    val edge = measurer.measure(name, TextStyle(color = halo, fontSize = 10.5f.div(mapFontScale).sp, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    val spread = 1.2f * density / 2.6f
                    for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(edge, topLeft = Offset(rect.left + dx * spread, rect.top + dy * spread))
                    drawText(label, topLeft = rect.topLeft)
                }
                if (cityLabels) for (town in townOrder) {
                    if (town.tier > tierShown) break
                    val p = Offset(town.x * total + o.x, town.y * total + o.y)
                    if (p.x < 8 || p.y < 8 || p.x > size.width - 8 || p.y > size.height - 8) continue
                    val big = town.tier == 1
                    val fontSize = (if (big) 12f else 11f).div(mapFontScale).sp
                    val fill = measurer.measure(town.name, TextStyle(color = colours.ink, fontSize = fontSize, fontWeight = if (big) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    val dot = if (big) 3.dp.toPx() else 2.dp.toPx()
                    // To the right of the dot, or to the left when the name would run off the map.
                    val right = Rect(p.x + dot + 2, p.y - fill.size.height / 2f - 2, p.x + dot + 2 + fill.size.width + 6, p.y + fill.size.height / 2f + 2)
                    val left = Rect(p.x - dot - 2 - fill.size.width - 6, right.top, p.x - dot - 2, right.bottom)
                    val rect = listOf(right, left).firstOrNull { it.left >= 4 && it.right <= size.width - 4 && it.top >= 4 && it.bottom <= size.height - 4 && taken.none { t -> t.overlaps(it) } } ?: continue
                    taken += rect
                    drawCircle(colours.halo, dot + 1.5.dp.toPx(), p); drawCircle(colours.ink, dot, p)
                    // A halo from the same text shifted a pixel and a half every way: reliable on every renderer, unlike stroked text.
                    val edge = measurer.measure(town.name, TextStyle(color = colours.halo, fontSize = fontSize, fontWeight = if (big) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    val spread = 1.5f * density / 2.6f
                    for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(edge, topLeft = Offset(rect.left + 3 + dx * spread, rect.top + 2 + dy * spread))
                    drawText(fill, topLeft = Offset(rect.left + 3, rect.top + 2))
                }
                // Targets: the kind's silhouette turned to its heading, in ink on a halo so it reads on any fill. A moving target older than a
                // few minutes carries the circle of where it can be by now; one that heads somewhere named draws a dashed line to it.
                // An unconfirmed report is faint, and every mark fades with age.
                val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                for (d in reportMarkers) {
                    val m = d.mark
                    val c = d.at * total + o
                    val alpha = m.fade * when (m.confidence) { ua.olex.alerts.model.Confidence.CONFIRMED -> 1f; ua.olex.alerts.model.Confidence.LIKELY -> 0.9f; ua.olex.alerts.model.Confidence.UNVERIFIED -> 0.5f }
                    val ink = colours.ink.copy(alpha = alpha)
                    if (m.radiusKm >= 8) {
                        val rr = (m.radiusKm * map.unitsPerKm * total).toFloat()
                        drawCircle(colours.ink.copy(alpha = 0.06f * alpha), rr, c)
                        drawCircle(colours.ink.copy(alpha = 0.3f * alpha), rr, c, style = Stroke(1.dp.toPx(), pathEffect = dash))
                    }
                    // Where the channels placed it before: a faint dotted path into the mark, so its course reads at a glance.
                    m.threat.relay?.trail?.takeIf { it.size >= 2 }?.let { trail ->
                        val path = Path()
                        trail.forEachIndexed { k, (lon, lat) ->
                            val (x, y) = map.project(lon, lat)
                            val p = Offset(x, y) * total + o
                            if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                        }
                        path.lineTo(c.x, c.y)
                        drawPath(path, ink.copy(alpha = 0.45f * alpha), style = Stroke(1.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))))
                    }
                    d.towards?.let { t ->
                        val tp = t * total + o
                        drawLine(ink.copy(alpha = 0.7f * alpha), c, tp, 1.5.dp.toPx(), pathEffect = dash)
                        drawCircle(ink.copy(alpha = 0.7f * alpha), 2.5.dp.toPx(), tp)
                    }
                    if (selected == "t:" + m.threat.id) drawCircle(cs.primary, 17.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                    drawThreat(m.threat.type, c, 11.dp.toPx(), d.heading, ink, colours.halo.copy(alpha = alpha))
                    // A group: how many, small at the mark's lower right, on a halo like the names.
                    m.threat.relay?.count?.takeIf { it > 1 }?.let { n ->
                        val style = TextStyle(color = ink, fontSize = 10f.div(mapFontScale).sp, fontWeight = FontWeight.SemiBold)
                        val label = measurer.measure(n.toString(), style, maxLines = 1)
                        val at = Offset(c.x + 7.dp.toPx(), c.y + 3.dp.toPx())
                        val edge = measurer.measure(n.toString(), style.copy(color = colours.halo.copy(alpha = alpha)), maxLines = 1)
                        val spread = 1.3f * density / 2.6f
                        for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(edge, topLeft = Offset(at.x + dx * spread, at.y + dy * spread))
                        drawText(label, topLeft = at)
                    }
                }
                // The owner's place: a ring and a dot at the centre of the raion.
                g.centres[homeKey]?.let { c ->
                    val p = Offset(c.x * total + o.x, c.y * total + o.y)
                    drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(cs.primary, 4.2.dp.toPx(), p)
                }
            }
            // Two round buttons in the corner: the menu (what is under alert, which targets), and the view (around home, and back to the whole country).
            // Bottom left, over Moldova and Romania: the emptiest corner of the whole country now that the map fills the card, where the top right
            // hid the north-east border that most targets cross. It is nearer the thumb too.
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapButton(Glyph.VIEW_LIST, "Alerts and reports") { setMenuOpen(true) }
                MapButton(if (scale > 1.5f) Glyph.FULLSCREEN else Glyph.LOCATION_ON, if (scale > 1.5f) "Show all of Ukraine" else "Zoom to my area") {
                    request = { if (scale > 1.5f) animateTo(1f, clamp(Offset.Zero, 1f)) else homeView().let { (s, off) -> animateTo(s, off) } }
                }
            }
            // The legend (and the OCHA boundary credit) on its own in the other bottom corner, over the Sea of Azov at the overview.
            MapButton(Glyph.INFO, "Map legend", Modifier.align(Alignment.BottomEnd).padding(12.dp)) { legend = true }
        }
    }
    // Under the map, what it shows in words: the chosen area first, then every oblast under alert, then the targets. A tap on a row flies the map there.
    val news = under.sortedBy { oblastNames[it] }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (showChosen) item(key = "chosen") {
            val active = chosenState == AirAlertState.ACTIVE || chosenState == AirAlertState.PARTIAL
            // An oblast takes the dot its row in the list has (its loudest raion), so a yellow oblast is not red here.
            val dotKey = if ('/' in selected) selected else oblastLine(selected).key
            // Two lines for every choice, so the list under it stays put whichever area or target was tapped; a tap on the card shows the
            // whole of a long report and another folds it back.
            var unfolded by remember(selected) { mutableStateOf(false) }
            ChosenCard(chosenTitle, chosenLine, unfolded, { unfolded = !unfolded }, leading = {
                if (threat != null) ThreatGlyph(threat.type, 24.dp, chosenDot?.heading)
                else LevelDot(if (active) colours.levelOf(air, dotKey) else if (chosenState == AirAlertState.UNKNOWN) colours.unknown else colours.land,
                    if (active) colours.edgeOf(air, dotKey) else colours.oblastLine)
            }, action = makeHome)
        }
        item(key = "under") { ua.olex.family.GroupTitle("Under alert") }
        if (news.isEmpty()) item(key = "calm") {
            FamilyRow(RowPlace.Alone, "No air alerts", "No oblast reports one")
        } else {
            itemsIndexed(news, key = { _, id -> "u$id" }) { i, id ->
                val row = oblastLine(id)
                FamilyRow(RowPlace(i == 0, i == news.lastIndex), row.title, row.summary,
                    leading = { LevelDot(colours.levelOf(air, row.key), colours.edgeOf(air, row.key)) }) { chooseOblast(id) }
            }
        }
        item(key = "targets") { ua.olex.family.GroupTitle("Targets") }
        when {
            !showTargets -> item(key = "targets-off") {
                FamilyRow(RowPlace.Alone, "Targets hidden", "Turn them on in Map details", leading = { ua.olex.family.EntryIcon(Glyph.VIEW_LIST) }) { tab = 1; setMenuOpen(true) }
            }
            markers.isEmpty() -> item(key = "targets-none") {
                FamilyRow(RowPlace.Alone, "No targets", targetSource(threatsReadAt, threatChannels, now))
            }
            else -> itemsIndexed(markers, key = { _, m -> "t" + m.threat.id }) { i, m ->
                FamilyRow(RowPlace(i == 0, i == markers.lastIndex), targetTitle(m.mark, g), shortAge(m.threat.at, now) + " · " + confidenceShort(m.mark),
                    leading = { ThreatGlyph(m.threat.type, 24.dp, m.heading) }) { chooseTarget(m) }
            }
        }
    }
    }
}

/** How the card names an alert by its level. */
private fun levelWord(level: ua.olex.alerts.model.AirAlertLevel?): String = when (level) {
    ua.olex.alerts.model.AirAlertLevel.RED -> "Red level alert"
    ua.olex.alerts.model.AirAlertLevel.YELLOW -> "Yellow level alert"
    null -> "Alert"
}

/** "4 min ago": how old a report is, in a list row and in the card of a chosen target. */
private fun shortAge(at: Instant, now: Instant): String = if (at > now) at.checkedAt(now) else Duration.between(at, now).words() + " ago"

/**
 * The owner's raion on top of the map, in the tone the Now card uses for the same state ([homeTone]): red while the alert is theirs, amber
 * while it is elsewhere in the oblast, green when calm, neutral when the reading is old or unknown. The symbol differs too, and the text.
 */
@Composable
private fun HomeStatus(title: String, summary: String, glyph: Glyph, paper: Color, ink: Color, mark: Color, still: Boolean) {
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
private fun ChosenCard(title: String, line: String, unfolded: Boolean, onToggle: () -> Unit, leading: @Composable () -> Unit, action: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onToggle, color = cs.secondaryContainer, shape = RoundedCornerShape(ua.olex.family.UiTokens.rowOuterCorner), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = ua.olex.family.UiTokens.rowMinHeight).padding(start = 16.dp, end = if (action != null) 8.dp else 16.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            leading()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium), color = cs.onSecondaryContainer, maxLines = 1)
                Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onSecondaryContainer, minLines = 2, maxLines = if (unfolded) Int.MAX_VALUE else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            action?.invoke()
        }
    }
}

@Composable
private fun MapButton(glyph: Glyph, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f), shadowElevation = 2.dp,
        modifier = modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) { ua.olex.family.Symbol(glyph, size = 22.dp) }
    }
}

/** Credit for a picture drawn from the oblast fallback, which is alerts.in.ua's own feed. */
private val AirSnapshot.mapAttribution: String?
    get() = if (activeRaions == null) "https://alerts.in.ua" else null

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** The picture for sharing: the map as it is now. */
/** [alertsInUa]: alerts.in.ua's list was read with the map, so its alerts may be on it and its volunteers are credited (their terms, 7.1). */
internal fun mapCard(map: UkraineMap, air: AirSnapshot, now: Instant, alertsInUa: Boolean = false): ShareCard.Map {
    val fills = buildList {
        fun shape(o: ua.olex.alerts.model.MapOutline, state: AirAlertState, raion: Boolean) =
            ShareCard.Map.Shape(o.xs, o.ys, state, raion, air.levelOf(o.key))
        map.oblasts.forEach { o -> add(shape(o, if (air.activeRaions == null || map.raions.none { it.uid == o.uid }) air.stateOf(o.key) else AirAlertState.NO_ALERT_REPORTED, false)) }
        if (air.activeRaions != null) map.raions.forEach { o -> add(shape(o, air.stateOf(o.key), true)) }
    }
    // Count the civil alert states represented in this reading.
    val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys
    val checked = air.checkedAt.atZone(ua.olex.alerts.model.outageZone)
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))
    val count = under.size
    val provider = air.mapAttribution ?: ("Public regional feed" + if (alertsInUa) " and alerts.in.ua" else "")
    val age = if (Duration.between(air.checkedAt, now) > Duration.ofMinutes(4)) "Cached" else "Checked"
    val summary = when (count) { 0 -> "No oblast under alert"; 1 -> "1 oblast under alert"; else -> "$count oblasts under alert" }
    // A key for every colour the picture uses, so whoever gets it can read it without the app.
    val shown = fills.filter { it.state == AirAlertState.ACTIVE || it.state == AirAlertState.PARTIAL }
    val legend = buildList {
        val red = shown.filter { it.level != ua.olex.alerts.model.AirAlertLevel.YELLOW }
        if (red.isNotEmpty()) add(ShareCard.Map.Key(if (red.all { it.level == ua.olex.alerts.model.AirAlertLevel.RED }) "Red level" else "Red level or level unspecified", ua.olex.alerts.model.AirAlertLevel.RED))
        if (shown.any { it.level == ua.olex.alerts.model.AirAlertLevel.YELLOW }) add(ShareCard.Map.Key("Yellow level", ua.olex.alerts.model.AirAlertLevel.YELLOW))
        if (shown.any { it.state == AirAlertState.PARTIAL }) add(ShareCard.Map.Key("Part of an oblast", null, partial = true))
    }
    return ShareCard.Map("Air alerts in Ukraine", "$summary  ·  $age $checked\n$provider",
        map.width, map.height, fills, legend)
}
