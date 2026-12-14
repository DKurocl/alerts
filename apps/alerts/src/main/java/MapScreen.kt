package ua.olex.alerts

import androidx.core.content.edit
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.focusRequester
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
    val detail = state.detail?.takeIf {
        Duration.between(it.checkedAt, state.schedule.now) in Duration.ofMinutes(-2)..Duration.ofMinutes(5)
    }
    val home = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val homeKey = "$HOME_OBLAST/$home"
    val stale = state.hasCachedAir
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
    val credit = if (detail != null || air?.mapAttribution != null) "alerts.in.ua" else null
    val checked = air?.let {
        val time = it.checkedAt.checkedAt(state.schedule.now)
        when {
            stale -> "Last checked $time"
            showDetails -> null
            else -> "Alerts checked $time"
        }
    }
    val caption = listOfNotNull(checked, credit).joinToString(" · ").ifEmpty { null }
    val expanded = LocalDensity.current.fontScale > 1.3f || stale ||
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width < 380 * LocalDensity.current.density
    PageScaffold(if (showDetails) "Map details" else "Map", onBack = if (showDetails) ({ detailsOpen = false }) else null, modifier = modifier, bottomBar = bottomBar, scroll = air == null,
        subtitle = if (expanded) null else caption, actions = {
        if (showDetails) return@PageScaffold
        if (air != null) HeaderAction(Glyph.SHARE, "Share the map as a picture", {
            shareScope.launch {
                val g = geometry ?: withContext(Dispatchers.Default) { CivilMapGeometry.load(context.assets) }
                actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now,
                    alertsInUa = detail != null, cached = stale))
            }
        })
        HeaderAction(Glyph.INSIGHTS, "Alert history", onHistory)
        HeaderAction(Glyph.HISTORY, "Map replay", { replay = true })
    }) {
        val g = geometry
        if (expanded && caption != null) Text(caption, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        if (air == null) {
            EmptyState(Glyph.MAP, "No alert data yet",
                if (state.airStatus == ua.olex.alerts.data.SourceStatus.UNAVAILABLE) "Regional source unavailable." else airProblem(state.airStatus, null, state.schedule.now, state.schedule.settings?.mode)
                    ?: "Waiting for a regional update.",
                action = if (state.airStatus == ua.olex.alerts.data.SourceStatus.CHECKING) null else "Retry", onAction = actions.onRefreshAir)
            return@PageScaffold
        }
        if (!showDetails) air.home(home).let { local ->
            val look = look(local)
            val status = when {
                local == AirAlertState.PARTIAL -> "Alert elsewhere in the oblast"
                air.activeRaions == null && air.states[HOME_OBLAST] == AirAlertState.PARTIAL -> "Alert in the oblast, district unknown"
                local == AirAlertState.ACTIVE -> homeHeadline(air, home)
                else -> look.headline
            }
            val started = air.activeRaions?.get(homeKey)?.takeIf { local == AirAlertState.ACTIVE && it <= air.checkedAt }
            val localStatus = if (started == null) status else "$status · since ${started.checkedAt(state.schedule.now)}"
            val tone = state.homeTone(local)
            val ink = tone?.ink ?: MaterialTheme.colorScheme.onSecondaryContainer
            HomeStatus("Home · " + home.raionShort() + " raion", if (stale) "Last known: " + localStatus.replaceFirstChar { it.lowercase() } else localStatus,
                if (stale) Glyph.HISTORY else look.glyph, tone?.paper ?: MaterialTheme.colorScheme.secondaryContainer, ink, tone?.accent ?: ink,
                ua.olex.family.LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current)
        }
        if (g == null) return@PageScaffold
        val scheme = MaterialTheme.colorScheme
        val colours = remember(scheme) { MapColors(scheme) }
        MapCard(g, air, state.schedule.now, colours, homeKey, selected, state.threats, state.threatsReadAt, state.threatChannels, state.relayDown, showTargets, { showTargets = !showTargets; targetPreferences.edit { putBoolean("targets", showTargets) } }, actions.onRaion, showDetails, { detailsOpen = it }, Modifier.weight(1f).padding(bottom = 8.dp),
            onOpenSource = actions.onOpenUrl, airKnown = !stale, detail = detail, standDowns = state.standDowns) { selected = it }
    }
}

