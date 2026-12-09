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
private class Town(val tier: Int, val x: Float, val y: Float, val name: String)

private fun parseTowns(text: String, map: UkraineMap): List<Town> = text.lineSequence().mapNotNull { line ->
    val f = line.split('|')
    if (f.size < 4) return@mapNotNull null
    val at = map.project(f[1].toDouble(), f[2].toDouble())
    Town(f[0].toInt(), at.first, at.second, f[3])
}.toList()

private class MapGeometry(val map: UkraineMap, val hromadas: List<Hromada>, townsText: String = "") {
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
    val alert = cs.error
    val alertEdge = cs.onErrorContainer
    val yellow = cs.errorContainer
    val yellowEdge = cs.onErrorContainer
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
private fun Color.over(base: Color, alpha: Float): Color = androidx.compose.ui.graphics.lerp(base, this.copy(alpha = 1f), alpha)

/** A threat in map units: [points] in the order the post names them, [region] when the last one is only an oblast. */
private class ThreatMarker(val threat: Threat, val points: List<Offset>, val region: Boolean)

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
        CivilReplay(geometry?.map, { replay = false }, modifier)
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
    var showTargets by rememberSaveable { mutableStateOf(false) }
    // While the map is open the Air Force channel is read every 45 seconds; closed, nothing is fetched.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { actions.onRefreshThreats(); kotlinx.coroutines.delay(45_000) } } }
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
                actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now))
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
            val localStatus = if (started == null) status else "$status · since ${started.dayClock()}"
            ua.olex.family.FamilyGroup(null, listOf { place ->
                ua.olex.family.FamilyRow(place, home.raionShort() + " raion",
                    if (stale) "Last known: " + localStatus.replaceFirstChar { it.lowercase() } else localStatus,
                    leading = { ua.olex.family.Symbol(look.glyph) })
            })
        }
        if (g == null) return@PageScaffold
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        MapCard(g, air, state.schedule.now, colours, homeKey, selected, state.threats, state.threatsReadAt, showTargets, { showTargets = !showTargets }, actions.onRaion, showDetails, { detailsOpen = it }, Modifier.weight(1f).padding(bottom = 8.dp)) { selected = it }
    }
}

