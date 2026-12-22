package ua.olex.alerts

import ua.olex.family.FamilySearchField

import androidx.core.content.edit
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.data.ReportSnapshot
import ua.olex.family.UiTokens
import ua.olex.family.EmptyState
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.rememberHaptics
import java.time.Duration
import java.time.Instant

@Composable
internal fun MapScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, measurer: TextMeasurer, backdrop: MapBackdrop, modifier: Modifier = Modifier, onHistory: () -> Unit = {}) {
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
    val geometry by produceState(CivilMapGeometry.cached) {
        if (value == null) value = withContext(Dispatchers.Default) { CivilMapGeometry.load(context.assets) }
    }
    val targetPreferences = remember(context) { context.applicationContext.getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE) }
    var showReports by remember { mutableStateOf(targetPreferences.getBoolean("targets", true)) }
    var selected by rememberSaveable { mutableStateOf("") }
    var replay by rememberSaveable { mutableStateOf(false) }
    val mapState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (replay) {
        androidx.activity.compose.BackHandler { replay = false }
        CivilReplay(geometry, { replay = false }, modifier, showReports = showReports, onOpenSource = actions.onOpenUrl)
        return
    }
    val air = state.air
    val detail = state.detail?.takeIf {
        Duration.between(it.checkedAt, state.schedule.now) in Duration.ofMinutes(-2)..Duration.ofMinutes(5)
    }
    val home = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val homeKey = "$HOME_OBLAST/$home"
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    var updates by rememberSaveable { mutableIntStateOf(-1) }
    if (updates >= 0) {
        val area = remember(geometry, selected, homeKey) {
            val map = geometry?.map
            map?.raions?.firstOrNull { it.key == selected }
                ?: map?.oblasts?.firstOrNull { it.key == selected }
                ?: map?.raions?.firstOrNull { it.key == homeKey }
        }
        MapUpdates(area, updates, { updates = -1 }, actions.onOpenUrl, modifier)
        return
    }
    val stale = state.hasCachedAir
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val refreshReports by androidx.compose.runtime.rememberUpdatedState(actions.onRefreshThreats)
    // The civil feed remains independent of the optional publication list.
    RefreshCivilAlerts(actions.onRefreshAir)
    val readReports = showReports && air != null && !stale
    LaunchedEffect(lifecycle, readReports) {
        if (readReports) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                refreshReports()
                kotlinx.coroutines.delay(6_000)
            }
        }
    }
    var more by remember { mutableStateOf(false) }
    var searchVisit by remember { mutableIntStateOf(0) }
    val showDetails = detailsOpen && air != null && geometry != null
    val checked = air?.let {
        val time = it.checkedAt.checkedAt(state.schedule.now)
        when {
            stale -> "Last checked $time"
            showDetails -> null
            else -> "Alerts checked $time"
        }
    }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val wide = window.width >= 500 * density.density && window.width > window.height
    // On a short phone the map and the detailed reading must both keep a usable height.
    val shortPage = !wide && !showDetails &&
        window.height < density.density * (if (density.fontScale > 1.3f) 810 else 590)
    val caption = checked
    val expanded = !wide && (density.fontScale > 1.3f || stale || window.width < 380 * density.density)
    PageScaffold(if (showDetails) "Map details" else "Map", onBack = if (showDetails) ({ detailsOpen = false }) else null, modifier = modifier, bottomBar = bottomBar, scroll = air == null || shortPage,
        subtitle = if (expanded) null else caption, actions = {
        if (showDetails) return@PageScaffold
        if (air != null) {
            HeaderAction(Glyph.SHARE, "Share as a picture", {
                shareScope.launch {
                    val g = geometry ?: withContext(Dispatchers.Default) { CivilMapGeometry.load(context.assets) }
                    actions.schedule.onShareImage(mapCard(g.map, air, state.schedule.now,
                        alertsInUa = detail != null || air.hasApiCredit, cached = stale, mode = state.schedule.settings?.mode))
                }
            })
        }
        Box {
            HeaderAction(Glyph.MORE_VERT, "More options", { more = true })
            val labels = listOfNotNull("Alert history", "Map replay", "Air Force", if (air != null && geometry != null) "Search places" else null)
            ua.olex.family.FamilyMenu(more, { more = false }, labels,
                leading = { index -> ua.olex.family.EntryIcon(listOf(Glyph.INSIGHTS, Glyph.HISTORY, Glyph.DESCRIPTION, Glyph.SEARCH)[index]) }) { index ->
                when (index) {
                    0 -> onHistory()
                    1 -> replay = true
                    2 -> updates = 1
                    3 -> searchVisit++
                }
            }
        }
    }) {
        val g = geometry
        if (expanded && caption != null && !showDetails) Text(caption, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        if (air == null) {
            EmptyState(Glyph.MAP, "No alert data yet",
                if (state.airStatus == ua.olex.alerts.data.SourceStatus.UNAVAILABLE) "Regional source unavailable." else airProblem(state.airStatus, null, state.schedule.now, state.schedule.settings?.mode)
                    ?: "Waiting for a regional update.",
                action = if (state.airStatus == ua.olex.alerts.data.SourceStatus.CHECKING) null else "Retry", onAction = actions.onRefreshAir)
            return@PageScaffold
        }
        val homeStatus: @Composable () -> Unit = {
            val local = air.home(home)
            val look = look(local)
            val status = when {
                air.hasUnspecifiedRaion(HOME_OBLAST) -> "Alert in the oblast, district unknown"
                local == AirAlertState.PARTIAL -> "Alert elsewhere in the oblast"
                local == AirAlertState.ACTIVE -> "Air alert"
                else -> look.headline
            }
            val started = air.activeRaions?.get(homeKey)?.takeIf { local == AirAlertState.ACTIVE && it <= air.checkedAt }
            val sky = if (local == AirAlertState.ACTIVE && !stale) state.reports.homeSky(state.schedule.now, started) else null
            val homeMap = g?.map
            val threat = if (local == AirAlertState.ACTIVE && !stale && homeMap != null) state.reports.homeThreat(state.schedule.now, started) { lon, lat ->
                val (x, y) = homeMap.project(lon, lat); homeMap.at(x, y)?.key == homeKey } else null
            val localStatus = when {
                // A target reported after the clear sky outranks it.
                threat != null && (sky == null || threat.at >= sky.since) -> "$status · ${threat.status}"
                sky != null -> "$status · ${sky.status}"
                started == null -> status
                else -> "$status · since ${started.checkedAt(state.schedule.now)}"
            }
            val tone = state.homeTone(local)
            val ink = tone?.ink ?: MaterialTheme.colorScheme.onSecondaryContainer
            val title = (if (shortPage) "" else "Home · ") + home.raionShort() + " raion"
            HomeStatus(title, if (stale) "Last known: " + localStatus.replaceFirstChar { it.lowercase() } else localStatus,
                if (stale) Glyph.HISTORY else look.glyph, tone?.paper ?: MaterialTheme.colorScheme.secondaryContainer, ink, tone?.accent ?: ink,
                level = air.levelOf(homeKey).takeIf { !stale && local == AirAlertState.ACTIVE })
        }
        if (!showDetails && !wide) homeStatus()
        if (g == null) return@PageScaffold
        mapState.SaveableStateProvider("viewport") {
            MapCard(g, measurer, air, state.schedule.now, backdrop, homeKey, selected, state.reports, showReports, {
                showReports = !showReports
                targetPreferences.edit { putBoolean("targets", showReports) }
            }, showDetails, { detailsOpen = it }, if (shortPage) Modifier else Modifier.weight(1f), searchVisit, { searchVisit = 0 },
                onOpenSource = actions.onOpenUrl, onUpdates = { updates = it }, airKnown = !stale, detail = detail, sideHeader = if (wide) homeStatus else null) { selected = it }
        }
    }
}