@Composable
internal fun MapLegendContent(colours: MapColors) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, fill) in listOf(
            "Red or unspecified level" to colours.alert,
            "Yellow level" to colours.yellow,
            "No alert reported" to colours.land,
            "No data" to colours.unknown,
        )) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(18.dp).background(fill, CircleShape)
                    .border(1.dp, if (fill == colours.land) scheme.outline else fill, CircleShape))
                Text(label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            }
        }
        Text("Zoom in for hromadas. Colours show district or oblast alerts.", style = MaterialTheme.typography.bodySmall)
        Text("Reports may overlap. A marker can disappear while the outcome is unknown.", style = MaterialTheme.typography.bodySmall)
        Text("OCHA Ukraine · COD-AB · CC BY-IGO", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MapCard(g: MapGeometry, air: AirSnapshot, now: Instant, colours: MapColors, homeKey: String, selected: String, threats: List<Threat>, threatsReadAt: Instant?, threatChannels: Pair<Int, Int>?, relayDown: Boolean, showTargets: Boolean, onToggleTargets: () -> Unit, onMakeHome: (String) -> Unit, menuOpen: Boolean, setMenuOpen: (Boolean) -> Unit, modifier: Modifier = Modifier,
    onOpenSource: (String) -> Unit, airKnown: Boolean = true, detail: ua.olex.alerts.model.AlertDetail? = null, standDowns: List<ua.olex.alerts.model.StandDown> = emptyList(), updateSelection: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val density = LocalDensity.current.density
    // Measure place names at the requested text size. Keep only labels that fit.
    val measurer = rememberTextMeasurer()
    val map = g.map
    // The owner's neighbourhood is named first, so a far city never takes the place of the nearest one.
    val townOrder = remember(g, homeKey) {
        val home = g.centres[homeKey]
        g.towns.sortedWith(compareBy({ it.tier }, { t -> home?.let { (it.x - t.x) * (it.x - t.x) + (it.y - t.y) * (it.y - t.y) } ?: 0f }))
    }
    var selectedTown by rememberSaveable { mutableIntStateOf(-1) }
    var selectedCommunity by rememberSaveable { mutableIntStateOf(-1) }
    val town = g.towns.getOrNull(selectedTown)
    val community = g.hromadas.getOrNull(selectedCommunity)
    fun onSelect(key: String) {
        selectedTown = -1
        selectedCommunity = -1
        updateSelection(key)
    }
    fun townBounds(t: Town): Rect {
        val d = map.width * 0.05f
        return Rect(t.x - d, t.y - d, t.x + d, t.y + d)
    }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val mapPreferences = remember(appContext) { appContext.getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE) }
    var cityLabels by remember { mutableStateOf(mapPreferences.getBoolean("cities", false)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoom = remember { Animatable(0f) }
    val zoomSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val still = ua.olex.family.LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current
    // An alert is a solid colour: a pulse would redraw the whole map every frame for nothing the edge and the list do not already say.
    val pulse = 0.92f
    val under = air.oblastsReportingAlerts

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
        zoom.snapTo(0f)
        if (still) {
            scale = s1
            offset = o1
            return
        }
        zoom.animateTo(1f, zoomSpec) {
            val progress = value.coerceIn(0f, 1f)
            scale = s0 + (s1 - s0) * progress
            offset = Offset(o0.x + (o1.x - o0.x) * progress, o0.y + (o1.y - o0.y) * progress)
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
        val length = start?.let { civilDuration(it, now) }
        return OblastLine(oblastNames[id] ?: id, listOfNotNull(level, what, length).joinToString(" · "), loud)
    }

    // Back closes what the map opened (the list, then the chosen area) before it leaves the screen.
    androidx.activity.compose.BackHandler(enabled = menuOpen || selected.isNotEmpty() || town != null || community != null) { if (menuOpen) setMenuOpen(false) else onSelect("") }
    val emptyReports = if (threatsReadAt == null) "Awaiting report data" else "No current reports to display"
    val targetWords = if (showTargets) markers.take(5).joinToString(". ", prefix = if (markers.isEmpty()) "" else ". Published reports: ") { m ->
        m.threat.type.label + (if (m.mark.approaching) " heading to " else " near ") + ua.olex.alerts.model.Translit.latin(m.mark.at.name) + ", reported " + Duration.between(m.threat.at, now).words() + " ago"
    } else ""
    val emptyAlerts = when {
        !airKnown -> "Current alert status unavailable"
        !air.hasFullCoverage -> "Incomplete alert data"
        else -> "No regional alerts reported"
    }
    val alertHeading = when {
        !airKnown -> "Last known alerts"
        under.isEmpty() && !air.hasFullCoverage -> "Coverage"
        else -> "Under alert"
    }
    val summary = if (under.isEmpty()) emptyAlerts + targetWords
        else "$alertHeading: ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}" + targetWords
    val chosenState = if (selected.startsWith("t:")) AirAlertState.NO_ALERT_REPORTED else air.stateOf(selected)
    var search by rememberSaveable { mutableStateOf("") }
    var focusSearch by remember { mutableStateOf(false) }
    fun openList(find: Boolean = false) {
        tab = 0
        if (!find) search = ""
        focusSearch = find
        setMenuOpen(true)
    }
    if (menuOpen) {
        val sorted = under.sortedBy { oblastNames[it] }
        val places = remember(g) {
            g.towns.mapIndexed { i, t -> PlaceHit(t.name, i, false) }.sortedBy { g.towns[it.index].tier } +
                g.hromadas.mapIndexed { i, h -> PlaceHit(h.name, i, true) }
        }
        val matches = remember(places, search) { findPlaces(places, search) }
        val results = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(tab, search) { results.scrollToItem(0) }
        Column(modifier.fillMaxWidth()) {
            ua.olex.family.ConnectedChoice(listOf("Alerts", "Reports"), tab, { tab = it }, Modifier.padding(bottom = 8.dp))
            if (tab == 0) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                PillField(search, { search = it }, "Find a town or hromada", androidx.compose.ui.text.input.ImeAction.Search,
                    Modifier.focusRequester(focus).padding(bottom = 8.dp))
                LaunchedEffect(focus) {
                    if (focusSearch) focus.requestFocus()
                    focusSearch = false
                }
            }
            androidx.compose.foundation.lazy.LazyColumn(state = results, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (tab == 0) {
                    if (search.isNotBlank()) {
                        if (matches.isEmpty()) item { Text("No matching places", Modifier.padding(16.dp)) }
                        itemsIndexed(matches) { index, place ->
                            val boundary = if (place.community) g.hromadas[place.index].bounds else townBounds(g.towns[place.index])
                            val area = remember(place, g) { map.at(boundary.center.x, boundary.center.y) }
                            val type = if (place.community) "Hromada" else "Town"
                            FamilyRow(RowPlace(index == 0, index == matches.lastIndex), place.name,
                                listOfNotNull(type, area?.let { oblastNames[it.uid] }).joinToString(" · ")) {
                                setMenuOpen(false)
                                selectedTown = if (place.community) -1 else place.index
                                selectedCommunity = if (place.community) place.index else -1
                                updateSelection(if (place.community) "" else area?.key.orEmpty())
                                request = {
                                    val (s, off) = viewOf(boundary)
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

                    if (sorted.isEmpty()) item { Text(emptyAlerts, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    // The same grouped rows as the targets, one group: the outer corners round, the joins tight.
                    itemsIndexed(sorted, key = { _, id -> id }) { i, id ->
                        val row = oblastLine(id)
                        FamilyRow(RowPlace(i == 0, i == sorted.lastIndex), row.title, row.summary, modifier = Modifier.padding(top = if (i == 0) 8.dp else 0.dp),
                            leading = { LevelDot(colours.levelOf(air, row.key), colours.edgeOf(air, row.key)) }) {
                            setMenuOpen(false); chooseOblast(id)
                        }
                    }
                    val regionalUrl = air.mapAttribution ?: REGIONAL_MAP
                    val showDetailSource = regionalUrl != ALERTS_IN_UA_MAP && detail != null
                    item(key = "regional-source") {
                        FamilyRow(RowPlace(true, !showDetailSource), "Open alert source",
                            regionalUrl.substringAfter("https://").trimEnd('/'), Modifier.padding(top = 8.dp),
                            trailing = { ua.olex.family.Symbol(Glyph.OPEN_IN_NEW) }) { onOpenSource(regionalUrl) }
                    }
                    if (showDetailSource) item(key = "detail-source") {
                        FamilyRow(RowPlace(false, true), "Open local alert source", "alerts.in.ua",
                            trailing = { ua.olex.family.Symbol(Glyph.OPEN_IN_NEW) }) { onOpenSource(ALERTS_IN_UA_MAP) }
                    }
                } else {
                    item { ua.olex.family.SwitchRow(RowPlace.Alone, "Show report markers", targetSource(threatsReadAt, threatChannels, now), showTargets) { onToggleTargets() } }
                    if (markers.isEmpty()) item { Text(emptyReports,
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
        // An oblast says what its row says (level, how much of it, how long); a raion its level and time; both add what alerts.in.ua knows,
        // and a calm raion names its oblast, so the card's second line is never empty.
        else if ('/' !in selected && (chosenState == AirAlertState.ACTIVE || chosenState == AirAlertState.PARTIAL) && selected in under)
            oblastLine(selected).summary.replaceFirstChar { it.uppercase() } + (if (extra.isEmpty()) "" else ". $extra")
        else if (chosenState == AirAlertState.ACTIVE) levelWord(air.levelOf(selected)) + (chosenSince?.let { " " + civilDuration(it, now) } ?: "") + (if (extra.isEmpty()) "" else ". $extra")
        else look(chosenState).headline + (if (extra.isEmpty()) "" else ". $extra") +
            (if ('/' in selected) oblastNames[selected.substringBefore('/')]?.let { " · $it oblast" } ?: "" else "")
    val canMakeHome = chosenRaion != null && selected.substringBefore('/') == HOME_OBLAST && selected != homeKey
    val showChosen = community != null || town != null ||
        (selected.isNotEmpty() && (!selected.startsWith("t:") || threat != null))
    val placeTitle = community?.let { it.name + " hromada" } ?: town?.name ?: chosenTitle
    val placeLine = when {
        community != null -> "Boundary only · See raion alerts"
        town != null && selected.isEmpty() -> "No raion data"
        threat != null -> chosenLine
        else -> listOfNotNull(if (airKnown) null else "Last known", if (town != null) chosenTitle else null, chosenLine).joinToString(" · ")
    }
    val makeHome: (@Composable () -> Unit)? = if (canMakeHome) ({
        ua.olex.family.FamilyButton("My raion", { onMakeHome(chosenRaion) }, kind = ua.olex.family.ButtonKind.TEXT)
    }) else null
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // A choice on the map brings its card into view at the top of the list.
    LaunchedEffect(selected, selectedTown, selectedCommunity) { if (showChosen) { if (still) listState.scrollToItem(0) else listState.animateScrollToItem(0) } }
    var legend by rememberSaveable { mutableStateOf(false) }
    if (legend) ua.olex.family.FamilyDialog("Map legend", { legend = false }, {
        ua.olex.family.FamilyButton("Done", { legend = false }, kind = ua.olex.family.ButtonKind.TEXT)
    }, {}) {
        MapLegendContent(colours)
    }
    Column(modifier.fillMaxWidth()) {
    Surface(color = colours.water, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight(if (LocalDensity.current.fontScale > 1.3f) 0.47f else 0.56f)) {
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).onSizeChanged { measured ->
                box = measured
                if (!opened && measured.width > 0 && measured.height > 0) {
                    val (initialScale, initialOffset) = (community?.bounds ?: town?.let(::townBounds))?.let(::viewOf) ?: homeView()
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
                    town?.let {
                        val centre = Offset(it.x, it.y)
                        drawCircle(colours.halo, 6.dp.toPx() / total, centre)
                        drawCircle(cs.primary, 4.dp.toPx() / total, centre)
                    }
                    val chosen = if (community != null) listOf(community.outline) else if (selected.isEmpty()) emptyList() else if ('/' in selected) map.raions.indices.filter { map.raions[it].key == selected }.map { g.raionPaths[it] }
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
                    val label = measurer.measure(name, TextStyle(color = ink, fontSize = 11.sp, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    // At the centre when it is free, else just above or below it (a target or the home dot often sits on the centre), else to the side.
                    val w = label.size.width.toFloat(); val h = label.size.height.toFloat()
                    val rect = listOf(Offset(0f, 0f), Offset(0f, -h), Offset(0f, h), Offset(0f, -1.6f * h), Offset(0f, 1.6f * h), Offset(w * 0.4f, 0f), Offset(-w * 0.4f, 0f))
                        .map { d -> Rect(p.x + d.x - w / 2f, p.y + d.y - h / 2f, p.x + d.x + w / 2f, p.y + d.y + h / 2f) }
                        .firstOrNull { r -> r.left >= 4 && r.right <= size.width - 4 && r.top >= 4 && r.bottom <= size.height - 4 && taken.none { it.overlaps(r) } } ?: continue
                    taken += rect
                    val edge = measurer.measure(name, TextStyle(color = halo, fontSize = 11.sp, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
                    val spread = 1.2f * density / 2.6f
                    for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(edge, topLeft = Offset(rect.left + dx * spread, rect.top + dy * spread))
                    drawText(label, topLeft = rect.topLeft)
                }
                if (cityLabels) for (town in townOrder) {
                    if (town.tier > tierShown) break
                    val p = Offset(town.x * total + o.x, town.y * total + o.y)
                    if (p.x < 8 || p.y < 8 || p.x > size.width - 8 || p.y > size.height - 8) continue
                    val big = town.tier == 1
                    val fontSize = if (big) 12.sp else 11.sp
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
                        val style = TextStyle(color = ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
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
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapButton(Glyph.SEARCH, "Search places") { openList(find = true) }
                MapButton(Glyph.VIEW_LIST, "Alerts and reports") { openList() }
                MapButton(if (scale > 1.5f) Glyph.FULLSCREEN else Glyph.LOCATION_ON, if (scale > 1.5f) "Show all of Ukraine" else "Zoom to my area") {
                    onSelect("")
                    request = { if (scale > 1.5f) animateTo(1f, clamp(Offset.Zero, 1f)) else homeView().let { (s, off) -> animateTo(s, off) } }
                }
            }
            // The legend (and the OCHA boundary credit) on its own in the other bottom corner, over the Sea of Azov at the overview.
            MapButton(Glyph.INFO, "Map legend", Modifier.align(Alignment.BottomEnd).padding(12.dp)) { legend = true }
        }
    }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (showChosen) item(key = "chosen") {
            val active = chosenState == AirAlertState.ACTIVE || chosenState == AirAlertState.PARTIAL
            // An oblast takes the dot its row in the list has (its loudest raion), so a yellow oblast is not red here.
            val dotKey = if (selected.isEmpty() || '/' in selected) selected else oblastLine(selected).key
            // Two lines for every choice, so the list under it stays put whichever area or target was tapped; a tap on the card shows the
            // whole of a long report and another folds it back.
            var unfolded by remember(selected, selectedTown, selectedCommunity) { mutableStateOf(false) }
            ChosenCard(placeTitle, placeLine, unfolded, { unfolded = !unfolded }, leading = {
                if (community != null || selected.isEmpty()) ua.olex.family.Symbol(Glyph.LOCATION_ON)
                else if (threat != null) ThreatGlyph(threat.type, 24.dp, chosenDot?.heading)
                else LevelDot(if (active) colours.levelOf(air, dotKey) else if (chosenState == AirAlertState.UNKNOWN) colours.unknown else colours.land,
                    if (active) colours.edgeOf(air, dotKey) else colours.oblastLine)
            }, action = makeHome)
        }
        item(key = "under") {
            val count = if (under.size == 1) "1 oblast" else "${under.size} oblasts"
            FamilyRow(RowPlace.Alone, alertHeading, if (under.isEmpty()) emptyAlerts else "$count · View details",
                leading = { ua.olex.family.EntryIcon(Glyph.VIEW_LIST) }) { openList() }
        }
        item(key = "targets") { ua.olex.family.GroupTitle("Reports") }
        // Fewer targets than usual is not good news when the source is half blind: say so above them.
        sourceProblem(relayDown, threatChannels)?.let { problem ->
            item(key = "targets-source") { FamilyRow(RowPlace.Alone, problem.first, problem.second, leading = { ua.olex.family.EntryIcon(Glyph.HISTORY) }, modifier = Modifier.padding(bottom = 8.dp)) }
        }
        when {
            !showTargets -> item(key = "targets-off") {
                FamilyRow(RowPlace.Alone, "Report markers hidden", "Show them in Map details", leading = { ua.olex.family.EntryIcon(Glyph.VIEW_LIST) }) { tab = 1; setMenuOpen(true) }
            }
            markers.isEmpty() -> item(key = "targets-none") {
                FamilyRow(RowPlace.Alone, emptyReports, targetSource(threatsReadAt, threatChannels, now))
            }
            else -> itemsIndexed(markers, key = { _, m -> "t" + m.threat.id }) { i, m ->
                FamilyRow(RowPlace(i == 0, i == markers.lastIndex), targetTitle(m.mark, g), shortAge(m.threat.at, now) + " · " + confidenceShort(m.mark),
                    leading = { ThreatGlyph(m.threat.type, 24.dp, m.heading) }) { chooseTarget(m) }
            }
        }
    }
    }
}