@Composable
private fun MapCard(g: MapGeometry, air: AirSnapshot, now: Instant, colours: MapColors, homeKey: String, selected: String, threats: List<Threat>, threatsReadAt: Instant?, showTargets: Boolean, onToggleTargets: () -> Unit, onMakeHome: (String) -> Unit, menuOpen: Boolean, setMenuOpen: (Boolean) -> Unit, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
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

    // The country is fitted inside the card with a margin; zoomed in, the map fills it and cannot be dragged away.
    fun base() = minOf(box.width * 0.98f / map.width, box.height * 0.98f / map.height)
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
    val markers = remember(threats, g, now.epochSecond / 60) {
        threats.filter { Duration.between(it.at, now).toMinutes() < it.type.minutes }.mapNotNull { t ->
            val points = t.points.mapNotNull { p ->
                val lon = p.lon; val lat = p.lat
                if (lon != null && lat != null) map.project(lon, lat).let { Offset(it.first, it.second) }
                else p.uid?.let { uid ->
                    val c = g.centres[uid]
                    val b = p.side
                    val r = g.oblastBounds(uid)
                    // "On the north of Chernihiv oblast": a little way from its middle toward that side, not at the middle.
                    if (c != null && b != null && r != null) Offset(c.x + Math.sin(Math.toRadians(b)).toFloat() * r.width * 0.27f, c.y - Math.cos(Math.toRadians(b)).toFloat() * r.height * 0.27f) else c
                }
            }
            if (points.isEmpty()) null else ThreatMarker(t, points, t.points.last().lon == null)
        }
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

    // Back closes what the map opened (the list, then the chosen area) before it leaves the screen.
    androidx.activity.compose.BackHandler(enabled = menuOpen || selected.isNotEmpty()) { if (menuOpen) setMenuOpen(false) else onSelect("") }
    val targetWords = if (showTargets) markers.take(5).joinToString(". ", prefix = if (markers.isEmpty()) "" else ". Published reports: ") { m ->
        m.threat.type.label + " near " + (m.threat.points.last().name.let { n -> if (m.threat.points.last().uid != null) n else ua.olex.alerts.model.Translit.latin(n) }) + ", " + Duration.between(m.threat.at, now).words() + " ago"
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
            ua.olex.family.ConnectedChoice(listOf("Alerts", "Reports"), tab, { tab = it }, Modifier.padding(bottom = 8.dp))
            androidx.compose.foundation.lazy.LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (tab == 0) {
                    item {
                        androidx.compose.material3.OutlinedTextField(search, { search = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find a town or hromada") })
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
                        ua.olex.family.SwitchRow(RowPlace.Alone, "City names", null, cityLabels) { enabled ->
                            cityLabels = enabled
                            mapPreferences.edit { putBoolean("cities", enabled) }
                        }
                    }

                    if (sorted.isEmpty()) item { Text("No active alerts reported.", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    itemsIndexed(sorted, key = { _, id -> id }) { _, id ->
                        val raions = air.activeRaions?.filterKeys { it.startsWith("$id/") }.orEmpty()
                        val all = map.raionNames(id).size
                        val since = raions.values.filterNotNull().minOrNull()
                        val whole = air.states[id] == AirAlertState.ACTIVE
                        val what = if (whole) "Whole oblast" else if (air.activeRaions == null || all == 0) "Districts unspecified" else "${raions.size} of $all raions"
                        // The oblast's dot takes its loudest level: one red raion makes the oblast red.
                        val loud = raions.keys.firstOrNull { air.levelOf(it) == ua.olex.alerts.model.AirAlertLevel.RED } ?: raions.keys.firstOrNull() ?: id
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(oblastNames[id] ?: id) },
                            supportingContent = { Text(listOfNotNull(air.levelOf(loud)?.let { levelWord(it).removeSuffix(" alert") }, what, since?.let { "for " + Duration.between(it, now).words() }).joinToString(", ")) },
                            leadingContent = { Box(Modifier.size(10.dp).clip(CircleShape).background(colours.levelOf(air, loud))) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                setMenuOpen(false)
                                onSelect(id)
                                request = { g.oblastBounds(id)?.let { b -> val (s, off) = viewOf(b); animateTo(s, off) } }
                            }
                        )
                    }
                } else {
                    item { ua.olex.family.SwitchRow(RowPlace.Alone, "Show report locations", threatsReadAt?.let { "Channel last read " + it.checkedAt(now) } ?: "Channel not read yet", showTargets) { onToggleTargets() } }
                    if (markers.isEmpty()) item { Text("No recent reports available.", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    itemsIndexed(markers, key = { _, m -> m.threat.id }) { i, m ->
                        val t = m.threat
                        val where = t.points.joinToString(" \u2192 ") { it.name }
                        FamilyRow(RowPlace(i == 0, i == markers.lastIndex), t.type.label, listOf(reportAge(t.at, now), where).filter { it.isNotBlank() }.joinToString(" · "),
                            modifier = Modifier.padding(top = if (i == 0) 8.dp else 0.dp),
                            leading = { ua.olex.family.Symbol(Glyph.HISTORY) }) {
                            setMenuOpen(false); onSelect("t:" + t.id)
                            request = { val p = m.points.last(); val d = map.width * 0.05f; val (s, off) = viewOf(Rect(p.x - d, p.y - d, p.x + d, p.y + d)); animateTo(s, off) }
                        }
                    }
                }
            }
        }
        return
    }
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
    Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = modifier.fillMaxWidth()) {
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
                            val near = reportMarkers.minByOrNull { (it.points.last() * total + o - tap).getDistance() }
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
                    Rect(size.width - 146 * density, 0f, size.width, 62 * density),
                )
                if (selected.isNotEmpty()) taken += Rect(0f, size.height - 78 * density, size.width * 0.74f, size.height)
                g.centres[homeKey]?.let { c -> val r = 10 * density; val hp = Offset(c.x * total + o.x, c.y * total + o.y); taken += Rect(hp.x - r, hp.y - r, hp.x + r, hp.y + r) }
                // A target sits over its place: names keep clear of it (and of the shaded circle a region target draws).
                for (m in reportMarkers) { val tip = m.points.last() * total + o; val r = (if (m.region) 22 else 14) * density; taken += Rect(tip.x - r, tip.y - r, tip.x + r, tip.y + r) }
                // The whole country: oblasts by name, small and quiet, so the map reads at a glance before it is zoomed (towns take over from there).
                if (tierShown == 0) for ((uid, name) in oblastNames) {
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
                // A clock denotes the place named in a past publication.
                for (m in reportMarkers) {
                    val position = m.points.last() * total + o
                    drawCircle(cs.surface, 9.dp.toPx(), position)
                    drawCircle(cs.onSurfaceVariant, 8.dp.toPx(), position, style = Stroke(1.5.dp.toPx()))
                    drawLine(cs.onSurfaceVariant, position, position + Offset(0f, -4.dp.toPx()), 1.5.dp.toPx())
                    drawLine(cs.onSurfaceVariant, position, position + Offset(3.dp.toPx(), 2.dp.toPx()), 1.5.dp.toPx())
                }
                // The owner's place: a ring and a dot at the centre of the raion.
                g.centres[homeKey]?.let { c ->
                    val p = Offset(c.x * total + o.x, c.y * total + o.y)
                    drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(cs.primary, 4.2.dp.toPx(), p)
                }
            }
            // Two round buttons in the corner: the menu (what is under alert, which targets), and the view (around home, and back to the whole country).
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapButton(Glyph.INFO, "Map legend") { legend = true }
                MapButton(Glyph.VIEW_LIST, "Alerts and reports") { setMenuOpen(true) }
                MapButton(if (scale > 1.5f) Glyph.FULLSCREEN else Glyph.LOCATION_ON, if (scale > 1.5f) "Show all of Ukraine" else "Zoom to my area") {
                    request = { if (scale > 1.5f) animateTo(1f, clamp(Offset.Zero, 1f)) else homeView().let { (s, off) -> animateTo(s, off) } }
                }
            }
            val threat = markers.firstOrNull { selected == "t:" + it.threat.id }?.threat
            val raion = selected.substringAfter('/', "").takeIf { it.isNotEmpty() && !selected.startsWith("t:") }
            val title = if (threat != null) threat.type.label + " report" else if (raion != null) raion.raionShort() + " raion" else oblastNames[selected.substringBefore('/')]?.let { "$it oblast" } ?: selected
            val since = air.activeRaions?.get(selected)
            val line = if (threat != null) reportAge(threat.at, now) + ". " + threat.text.dropWhile { !it.isLetter() && it != '"' }
                else if (chosenState == AirAlertState.ACTIVE) levelWord(air.levelOf(selected)) + (since?.let { " for ${Duration.between(it, now).words()}" } ?: "") else look(chosenState).headline
            val canMakeHome = raion != null && selected.substringBefore('/') == HOME_OBLAST && selected != homeKey
            // The foot of the map is empty until something is chosen: then one card says what it is. The list lives behind the menu button.
            if (selected.isNotEmpty() && (!selected.startsWith("t:") || threat != null)) Surface(color = cs.surface.copy(alpha = 0.96f), shape = RoundedCornerShape(20.dp), shadowElevation = 2.dp, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, end = if (canMakeHome) 6.dp else 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (threat != null) ua.olex.family.Symbol(Glyph.HISTORY)
                    else Box(Modifier.size(10.dp).clip(CircleShape).background(if (chosenState == AirAlertState.ACTIVE || chosenState == AirAlertState.PARTIAL) colours.levelOf(air, selected) else if (chosenState == AirAlertState.UNKNOWN) colours.unknown else colours.oblastLine))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(line, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2)
                    }
                    if (canMakeHome) androidx.compose.material3.TextButton(onClick = { onMakeHome(raion!!) }) { Text("My raion") }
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

/** Eight points of the compass for a heading in degrees clockwise from north. */
private fun reportAge(at: Instant, now: Instant): String = if (at > now) "Published " + at.checkedAt(now) else "Published " + Duration.between(at, now).words() + " ago"

@Composable
private fun MapButton(glyph: Glyph, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f), shadowElevation = 2.dp,
        modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) { ua.olex.family.Symbol(glyph, size = 22.dp) }
    }
}

private val AirSnapshot.mapAttribution: String?
    get() = if (activeRaions == null) "https://alerts.in.ua" else null

internal fun mapCard(map: UkraineMap, air: AirSnapshot, now: Instant): ShareCard.Map {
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
    val provider = air.mapAttribution ?: "Public regional feed"
    val age = if (Duration.between(air.checkedAt, now) > Duration.ofMinutes(4)) "Cached" else "Checked"
    val summary = if (count == 1) "1 oblast reporting" else "$count oblasts reporting"
    return ShareCard.Map("Air alerts in Ukraine", "$summary  ·  $age $checked\n$provider",
        map.width, map.height, fills)
}