@Composable
private fun ReportGuideContent(showNotice: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PublicationBadgeSample()
            Text("Reports grouped together", style = MaterialTheme.typography.bodyMedium)
        }
        Text("× marks a size stated in one report. Reports may describe the same event.",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReportSymbol(ua.olex.alerts.model.ThreatType.DRONE, ReportDirection.EAST)
            Text("Arrow · Approximate direction", style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReportSymbol(ua.olex.alerts.model.ThreatType.DRONE, ReportDirection.UNKNOWN)
            Text("Outline · No agreed direction", style = MaterialTheme.typography.bodyMedium)
        }
        Text("A missing marker does not confirm an outcome.",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Text("Tracked targets show their reported route as a dotted line. A dashed step leads from the last report to where the target is estimated now, and a ring marks where it is said to head.",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Text("Fainter marks are weaker or older reports. Confirmed means the Air Force or several sources reported it.",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        if (showNotice) Text(REPORT_NOTE, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
    }
}

@Composable
internal fun MapLegendContent(colours: MapColors) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, fill) in listOf(
            "Red or unspecified level" to colours.alert,
            "Yellow level" to colours.yellow,
            "Part of an oblast" to colours.alert.over(colours.land, 0.55f),
            "No alert reported" to colours.land,
            "No data" to colours.unknown,
        )) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(18.dp).background(fill, CircleShape)
                    .border(1.dp, if (fill == colours.land) scheme.outline else fill, CircleShape))
                Text(label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            }
        }
        Text("Colours show alerts by raion or oblast. Zoom in for hromadas.",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        androidx.compose.material3.HorizontalDivider(color = scheme.outlineVariant)
        Text("Reading reports", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        ReportGuideContent()
        Text("OCHA Ukraine · COD-AB · CC BY-IGO", style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant)
    }
}

internal class CivilLayers(g: MapGeometry, air: AirSnapshot, colours: MapColors, opacity: Float) {
    class Area(val path: Path, val bounds: Rect, val fill: Color, val edge: Color = Color.Unspecified)
    val base = mutableListOf<Area>()
    val districts = mutableListOf<Area>()
    val alerts = mutableListOf<Area>()

    init {
        fun area(path: Path, bounds: Rect, key: String, state: AirAlertState) = when (state) {
            AirAlertState.ACTIVE -> Area(path, bounds, colours.levelOf(air, key).over(colours.land, opacity),
                colours.edgeOf(air, key).copy(alpha = 0.8f))
            AirAlertState.PARTIAL -> Area(path, bounds, colours.levelOf(air, key).copy(alpha = 0.55f))
            AirAlertState.NO_ALERT_REPORTED -> Area(path, bounds, colours.land)
            AirAlertState.UNKNOWN -> Area(path, bounds, colours.unknown)
        }
        g.map.raions.forEachIndexed { i, district ->
            val key = district.key
            val state = air.stateOf(key)
            val layer = if (state == AirAlertState.ACTIVE) alerts else districts
            layer += area(g.raionPaths[i], g.raionBounds[i], key, state)
        }
        g.map.oblasts.forEachIndexed { i, region ->
            val key = region.key
            val state = if (g.hasRaions(region.uid)) AirAlertState.NO_ALERT_REPORTED else air.stateOf(key)
            val path = g.oblastPaths[i]
            if (state == AirAlertState.ACTIVE) {
                base += Area(path, g.oblastBounds[i], colours.levelOf(air, key).copy(alpha = opacity))
                alerts += area(path, g.oblastBounds[i], key, state)
            } else base += area(path, g.oblastBounds[i], key, state)
        }
    }
}

/** A small move can resolve a collision without pushing a name into another region. */
internal inline fun regionLabelBox(centre: Offset, width: Float, height: Float, fits: (Rect) -> Boolean): Rect? {
    val base = Rect(centre.x - width / 2, centre.y - height / 2, centre.x + width / 2, centre.y + height / 2)
    if (fits(base)) return base
    for (step in 1..3) {
        val dy = height * step * .5f
        val dx = minOf(width * .28f, dy)
        base.translate(0f, -dy).takeIf(fits)?.let { return it }
        base.translate(0f, dy).takeIf(fits)?.let { return it }
        if (step <= 2) {
            base.translate(-dx, 0f).takeIf(fits)?.let { return it }
            base.translate(dx, 0f).takeIf(fits)?.let { return it }
        }
    }
    return null
}

/** Prefer horizontal placement. Try above and below before dropping a name near a boundary. */
internal inline fun townLabelBox(anchor: Rect, text: IntSize, fits: (Rect) -> Boolean): Rect? {
    val width = text.width + 6f
    val height = text.height + 4f
    val top = anchor.center.y - height / 2
    val left = anchor.center.x - width / 2
    val rightSide = Rect(anchor.right, top, anchor.right + width, top + height)
    if (fits(rightSide)) return rightSide
    val leftSide = Rect(anchor.left - width, top, anchor.left, top + height)
    if (fits(leftSide)) return leftSide
    val above = Rect(left, anchor.top - height, left + width, anchor.top)
    if (fits(above)) return above
    val below = Rect(left, anchor.bottom, left + width, anchor.bottom + height)
    return below.takeIf(fits)
}

@Composable
private fun MapCard(
    g: MapGeometry, measurer: TextMeasurer, air: AirSnapshot, now: Instant, backdrop: MapBackdrop, homeKey: String, selected: String,
    feed: ReportSnapshot, showReports: Boolean, onToggleReports: () -> Unit,
    menuOpen: Boolean, setMenuOpen: (Boolean) -> Unit, modifier: Modifier, searchVisit: Int, onSearchHandled: () -> Unit,
    onOpenSource: (String) -> Unit, onUpdates: (Int) -> Unit, airKnown: Boolean, detail: ua.olex.alerts.model.AlertDetail?,
    sideHeader: (@Composable () -> Unit)?, updateSelection: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val density = LocalDensity.current.density
    val smallLabel = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    val cityLabel = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
    val map = g.map
    // Give nearby labels priority when space is limited.
    val townOrder = remember(g, homeKey) { g.townsFrom(homeKey) }
    val regionNames = remember { oblastNames.entries.sortedByDescending { it.key == HOME_OBLAST } }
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
    var box by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver(
        save = { listOf(it.width, it.height) }, restore = { IntSize(it[0], it[1]) }
    )) { mutableStateOf(IntSize.Zero) }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val mapPreferences = remember(appContext) { appContext.getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE) }
    var cityLabels by remember(mapPreferences) { mutableStateOf(mapPreferences.getBoolean("cities", true)) }
    val setCityLabels: (Boolean) -> Unit = { enabled ->
        cityLabels = enabled
        mapPreferences.edit { putBoolean("cities", enabled) }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var offset by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver(
        save = { listOf(it.x, it.y) }, restore = { Offset(it[0], it[1]) }
    )) { mutableStateOf(Offset.Zero) }
    val zoom = remember { Animatable(0f) }
    val zoomSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val still = ua.olex.family.LocalPowerSave.current || ua.olex.family.LocalAnimationsDisabled.current
    val pulse = MAP_ALERT_OPACITY
    val colours = backdrop.colours
    // Draw detailed layers below the borders, outside the cached background.
    val detailed = !detail?.hromadas.isNullOrEmpty() || !detail?.groundKinds.isNullOrEmpty()
    if (!detailed) backdrop.ViewportEffect(g, box, air, mapPreferences) {
        MapViewport(box, scale, g.clampView(box, offset, scale))
    }
    // Defer vector preparation until a cached viewport misses.
    val land = remember(g, air, colours) {
        lazy(LazyThreadSafetyMode.NONE) { CivilLayers(g, air, colours, pulse) }
    }
    val under = air.oblastsReportingAlerts

    fun base() = g.fit(box)
    fun clamp(o: Offset, s: Float) = g.clampView(box, o, s)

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

    fun viewOf(target: Rect): Pair<Float, Offset> {
        val b = base()
        val s = minOf(box.width / (target.width * b), box.height / (target.height * b)).times(0.8f).coerceIn(1f, 9f)
        return s to clamp(Offset(box.width / 2f - target.center.x * b * s, box.height / 2f - target.center.y * b * s), s)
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

    // The relay's own tracks (channels and NEPTUN fused, with routes) replace the publication rows when it sends them.
    val tracked = remember(feed.items) { feed.items.any { it.relay?.fused == true } }
    val mentions = remember(feed.items, showReports, feed.neptun, tracked) {
        if (showReports && !feed.neptun && !tracked) placeMentions(feed.items) else emptyList()
    }
    val reports = remember(feed, showReports, air, detail, g, airKnown, now) {
        if (!showReports || !airKnown || !feed.current(now)) emptyList()
        else if (tracked) fusedRows(feed.items, now, ::coverOf)
        else if (feed.neptun) neptunRows(feed.items, now)
        else reportRows(ua.olex.alerts.model.TargetRules.marks(mentions, now, feed.standDowns, ::coverOf) { detail?.causes?.get(it) })
    }
    // A region, an origin or a destination alone has no pin. A publication never gets a path; a tracked target keeps its reported route.
    val pins = remember(reports, map) {
        reports.mapNotNull { report -> report.pin?.let { report to it } }.associate { (report, pin) ->
            val (x, y) = map.project(pin.first, pin.second)
            report.id to Offset(x, y)
        }
    }
    // Each tracked target's reported route and where it heads, projected once per refresh.
    val routes = remember(reports, map) {
        reports.filter { it.fused && it.canPin }.associate { report ->
            val trail = report.mark.threat.relay?.trail.orEmpty().map { (lon, lat) -> map.project(lon, lat).let { (x, y) -> Offset(x, y) } }
            val toward = report.toward?.let { (lon, lat) -> map.project(lon, lat).let { (x, y) -> Offset(x, y) } }
            report.id to (trail to toward)
        }
    }
    var groupIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    fun openReports(ids: List<String> = emptyList()) {
        groupIds = ids.toList()
        tab = 1
        setMenuOpen(true)
    }
    val currentSelection by androidx.compose.runtime.rememberUpdatedState(selected)
    val chosenReport = reports.firstOrNull { selected == "t:" + it.id }
    // Selection does not reorder the map or change what the stack represents.
    val markers = remember(reports, pins) { reports.filter { it.id in pins } }
    val markerById = remember(markers) { markers.associateBy { it.id } }
    val zoomFactor = base() * scale
    val stacks = remember(markers, zoomFactor, density) {
        // Tracked marks are 24 dp wide: closer than that they overlap, and a recorded busy night (66 targets) drew badges on top of each other.
        reportStacks(markers.map { it.id }, pins, zoomFactor, density, if (tracked) 26f else 18f).map { ids ->
            ReportStack(ids.map(markerById::getValue))
        }
    }
    val badgeType = MaterialTheme.typography.labelSmall
    val badgeLabels = remember(stacks) { stacks.mapNotNull { stack -> stack.badge?.let { it to stack.paper } }.toSet() }
    val badges = remember(measurer, badgeType, badgeLabels) {
        badgeLabels.associateWith { (label, paper) -> PublicationBadge(measurer, label, badgeType, paper) }
    }
    val currentStacks by androidx.compose.runtime.rememberUpdatedState(stacks)
    val reportPins by androidx.compose.runtime.rememberUpdatedState(pins)
    val shapes = mutableMapOf<Int, Path>()
    for (marker in markers) {
        val drawable = marker.mark.threat.type.reportDrawable ?: continue
        if (drawable !in shapes) shapes[drawable] = reportShape(drawable)
    }
    LaunchedEffect(selected, chosenReport) {
        if (selected.startsWith("t:") && chosenReport == null) onSelect("")
    }

    fun homeView() = g.homeViewport(box, homeKey).let { it.zoom to it.origin }
    var opened by rememberSaveable { mutableStateOf(false) }

    var request by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    LaunchedEffect(request) { request?.invoke() }

    fun chooseOblast(id: String) {
        onSelect(id)
        request = { g.oblastBounds(id)?.let { b -> val (s, off) = viewOf(b); animateTo(s, off) } }
    }
    fun chooseReport(report: MapReport) {
        onSelect("t:" + report.id)
        val point = pins[report.id] ?: return
        request = {
            val r = map.width * 0.05f
            val (s, off) = viewOf(Rect(point.x - r, point.y - r, point.x + r, point.y + r))
            animateTo(s, off)
        }
    }
    fun oblastLine(id: String): OblastLine {
        val raions = air.activeRaions?.filterKeys { it.startsWith("$id/") }.orEmpty()
        val all = map.raionNames(id).size
        val start = raions.values.filterNotNull().filter { it <= air.checkedAt }.minOrNull()
        val what = when {
            air.states[id] == AirAlertState.ACTIVE -> when (id) {
                "30", "31" -> "whole city"
                "29" -> "whole region"
                else -> "whole oblast"
            }
            raions.isEmpty() || all == 0 -> "Part of the region"
            else -> "${raions.size} of $all raions"
        }
        // The oblast's dot takes its loudest level: one red raion makes the oblast red.
        val loud = raions.keys.firstOrNull { air.levelOf(it) == ua.olex.alerts.model.AirAlertLevel.RED } ?: raions.keys.firstOrNull() ?: id
        val length = start?.let { civilDuration(it, if (airKnown) now else air.checkedAt) }
        return OblastLine(oblastNames[id] ?: id, listOfNotNull(what, length).joinToString(" · "), loud)
    }

    // Back closes what the map opened (the list, then the chosen area) before it leaves the screen.
    androidx.activity.compose.BackHandler(enabled = !menuOpen && (selected.isNotEmpty() || town != null || community != null)) { onSelect("") }
    val emptyReports = feed.emptyTitle(now, airKnown)
    val reportSource = if (airKnown) feed.sourceLine(now) else "Waiting for current alert data"
    val accounting = remember(feed, reports, showReports, airKnown, now) {
        if (showReports && airKnown && feed.current(now) && (!feed.neptun && feed.channels != null) && feed.items.isNotEmpty())
            reportAccounting(feed.items.size, reports)
        else null
    }
    val reportWords = if (reports.isEmpty()) "" else ". Unverified reports. $REPORT_NOTE " +
        reports.take(5).joinToString(". ") { it.title + ", " + it.caption(now) }
    val emptyAlerts = when {
        !airKnown -> "Current alert status unavailable"
        !air.hasFullCoverage -> "Incomplete alert data"
        else -> "No regional alerts reported"
    }
    val alertHeading = when {
        !airKnown -> "Last known alerts"
        under.isEmpty() -> "Coverage"
        else -> "Under alert"
    }
    val summary = if (under.isEmpty()) emptyAlerts + reportWords
        else "$alertHeading: ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}" + reportWords
    val chosenState = air.stateOf(selected)
    var search by rememberSaveable { mutableStateOf("") }
    var focusSearch by remember { mutableStateOf(false) }
    fun openList(find: Boolean = false) {
        groupIds = emptyList()
        tab = 0
        if (!find) search = ""
        focusSearch = find
        setMenuOpen(true)
    }
    LaunchedEffect(searchVisit) {
        if (searchVisit > 0) {
            openList(find = true)
            onSearchHandled()
        }
    }
    // Keep positions outside either panel so Back and horizontal switches preserve them.
    val regionList = androidx.compose.foundation.lazy.rememberLazyListState()
    val searchList = androidx.compose.runtime.key(search.trim()) { androidx.compose.foundation.lazy.rememberLazyListState() }
    val alertList = if (search.isBlank()) regionList else searchList
    val allRows = androidx.compose.foundation.lazy.rememberLazyListState()
    val groupList = androidx.compose.runtime.key(groupIds) { androidx.compose.foundation.lazy.rememberLazyListState() }
    val inGroup = groupIds.isNotEmpty()
    val reportList = if (inGroup) groupList else allRows
    val visibleReports = remember(reports, groupIds) { groupRows(reports, groupIds) }
    val detailsContent: @Composable () -> Unit = {
        val sorted = under.sortedBy { oblastNames[it] }
        val places = remember(g) {
            g.towns.mapIndexed { i, t -> PlaceHit(t.name, i, false) }.sortedBy { g.towns[it.index].tier } +
                g.hromadas.mapIndexed { i, h -> PlaceHit(h.name, i, true) }
        }
        val matches = remember(places, search) { if (search.isBlank()) emptyList() else findPlaces(places, search) }
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        fun finishTyping() {
            focusManager.clearFocus()
            keyboard?.hide()
            focusSearch = false
        }
        fun switchTo(index: Int) {
            if (tab == index) return
            finishTyping()
            tab = index
        }
        Column(Modifier.fillMaxSize().swipeSwitch(
            onNext = if (tab == 0) ({ switchTo(1) }) else null,
            onPrevious = if (tab == 1) ({ switchTo(0) }) else null,
        )) {
            ua.olex.family.ConnectedChoice(listOf("Alerts", "Reports"), tab, ::switchTo, Modifier.padding(bottom = 8.dp))
            ua.olex.family.ChoiceContent(tab, Modifier.weight(1f), gap = 0.dp) { shown ->
                val results = if (shown == 0) alertList else reportList
                if (shown == 0) {
                    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                    val searchHint = if (LocalDensity.current.fontScale > 1.3f) "Find a place" else "Find a town or hromada"
                    FamilySearchField(search, { search = it }, searchHint, androidx.compose.ui.text.input.ImeAction.Search,
                        Modifier.focusRequester(focus).padding(bottom = 8.dp), onSearch = ::finishTyping)
                    LaunchedEffect(focus) {
                        if (focusSearch) focus.requestFocus()
                        focusSearch = false
                    }
                }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), state = results, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                    if (shown == 0) {
                        if (search.isNotBlank()) {
                            if (matches.isEmpty()) item(key = "no-places") {
                                FamilyRow(RowPlace.Alone, "No matching places", "Try a shorter name in Ukrainian or Latin letters.")
                            } else item(key = "place-count") {
                                ua.olex.family.GroupTitle(if (matches.size == 1) "1 place" else "${matches.size} places")
                            }
                            itemsIndexed(matches, key = { _, hit -> "place:${hit.community}:${hit.index}" }) { index, place ->
                                val boundary = if (place.community) g.hromadas[place.index].bounds else townBounds(g.towns[place.index])
                                val area = remember(place, g) { map.at(boundary.center.x, boundary.center.y) }
                                val type = if (place.community) "Hromada" else "Town"
                                FamilyRow(RowPlace(index == 0, index == matches.lastIndex), place.name,
                                    listOfNotNull(type, area?.let { oblastNames[it.uid] }).joinToString(" · ")) {
                                    finishTyping()
                                    setMenuOpen(false)
                                    selectedTown = if (place.community) -1 else place.index
                                    selectedCommunity = if (place.community) place.index else -1
                                    updateSelection(if (place.community) "" else area?.key.orEmpty())
                                    request = {
                                        val (s, off) = viewOf(boundary)
                                        animateTo(s, off)
                                    }
                                }
                            }
                            return@LazyColumn
                        }
                        if (sorted.isEmpty()) item { FamilyRow(RowPlace.Alone, emptyAlerts, null) }
                        if (sorted.isNotEmpty()) item(key = "region-title") {
                            ua.olex.family.GroupTitle(if (airKnown) "Under alert" else "Last known alerts")
                        }
                        itemsIndexed(sorted, key = { _, id -> id }) { i, id ->
                            val row = oblastLine(id)
                            FamilyRow(RowPlace(i == 0, i == sorted.lastIndex), row.title, row.summary,
                                leading = { LevelDot(colours.levelOf(air, row.key), colours.edgeOf(air, row.key), air.levelOf(row.key)) }) {
                                setMenuOpen(false); chooseOblast(id)
                            }
                        }
                        item(key = "place-names") {
                            ua.olex.family.GroupTitle("Map options")
                            ua.olex.family.SwitchRow(RowPlace.Alone, "Place names", null, cityLabels, onChange = setCityLabels)
                        }
                    } else if (inGroup && showReports) {
                        item(key = "group-title") {
                            val headline = when {
                                reports.isEmpty() -> emptyReports
                                visibleReports.isEmpty() -> "Reports no longer shown"
                                else -> ReportCounts(visibleReports).header
                            }
                            ua.olex.family.GroupTitle("Grouped reports")
                            Text(headline, style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            Text(androidx.compose.ui.text.buildAnnotatedString {
                                append(reportSource)
                                if (feed.neptun && feed.current(now) && airKnown) {
                                    append(" · ")
                                    appendNeptunLink(onOpenSource)
                                }
                            }, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        }
                        reportItems(visibleReports, now) { report -> setMenuOpen(false); chooseReport(report) }
                        item(key = "group-all") {
                            ua.olex.family.FamilyButton("All reports", { groupIds = emptyList() },
                                modifier = Modifier.padding(vertical = 6.dp), kind = ua.olex.family.ButtonKind.TEXT)
                        }
                        item(key = "group-note") {
                            Text(REPORT_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    } else {
                        item(key = "report-switch") {
                            ua.olex.family.SwitchRow(RowPlace.Alone, "Reports on map and in replay",
                                if (showReports) reportSource else "Neptun · Optional", showReports) { onToggleReports() }
                        }
                        if (!showReports) {
                            item(key = "official-reader") {
                                FamilyRow(RowPlace.Alone, "Air Force", "Read public posts",
                                    leading = { ua.olex.family.EntryIcon(Glyph.DESCRIPTION) },
                                    trailing = { ua.olex.family.EntryIcon(Glyph.CHEVRON_RIGHT) }) { onUpdates(1) }
                            }
                        }
                        item(key = "report-guide") {
                            var expanded by rememberSaveable { mutableStateOf(false) }
                            FamilyRow(RowPlace.Alone, "Reading reports", null,
                                modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                                leading = { ua.olex.family.EntryIcon(Glyph.HELP) },
                                trailing = { ua.olex.family.DisclosureArrow(expanded) }) { expanded = !expanded }
                            ua.olex.family.FamilyDisclosure(expanded) {
                                Box(Modifier.padding(16.dp)) {
                                    ReportGuideContent(showNotice = !showReports || reports.isEmpty())
                                }
                            }
                        }
                        if (showReports) {
                            val counts = ReportCounts(reports)
                            item(key = "report-note") {
                                val summary = androidx.compose.ui.text.buildAnnotatedString {
                                    if (!feed.neptun && accounting != null) appendLine(accounting)
                                    when {
                                        reports.isEmpty() -> append(emptyReports)
                                        feed.neptun -> append(counts.header)
                                        else -> append(counts.breakdown)
                                    }
                                    if (feed.neptun && feed.current(now) && airKnown) {
                                        append(" · ")
                                        appendNeptunLink(onOpenSource)
                                    }
                                    if (reports.isNotEmpty()) append("\n$REPORT_NOTE")
                                }
                                Text(summary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                            val pick: (MapReport) -> Unit = { report -> setMenuOpen(false); chooseReport(report) }
                            if (feed.neptun) {
                                val (placed, unplaced) = reports.partition { it.canPin }
                                if (placed.isNotEmpty()) {
                                    item(key = "pinned-title") { ua.olex.family.GroupTitle(counts.onMapTitle) }
                                    reportItems(placed, now, pick)
                                }
                                if (unplaced.isNotEmpty()) {
                                    item(key = "list-title") { ua.olex.family.GroupTitle(counts.listTitle) }
                                    reportItems(unplaced, now, pick)
                                    counts.locationNote?.let { note ->
                                        item(key = "destination-note") {
                                            Text(note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                                        }
                                    }
                                }
                            } else reportItems(reports, now, pick)
                        }
                    }
                }
            }
        }
    }
    // What a tap chose, said in a card under the map, where it hides nothing.
    val chosenRaion = selected.substringAfter('/', "").takeIf { it.isNotEmpty() && !selected.startsWith("t:") }
    val chosenTitle = chosenReport?.title ?: chosenRaion?.let { it.raionShort() + " raion" } ?: regionName(selected).orEmpty()
    val chosenSince = air.activeRaions?.get(selected)?.takeIf { it <= air.checkedAt }
    val causesHere = if (airKnown && chosenState == AirAlertState.ACTIVE) {
        detail?.causesOf(selected).orEmpty() - ua.olex.alerts.model.AlertCause.UNKNOWN
    } else emptySet()
    val showWarningTypes = community == null && town == null && causesHere.isNotEmpty()
    val separateWarnings = showWarningTypes && selected == homeKey
    val districtSpecific = detail?.raionCauses?.containsKey(selected) == true
    var badgeSize by remember(showWarningTypes) { mutableStateOf(IntSize.Zero) }
    val hromadasHere = detail?.hromadas?.filter { it.raionKey == selected || (('/' !in selected) && it.raionKey.substringBefore('/') == selected) }.orEmpty()
    val groundHere = detail?.groundKinds?.get(selected).orEmpty()
    val extra = listOfNotNull(
        causesHere.takeIf { !separateWarnings && it.isNotEmpty() }?.joinToString(", ",
            prefix = if (districtSpecific) "Raion warnings: " else "Oblast warnings: ") { it.label.lowercase() },
        groundHere.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label },
        hromadasHere.takeIf { it.isNotEmpty() }?.let { list -> list.take(2).joinToString(", ") { h -> hromadaName(h.name) + " (" + h.kinds.joinToString("/") { it.label.lowercase() } + ")" } + if (list.size > 2) " and ${list.size - 2} more" else "" },
    ).joinToString(". ")
    val chosenLine = when {
        chosenReport != null -> chosenReport.summary(now)
        '/' !in selected && selected in under -> oblastLine(selected).summary.replaceFirstChar { it.uppercase() }
        chosenState == AirAlertState.ACTIVE -> "Air alert" +
            (chosenSince?.let { " " + civilDuration(it, if (airKnown) now else air.checkedAt) } ?: "")
        else -> look(chosenState).headline
    }
    // The home banner already gives the district and its status. Preserve place matches and extra details.
    val homeOnly = selected == homeKey && community == null && town == null
    val showChosen = !homeOnly && (community != null || town != null || chosenTitle.isNotEmpty())
    // Several district names differ by just one letter. Show the oblast without requiring a second tap.
    val parentRegion = if (chosenRaion != null && town == null && community == null) oblastNames[selected.substringBefore('/')] else null
    val placeTitle = community?.let { it.name + " hromada" } ?: town?.name ?: listOfNotNull(chosenTitle, parentRegion).joinToString(" · ")
    val placeLine = when {
        community != null -> "Boundary only · See raion alerts"
        town != null && selected.isEmpty() -> "No raion data"
        else -> listOfNotNull(if (airKnown) null else "Last known", if (town != null) chosenTitle else null, chosenLine).joinToString(" · ")
    }
    val extraLine = chosenReport?.details(now) ?: if (community == null) {
        val oblast = if ('/' in selected && parentRegion == null) regionName(selected.substringBefore('/')) else null
        listOfNotNull(oblast, extra.takeIf { it.isNotEmpty() }).joinToString(". ").takeIf { it.isNotEmpty() }
    } else null
    val listState = rememberScrollState()
    val selectionView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    // A choice on the map brings its card into view at the top of the list.
    LaunchedEffect(selected, selectedTown, selectedCommunity) {
        if (showChosen || homeOnly) {
            if (still) listState.scrollTo(0) else listState.animateScrollTo(0)
        }
    }
    var legend by rememberSaveable { mutableStateOf(false) }
    if (legend) ua.olex.family.FamilyDialog("Map legend", { legend = false }, {
        ua.olex.family.FamilyButton("Done", { legend = false }, kind = ua.olex.family.ButtonKind.TEXT)
    }, {}) {
        MapLegendContent(colours)
    }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val count = if (under.size == 1) "1 region" else "${under.size} regions"
    // Keep qualifications in a full reading. Only a fresh, complete result fits in the map controls.
    val onMap = sideHeader == null && airKnown && air.hasFullCoverage &&
        window.width >= 380 * density && window.height >= 700 * density && LocalDensity.current.fontScale <= 1.15f
    // Short maps have the list below the map, leaving a spare slot next to recenter.
    val inlineNames = !onMap && box.height < 272 * density
    val sourceTime = if (showReports && feed.neptun && feed.current(now) && airKnown) feed.readAt?.clock() else null
    // The existing Reports tab stays reachable when the canvas is very short or has warnings.
    val offerOnMap = !showReports && !showWarningTypes && box.width >= 240 * density && box.height >= 196 * density
    var offerSize by remember(offerOnMap) { mutableStateOf(IntSize.Zero) }
    fun showCountry() {
        onSelect("")
        request = { animateTo(1f, clamp(Offset.Zero, 1f)) }
    }
    val reportBar: @Composable () -> Unit = {
        if (showReports) {
            // Test the anchors actually drawn on the canvas. List-only entries have no anchor.
            val outside = scale > 1f && box.width > 0 && box.height > 0 && stacks.isNotEmpty() &&
                allReportsOutside(stacks, pins, zoomFactor, clamp(offset, scale), box)
            ReportShortcut(reports, emptyReports, Modifier, sourceTime, onOpenSource,
                showCountry = if (outside) ::showCountry else null) {
                focusSearch = false
                openReports()
            }
        }
    }
    val hasReading = showChosen || showWarningTypes || (homeOnly && extra.isNotEmpty()) || !onMap
    val picture: @Composable (Modifier) -> Unit = { pane ->
        Surface(color = colours.water, shape = RoundedCornerShape(UiTokens.outerCorner), modifier = pane) {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize().onSizeChanged { measured ->
                    if (measured.width == 0 || measured.height == 0) return@onSizeChanged
                    val previous = box
                    val previousBase = base()
                    val previousOffset = clamp(offset, scale)
                    box = measured
                    // A resized sheet keeps the same geographic centre. A tab restore uses its saved viewport.
                    if (opened && previous != measured && previousBase > 0f) {
                        val focus = (Offset(previous.width / 2f, previous.height / 2f) - previousOffset) / (previousBase * scale)
                        if (previous.width == measured.width && scale > 1f) {
                            // Keep ordinary taps anchored. A warning sheet can otherwise hide its district.
                            scale = (scale * previousBase / base()).coerceIn(1f, 9f)
                            val selectedCentre = if (showWarningTypes) g.centres[selected] else null
                            val origin = selectedCentre?.let {
                                Offset(measured.width / 2f, measured.height / 2f) - it * (base() * scale)
                            } ?: previousOffset
                            offset = clamp(origin, scale)
                        } else {
                            offset = clamp(Offset(measured.width / 2f, measured.height / 2f) - focus * (base() * scale), scale)
                        }
                    }
                    if (!opened && measured.width > 0 && measured.height > 0) {
                        val restoredArea = community?.bounds ?: town?.let(::townBounds) ?: g.bounds(selected)
                        val (initialScale, initialOffset) = restoredArea?.let(::viewOf) ?: homeView()
                        scale = initialScale
                        offset = initialOffset
                        opened = true
                    }
                }
                    .semantics { contentDescription = "Map of Ukraine by raion. " + (if (homeOnly) "Home selected. " else "") + summary }
                    .pointerInput(map) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            request = null
                            val o = clamp(offset, scale)
                            val s = (scale * zoom).coerceIn(1f, 9f)
                            offset = clamp((o - centroid) * (s / scale) + centroid + pan, s)
                            scale = s
                        }
                    }
                    .pointerInput(map) {
                        detectTapGestures(
                            // Drop a queued move and stop any active one before touch slop or tap timeout.
                            onPress = {
                                request = null
                                zoom.stop()
                            },
                            onDoubleTap = { tap ->
                                request = null
                                val o = clamp(offset, scale)
                                val s = (scale * 2f).coerceAtMost(9f)
                                offset = clamp((o - tap) * (s / scale) + tap, s); scale = s
                            },
                            onTap = { tap ->
                                val o = clamp(offset, scale); val total = base() * scale
                                val hitGroup = nearestReportStack(currentStacks, reportPins, total, o, tap, density)
                                if (hitGroup != null) {
                                    if (hitGroup.ids.size > 1) openReports(hitGroup.ids)
                                    else onSelect(if (currentSelection == "t:" + hitGroup.first.id) "" else "t:" + hitGroup.first.id)
                                } else {
                                    val hit = map.at((tap.x - o.x) / total, (tap.y - o.y) / total)
                                    onSelect(if (hit == null || hit.key == currentSelection) "" else hit.key)
                                }
                                haptics.tick()
                            },
                        )
                    }) {
                    val total = base() * scale
                    val o = clamp(offset, scale)
                    val flat = !detailed && drawContext.canvas.nativeCanvas.isHardwareAccelerated
                    val cached = if (flat) backdrop.lookup(g, air, MapViewport(box, scale, o)) else null
                    // Leave room for strokes and antialiasing at all four viewport edges.
                    val visible = Rect(-o.x / total, -o.y / total, (box.width - o.x) / total, (box.height - o.y) / total)
                        .inflate(3.dp.toPx() / total)
                    if (cached != null) drawImage(cached.image, topLeft = o - cached.key.window.origin)
                    withTransform({ translate(o.x, o.y); scale(total, total, Offset.Zero) }) {
                        if (cached == null) drawCivilLand(land.value, colours, total, scale, visible)
                        val edge = 1.4.dp.toPx() / total
                        // A hromada without a known centre gets a district tint. Hatching distinguishes non-air alerts.
                        detail?.let { d ->
                            val hatchStep = 5.dp.toPx() / total; val hatchWidth = 1.dp.toPx() / total
                            for ((key, kinds) in d.groundKinds) if (kinds.isNotEmpty()) {
                                g.pathsFor(key).forEach { hatch(it, colours.alertEdge.copy(alpha = 0.7f), hatchStep, hatchWidth) }
                            }
                            for (h in d.hromadas) {
                                val raionActive = air.stateOf(h.raionKey) == AirAlertState.ACTIVE
                                val onlyAir = h.kinds == setOf(ua.olex.alerts.model.AlertKind.AIR)
                                if (raionActive && onlyAir) continue
                                val fillColour = colours.alertFill(h.level)
                                val lon = h.lon; val lat = h.lat
                                if (lon == null || lat == null) {
                                    if (!raionActive) g.pathsFor(h.raionKey).forEach { drawPath(it, fillColour.over(colours.land, 0.4f)) }
                                    continue
                                }
                                val (hx, hy) = map.project(lon, lat)
                                val disc = Path().apply { addOval(Rect(Offset(hx, hy), 6f * map.unitsPerKm)) }
                                if (h.kinds.contains(ua.olex.alerts.model.AlertKind.AIR) || !raionActive) drawPath(disc, fillColour.over(colours.land, pulse))
                                drawPath(disc, colours.alertEdge.copy(alpha = 0.8f), style = Stroke(width = edge, join = StrokeJoin.Round))
                                if (!onlyAir) hatch(disc, colours.alertEdge.copy(alpha = 0.75f), hatchStep, hatchWidth)
                            }
                        }
                        if (cached == null && scale >= 5f) drawCommunityBorders(g, colours, total, visible)
                        if (cached == null) drawOblastBorders(g, colours, total, visible)
                        town?.let {
                            val centre = Offset(it.x, it.y)
                            drawCircle(colours.halo, 6.dp.toPx() / total, centre)
                            drawCircle(cs.primary, 4.dp.toPx() / total, centre)
                        }
                        val chosen = if (community != null) listOf(community.outline) else g.pathsFor(selected)
                        chosen.forEach {
                            drawPath(it, colours.halo, style = Stroke(width = 3.4.dp.toPx() / total, join = StrokeJoin.Round))
                            drawPath(it, colours.ink, style = Stroke(width = 1.5.dp.toPx() / total, join = StrokeJoin.Round))
                        }
                    }
                    // Higher zoom levels reveal smaller settlements.
                    val tierShown = if (scale >= 9f) 3 else if (scale >= 6f) 2 else if (scale >= 1.5f) 1 else 0
                    val taken = arrayListOf(
                        Rect(0f, size.height - 64 * density, size.width, size.height),
                    )
                    if (!inlineNames) taken += Rect(0f, size.height - 116 * density, 64 * density, size.height)
                    val homeBounds = g.centres[homeKey]?.let { Rect(it * total + o, 10.dp.toPx()) }
                    if (offerSize != IntSize.Zero) {
                        taken += Rect(size.width - offerSize.width - 16 * density, 0f, size.width, offerSize.height + 16 * density)
                    }
                    if (badgeSize != IntSize.Zero) {
                        taken += Rect(0f, 0f, badgeSize.width + 16 * density, badgeSize.height + 16 * density)
                    }
                    val inset = 6.dp.toPx()
                    val labelGap = 1.5.dp.toPx()
                    fun free(rect: Rect): Boolean = rect.left >= inset && rect.right <= size.width - inset &&
                        rect.top >= inset && rect.bottom <= size.height - inset && homeBounds?.overlaps(rect) != true &&
                        taken.none { it.overlaps(rect) }
                    // At large text sizes, neighbouring towns can otherwise cover the selected district.
                    val protectedArea = if (fontScale > 1.3f && tierShown > 0)
                        g.bounds(selected.ifEmpty { homeKey }) else null
                    for (marker in markers) {
                        val tip = pins.getValue(marker.id) * total + o
                        val r = (if (marker == chosenReport) 24 else 19) * density
                        taken += Rect(tip.x - r, tip.y - r, tip.x + r, tip.y + r)
                    }
                    if (cityLabels && tierShown == 0) for ((uid, name) in regionNames) {
                        if (uid == "31" || uid == "30") continue
                        val c = g.centres[uid] ?: continue
                        val p = Offset(c.x * total + o.x, c.y * total + o.y)
                        val filled = air.stateOf(uid) == AirAlertState.ACTIVE
                        val ink = if (filled) Color.White else colours.ink.copy(alpha = 0.9f)
                        val halo = if (filled) androidx.compose.ui.graphics.lerp(colours.levelOf(air, uid), Color.Black, 0.62f) else colours.halo.copy(alpha = 0.85f)
                        val label = measurer.measure(name, if (filled) smallLabel.copy(fontWeight = FontWeight.SemiBold) else smallLabel, maxLines = 1)
                        val w = label.size.width.toFloat(); val h = label.size.height.toFloat()
                        // Keep the centre inside the named region, even when a nearby label pushes it aside.
                        val rect = regionLabelBox(p, w, h) { candidate ->
                            if (!free(candidate)) false else {
                                val centre = (candidate.center - o) / total
                                map.oblasts.any { it.uid == uid && it.contains(centre.x, centre.y) }
                            }
                        } ?: continue
                        taken += rect.inflate(3.dp.toPx())
                        val spread = 0.8.dp.toPx()
                        for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(label, color = halo, topLeft = Offset(rect.left + dx * spread, rect.top + dy * spread))
                        drawText(label, color = ink, topLeft = rect.topLeft)
                    }
                    if (cityLabels && tierShown > 0) for (town in townOrder) {
                        if (town.tier > tierShown) break
                        val p = Offset(town.x * total + o.x, town.y * total + o.y)
                        if (p.x < 8 || p.y < 8 || p.x > size.width - 8 || p.y > size.height - 8) continue
                        val big = town.tier == 1
                        val dot = if (big) 3.dp.toPx() else 2.dp.toPx()
                        val markerBounds = Rect(p, dot + labelGap)
                        // Share clearance when the home and capital dots overlap. Keep the town anchor fixed.
                        val overlapsHome = homeBounds?.overlaps(markerBounds) == true
                        if (overlapsHome) {
                            if (!big || taken.any { it.overlaps(markerBounds) }) continue
                        } else if (!free(markerBounds)) continue
                        val fill = measurer.measure(town.name, if (big) cityLabel else smallLabel, maxLines = 1)
                        val avoid = protectedArea?.takeUnless { it.contains(Offset(town.x, town.y)) }
                            ?.let { Rect(it.topLeft * total + o, it.bottomRight * total + o) }
                        val anchor = if (overlapsHome) Rect(
                            minOf(markerBounds.left, homeBounds.left), minOf(markerBounds.top, homeBounds.top),
                            maxOf(markerBounds.right, homeBounds.right), maxOf(markerBounds.bottom, homeBounds.bottom),
                        ) else markerBounds
                        val rect = townLabelBox(anchor, fill.size) { free(it) && avoid?.overlaps(it) != true } ?: continue
                        taken += markerBounds
                        taken += rect.inflate(labelGap)
                        if (!overlapsHome) {
                            drawCircle(colours.halo, dot + 1.5.dp.toPx(), p)
                            drawCircle(colours.ink, dot, p)
                        }
                        // Offset copies avoid renderer differences in text strokes.
                        val spread = 1.5f * density / 2.6f
                        for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) drawText(fill, color = colours.halo, topLeft = Offset(rect.left + 3 + dx * spread, rect.top + 2 + dy * spread))
                        drawText(fill, color = colours.ink, topLeft = Offset(rect.left + 3, rect.top + 2))
                    }
                    g.centres[homeKey]?.let { c ->
                        val p = Offset(c.x * total + o.x, c.y * total + o.y)
                        drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(cs.primary, 4.2.dp.toPx(), p)
                    }
                    // Routes first, under every mark: a faint dotted line through the places the reports put a target, a dashed step from
                    // its last report to where it is estimated by now, and a dashed line with a ring to where it is said to head.
                    if (tracked) {
                        val dotted = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1.2f * density, 3.2f * density))
                        val dashed = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4f * density, 4f * density))
                        // On a busy night routes cross into a tangle (a recorded night had 42 marks drawn at once): past 12 marks, only the
                        // chosen target shows where it came from and where it heads.
                        val busy = markers.size > 12
                        for (report in markers) {
                            val (trail, toward) = routes[report.id] ?: continue
                            val centre = pins.getValue(report.id) * total + o
                            val chosen = chosenReport?.id == report.id
                            val full = chosen || !busy
                            val a = report.alpha(now) * (if (chosen) 1f else 0.9f)
                            val line = (if (chosen) cs.primary else colours.ink).copy(alpha = a)
                            val points = trail.map { it * total + o }
                            if (full && points.size >= 2) {
                                val path = Path()
                                points.forEachIndexed { k, p -> if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                                drawPath(path, colours.halo.copy(alpha = a * 0.7f), style = Stroke(3.2f * density, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                                drawPath(path, line.copy(alpha = a * 0.8f), style = Stroke(1.8f * density, cap = androidx.compose.ui.graphics.StrokeCap.Round, pathEffect = dotted))
                            }
                            // Where it may be by now: a faint circle that grows with the time since the last report.
                            if (full) report.uncertaintyKm(now)?.let { km ->
                                val radius = km.toFloat() * map.unitsPerKm * total
                                if (radius > 10 * density) {
                                    drawCircle(line.copy(alpha = a * 0.07f), radius, centre)
                                    drawCircle(line.copy(alpha = a * 0.22f), radius, centre, style = Stroke(1f * density))
                                }
                            }
                            points.lastOrNull()?.takeIf { report.estimated && (it - centre).getDistance() > 3 * density }?.let { last ->
                                drawLine(line.copy(alpha = a * 0.6f), last, centre, 1.4f * density, pathEffect = dashed)
                                drawCircle(line.copy(alpha = a * 0.6f), 2f * density, last)
                            }
                            toward?.takeIf { full }?.let { t ->
                                val tp = t * total + o
                                if ((tp - centre).getDistance() > 14 * density) {
                                    drawLine(line.copy(alpha = a * 0.55f), centre, tp, 1.4f * density, pathEffect = dashed)
                                    drawCircle(line.copy(alpha = a * 0.55f), 3.5f * density, tp, style = Stroke(1.4f * density))
                                }
                            }
                        }
                    }
                    for (stack in stacks.asReversed()) {
                        val centre = pins.getValue(stack.first.id) * total + o
                        val chosen = chosenReport != null && chosenReport.id in stack.ids
                        val side = (if (chosen) 28 else if (stack.first.fused) 24 else 22) * density
                        val strength = stack.reports.maxOf { it.alpha(now) }
                        val ink = (if (chosen) cs.primary else colours.ink).copy(alpha = if (chosen) 1f else strength)
                        val shape = stack.type?.reportDrawable?.let(shapes::get)
                        drawReportMark(shape, centre, side, stack.direction, ink, colours.halo.copy(alpha = maxOf(strength, 0.6f)), stack.heading)
                        stack.badge?.let { label ->
                            // A document badge counts the marks that share the spot, including possible duplicates; × is a group size.
                            val heading = stack.heading
                            val above = heading != null && heading in 90f..180f
                            val dot = if (shape == null) centre else centre + Offset(side * .55f, side * (if (above) -.55f else .55f))
                            badges.getValue(label to stack.paper).draw(this, dot, cs.primary, cs.onPrimary, colours.halo,
                                (if (chosen) 3f else 1.5f) * density)
                        }
                    }
                }
                if (showWarningTypes) {
                    CivilWarningBadge(causesHere, districtSpecific,
                        Modifier.align(Alignment.TopStart).padding(12.dp).onSizeChanged { badgeSize = it })
                }
                if (offerOnMap) {
                    ua.olex.family.FamilyButton("Neptun", onToggleReports,
                        Modifier.align(Alignment.TopEnd).padding(12.dp).onSizeChanged { offerSize = it }
                            .semantics { contentDescription = "Enable Neptun reports" }, glyph = Glyph.ADD)
                }
                PlaceNamesToggle(cityLabels, setCityLabels,
                    Modifier.align(Alignment.BottomStart).padding(
                        start = if (inlineNames) 64.dp else 12.dp,
                        bottom = if (inlineNames) 12.dp else 64.dp))
                Box(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    MapButton(if (scale > 1.5f) Glyph.FULLSCREEN else Glyph.LOCATION_ON, if (scale > 1.5f) "Show all of Ukraine" else "Zoom to my area") {
                        if (scale > 1.5f) showCountry() else {
                            onSelect("")
                            request = { homeView().let { (s, off) -> animateTo(s, off) } }
                        }
                    }
                }
                if (onMap) {
                    val label = if (under.isEmpty()) "No alerts reported" else "$count under alert"
                    ua.olex.family.FamilyButton(label, { openList() },
                        Modifier.align(Alignment.BottomCenter).padding(start = 68.dp, end = 68.dp, bottom = 10.dp)
                            .semantics {
                                contentDescription = "Alerts and reports"
                                stateDescription = label
                            },
                        glyph = Glyph.VIEW_LIST)
                }
                // Mirror the place-name control without taking another row from the canvas.
                if (!inlineNames || box.width >= 264 * density) {
                    MapButton(Glyph.HISTORY, "Area log", Modifier.align(Alignment.BottomEnd).padding(
                        end = if (inlineNames) 64.dp else 12.dp,
                        bottom = if (inlineNames) 12.dp else 64.dp)) { onUpdates(0) }
                }
                MapButton(Glyph.INFO, "Map legend", Modifier.align(Alignment.BottomEnd).padding(12.dp)) { legend = true }
            }
        }
    }
    // A short window has one scroll container for the whole page. Nesting another list here
    // would consume scroll-to requests before the selected card came into view.
    val readings: @Composable (Modifier, Boolean) -> Unit = { pane, scroll ->
        Column(if (scroll) pane.verticalScroll(listState) else pane, verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
            if (showChosen) androidx.compose.runtime.key("chosen") {
                val active = chosenState == AirAlertState.ACTIVE || chosenState == AirAlertState.PARTIAL
                val dotKey = if (!active || '/' in selected) selected else oblastLine(selected).key
                androidx.compose.runtime.key(selected, selectedTown, selectedCommunity) {
                    if (!scroll && !still) LaunchedEffect(Unit) { selectionView.bringIntoView() }
                    Box(Modifier.bringIntoViewRequester(selectionView)) {
                        ChosenCard(placeTitle, placeLine, extraLine,
                            reserveTitleLine = chosenReport != null || selected in under, leading = {
                            if (chosenReport != null) ReportSymbol(chosenReport.mark.threat.type, chosenReport.direction)
                            else if (community != null || selected.isEmpty()) ua.olex.family.Symbol(Glyph.LOCATION_ON)
                            else LevelDot(if (active) colours.levelOf(air, dotKey) else if (chosenState == AirAlertState.UNKNOWN) colours.unknown else colours.land,
                                if (active) colours.edgeOf(air, dotKey) else colours.oblastLine, air.levelOf(dotKey).takeIf { active })
                        })
                    }
                }
            }
            if (homeOnly && extra.isNotEmpty()) androidx.compose.runtime.key("home-details") {
                FamilyRow(RowPlace.Alone, if (airKnown) "Home details" else "Last known home details", extra)
            }
            if (separateWarnings) {
                CivilWarningTypes(causesHere, districtSpecific)
            }
            if (sideHeader != null) androidx.compose.runtime.key("home") {
                Box(Modifier.padding(top = if (showChosen || showWarningTypes || (homeOnly && extra.isNotEmpty())) cardGap else 0.dp)) { sideHeader() }
            }
            if (!onMap) androidx.compose.runtime.key("under") {
                FamilyRow(RowPlace.Alone, alertHeading, when {
                    under.isNotEmpty() && air.hasFullCoverage && LocalDensity.current.fontScale > 1.3f -> count
                    under.isEmpty() -> emptyAlerts
                    !air.hasFullCoverage -> "$count · Incomplete data"
                    else -> "$count · View regional list"
                },
                    modifier = Modifier.padding(top = if (showChosen || showWarningTypes || (homeOnly && extra.isNotEmpty()) || sideHeader != null) cardGap else 0.dp)
                        .semantics { contentDescription = "Alerts and reports" },
                    trailing = { ua.olex.family.EntryIcon(Glyph.CHEVRON_RIGHT) },
                    leading = { ua.olex.family.EntryIcon(Glyph.VIEW_LIST) }) { openList() }
            }
        }
    }
    val overview: @Composable () -> Unit = {
        if (sideHeader != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UiTokens.sectionTitleGap)) {
                picture(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(UiTokens.sectionTitleGap)) {
                    reportBar()
                    readings(Modifier.weight(1f).fillMaxWidth(), true)
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (!constraints.hasBoundedHeight) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(UiTokens.sectionTitleGap)) {
                        picture(Modifier.fillMaxWidth().heightIn(min = 252.dp, max = 252.dp))
                        readings(Modifier.fillMaxWidth(), false)
                        reportBar()
                    }
                    return@BoxWithConstraints
                }
                val maxSheet = maxHeight * if (LocalDensity.current.fontScale > 1.3f) 0.56f else 0.46f
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(UiTokens.sectionTitleGap)) {
                    picture(Modifier.weight(1f).fillMaxWidth())
                    if (hasReading) readings(Modifier.fillMaxWidth().heightIn(max = maxSheet), true)
                    reportBar()
                }
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Small windows use the parent scroll viewport for the overview only.
        if (!constraints.hasBoundedHeight) overview()
        else ua.olex.family.PageHost(
            current = if (menuOpen) "details" else null, backFrom = { null },
            depth = { if (it == null) 0 else 1 }, onBack = { setMenuOpen(false) },
        ) { page ->
            if (page == null) overview() else detailsContent()
        }
    }
}

// The column already contributes the 2 dp join between adjacent rows.
private val cardGap = UiTokens.sectionTitleGap - UiTokens.rowGap

/** Each anchor is a reported locality. Do not average positions or spread them apart. */
internal fun reportStacks(ids: List<String>, pins: Map<String, Offset>, scale: Float, density: Float, radiusDp: Float = 18f): List<List<String>> {
    val groups = mutableListOf<MutableList<String>>()
    val radius = radiusDp * density
    ids.forEach { id ->
        val point = pins.getValue(id)
        val same = groups.firstOrNull { (pins.getValue(it.first()) - point).getDistance() * scale < radius }
        if (same == null) groups.add(mutableListOf(id)) else same.add(id)
    }
    return groups
}

private fun allReportsOutside(
    stacks: List<ReportStack>, pins: Map<String, Offset>, scale: Float, origin: Offset, box: IntSize,
): Boolean = stacks.none { stack ->
    val centre = pins.getValue(stack.first.id) * scale + origin
    centre.x >= 0f && centre.x < box.width && centre.y >= 0f && centre.y < box.height
}

/** Hit the closest drawn group, never the union of two overlapping touch areas. */
internal fun nearestReportStack(
    stacks: List<ReportStack>, pins: Map<String, Offset>, scale: Float, origin: Offset, tap: Offset, density: Float,
): ReportStack? {
    var best = 24f * density
    var result: ReportStack? = null
    for (stack in stacks) {
        val pin = pins[stack.first.id] ?: continue
        val distance = (pin * scale + origin - tap).getDistance()
        if (distance < best) {
            best = distance
            result = stack
        }
    }
    return result
}

private fun androidx.compose.foundation.lazy.LazyListScope.reportItems(
    reports: List<MapReport>, now: Instant, onChoose: (MapReport) -> Unit,
) {
    itemsIndexed(reports, key = { _, report -> "post:" + report.id }) { i, report ->
        FamilyRow(RowPlace(i == 0, i == reports.lastIndex), report.title, report.caption(now),
            leading = { ReportSymbol(report.mark.threat.type, report.direction) }) { onChoose(report) }
    }
}
