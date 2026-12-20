package ua.olex.alerts

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Picture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import ua.olex.alerts.data.AirSnapshot

internal const val MAP_ALERT_OPACITY = 0.92f

internal data class MapViewport(val size: IntSize, val zoom: Float, val origin: Offset)

internal fun MapGeometry.fit(box: IntSize) = minOf(box.width * 0.94f / map.width, box.height * 0.94f / map.height)

internal fun MapGeometry.clampView(box: IntSize, o: Offset, zoom: Float): Offset {
    val cw = map.width * fit(box) * zoom
    val ch = map.height * fit(box) * zoom
    val x = if (cw <= box.width) (box.width - cw) / 2 else o.x.coerceIn(box.width - cw, 0f)
    val y = if (ch <= box.height) (box.height - ch) / 2 else o.y.coerceIn(box.height - ch, 0f)
    return Offset(x, y)
}

internal fun MapGeometry.homeViewport(box: IntSize, homeKey: String): MapViewport {
    val c = centres[homeKey] ?: return MapViewport(box, 1f, clampView(box, Offset.Zero, 1f))
    val b = fit(box)
    val roomX = minOf(c.x, map.width - c.x).coerceAtLeast(1f)
    val roomY = minOf(c.y, map.height - c.y).coerceAtLeast(1f)
    val s = maxOf(2.4f, box.width / (2f * b * roomX), box.height / (2f * b * roomY)).coerceAtMost(6f)
    return MapViewport(box, s, clampView(box, Offset(box.width / 2f - c.x * b * s, box.height / 2f - c.y * b * s), s))
}

// A new check time or a different start time does not change a fill. Missing district data
// and a known empty set must stay distinct (see AirSnapshot.stateOf).
private fun AirSnapshot.sameMapPaint(other: AirSnapshot): Boolean =
    this === other || (states == other.states && levels == other.levels && activeRaions?.keys == other.activeRaions?.keys)

internal const val MAX_MAP_PIXELS = 3_200_000

/** Spend any spare pixels on the area a finger can reveal at the same zoom.
 * Padding is integral so the home view uses exactly the original pixel grid. */
internal fun MapGeometry.panWindow(view: MapViewport): MapViewport {
    val (w, h) = view.size
    if (w <= 0 || h <= 0 || w.toLong() * h > MAX_MAP_PIXELS) return view
    val scale = fit(view.size) * view.zoom
    val extraHeight = kotlin.math.ceil(map.height * scale - h).toInt().coerceIn(0, minOf(h / 3, MAX_MAP_PIXELS / w - h))
    val height = h + extraHeight
    val extraWidth = kotlin.math.ceil(map.width * scale - w).toInt().coerceIn(0, minOf(w * 5 / 4, MAX_MAP_PIXELS / height - w))
    fun before(origin: Float, length: Float, window: Int, extra: Int): Float {
        val available = kotlin.math.ceil(-origin).toInt().coerceIn(0, extra)
        val after = kotlin.math.ceil(length + origin - window).toInt().coerceIn(0, extra)
        return minOf(available, maxOf(extra / 2, extra - after)).toFloat()
    }
    val padding = Offset(before(view.origin.x, map.width * scale, w, extraWidth),
        before(view.origin.y, map.height * scale, h, extraHeight))
    return MapViewport(IntSize(w + extraWidth, height), view.zoom, view.origin + padding)
}

internal class BackdropKey(
    private val geometry: MapGeometry, private val air: AirSnapshot, private val view: MapViewport,
    val window: MapViewport = view,
) {
    fun matches(g: MapGeometry, reading: AirSnapshot, viewport: MapViewport): Boolean {
        if (geometry !== g || view.size != viewport.size || view.zoom != viewport.zoom || !air.sameMapPaint(reading)) return false
        val offset = viewport.origin - window.origin
        return offset.x <= 0f && offset.y <= 0f && -offset.x <= window.size.width - view.size.width &&
            -offset.y <= window.size.height - view.size.height
    }
}

internal fun DrawScope.drawCivilLand(land: CivilLayers, colours: MapColors, total: Float, zoom: Float, visible: Rect? = null) {
    land.base.forEach { if (visible == null || it.bounds.overlaps(visible)) drawPath(it.path, it.fill) }
    val seam = 0.3f + 0.7f * ((zoom - 1f) / 2.5f).coerceIn(0f, 1f)
    val line = colours.raionLine.copy(alpha = colours.raionLine.alpha * seam)
    val seamStroke = Stroke(width = 0.7.dp.toPx() / total, join = StrokeJoin.Round)
    land.districts.forEach {
        if (visible != null && !it.bounds.overlaps(visible)) return@forEach
        drawPath(it.path, it.fill)
        drawPath(it.path, line, style = seamStroke)
    }
    // Paint the outlines together before filling neighbours, to avoid seams.
    val edgeStroke = Stroke(width = 1.4.dp.toPx() / total * 2, join = StrokeJoin.Round)
    land.alerts.forEach { if (visible == null || it.bounds.overlaps(visible)) drawPath(it.path, it.edge, style = edgeStroke) }
    land.alerts.forEach { if (visible == null || it.bounds.overlaps(visible)) drawPath(it.path, it.fill) }
}

internal fun DrawScope.drawOblastBorders(g: MapGeometry, colours: MapColors, total: Float, visible: Rect? = null) {
    val border = Stroke(width = 1.05.dp.toPx() / total, join = StrokeJoin.Round)
    val ink = colours.oblastLine.copy(alpha = 0.75f)
    g.oblastPaths.forEachIndexed { i, path ->
        if (visible == null || g.oblastBounds[i].overlaps(visible)) drawPath(path, ink, style = border)
    }
}

internal fun DrawScope.drawCommunityBorders(g: MapGeometry, colours: MapColors, total: Float, visible: Rect) {
    val stroke = Stroke(width = 0.65.dp.toPx() / total)
    val ink = colours.ink.copy(alpha = 0.46f)
    for (community in g.hromadas) if (community.bounds.overlaps(visible)) {
        drawPath(community.outline, ink, style = stroke)
    }
}

/** One native-resolution window per composition. All interactive overlays stay live.
 * There is no scale-to-fit, no stale fallback and no disk image. */
internal class MapBackdrop(val colours: MapColors, private val density: Float) {
    class Entry(val key: BackdropKey, val image: ImageBitmap)
    private var entry: Entry? = null
    var visited = false

    fun lookup(g: MapGeometry, air: AirSnapshot, view: MapViewport): Entry? =
        entry?.takeIf { it.key.matches(g, air, view) }

    suspend fun prepare(g: MapGeometry, air: AirSnapshot, view: MapViewport) {
        // Bound the single RGBA buffer to 12.8 MB. Large windows keep their full vector detail.
        val (w, h) = view.size
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_MAP_PIXELS || view.zoom <= 1f || lookup(g, air, view) != null) return
        // Record the same vector commands with the same transform on the UI thread.
        // Only the immutable recording crosses threads. Never block a frame on rasterisation.
        val total = g.fit(view.size) * view.zoom
        val window = g.panWindow(view)
        val picture = Picture()
        val canvas = Canvas(picture.beginRecording(window.size.width, window.size.height))
        val pixels = Size(window.size.width.toFloat(), window.size.height.toFloat())
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, canvas, pixels) {
            drawRect(colours.water)
            withTransform({ translate(window.origin.x, window.origin.y); scale(total, total, Offset.Zero) }) {
                val visible = Rect(-window.origin.x / total, -window.origin.y / total,
                    (pixels.width - window.origin.x) / total, (pixels.height - window.origin.y) / total)
                    .inflate(3.dp.toPx() / total)
                drawCivilLand(CivilLayers(g, air, colours, MAP_ALERT_OPACITY), colours, total, view.zoom, visible)
                if (view.zoom >= 5f) drawCommunityBorders(g, colours, total, visible)
                drawOblastBorders(g, colours, total, visible)
            }
        }
        picture.endRecording()
        val image = withContext(Dispatchers.Default) {
            try {
                Bitmap.createBitmap(picture).also { it.prepareToDraw() }.asImageBitmap()
            } catch (_: RuntimeException) {
                null // A hardware allocation may fail. The vector route is always available.
            }
        }
        if (image != null) entry = Entry(BackdropKey(g, air, view, window), image)
    }
}

// Only the last measured width and height, never a location or a rendered image.
private const val HOME_VIEW_SIZE = "homeViewSize"

@Composable
private fun canPrepareBackdrop(): Boolean {
    val view = LocalView.current
    return view.isHardwareAccelerated && !ua.olex.family.LocalPowerSave.current &&
        view.context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice != true
}

@Composable
internal fun rememberMapBackdrop(state: AppState, onNow: Boolean, labels: TextMeasurer): MapBackdrop {
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val density = LocalDensity.current.density
    val type = androidx.compose.material3.MaterialTheme.typography
    val cache = remember(scheme, density) { MapBackdrop(MapColors(scheme), density) }
    val context = LocalContext.current.applicationContext
    val latest = rememberUpdatedState(state)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val enabled = onNow && state.air != null && state.schedule.settings != null && canPrepareBackdrop()
    LaunchedEffect(cache, enabled, labels, type) {
        if (!enabled || cache.visited) return@LaunchedEffect
        // Start after Now has a snapshot and can draw. Leaving Now cancels the preparation.
        androidx.compose.runtime.withFrameNanos { }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val (pixels, showCities) = withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences("civil-map", Context.MODE_PRIVATE)
            prefs.getLong(HOME_VIEW_SIZE, 0L) to prefs.getBoolean("cities", true)
        }
        if (pixels == 0L) return@LaunchedEffect
        val box = IntSize((pixels shr 32).toInt(), pixels.toInt())
        if (box.width <= 0 || box.height <= 0) return@LaunchedEffect
        val home = latest.value.schedule.settings?.raion ?: return@LaunchedEffect
        val key = "$HOME_OBLAST/$home"
        // MainActivity starts the same synchronized loader after first draw. Join it off the UI thread.
        val g = withContext(Dispatchers.Default) {
            CivilMapGeometry.load(context.assets).also { it.townsFrom(key) }
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val air = latest.value.air ?: return@LaunchedEffect
        val view = g.homeViewport(box, key)
        cache.prepare(g, air, view)
        if (!showCities || view.zoom < 1.5f || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        // Warm only the capital labels in the initial viewport. Placement and
        // collision checks always use current canvas bounds when the map opens.
        val style = type.labelMedium.copy(letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
        val scale = g.fit(box) * view.zoom
        for (town in g.townsFrom(key)) {
            if (town.tier > 1) break
            val x = town.x * scale + view.origin.x
            val y = town.y * scale + view.origin.y
            if (x in 8f..box.width - 8f && y in 8f..box.height - 8f) {
                labels.measure(town.name, style, maxLines = 1)
            }
        }
    }
    return cache
}

@Composable
internal fun MapBackdrop.ViewportEffect(
    g: MapGeometry, box: IntSize, air: AirSnapshot, prefs: SharedPreferences, viewport: () -> MapViewport,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val enabled = canPrepareBackdrop()
    val currentView = rememberUpdatedState(viewport)
    LaunchedEffect(this, g, box, air, enabled) {
        visited = true
        if (!enabled || box.width <= 0 || box.height <= 0) return@LaunchedEffect
        val pixels = (box.width.toLong() shl 32) or box.height.toLong()
        if (prefs.getLong(HOME_VIEW_SIZE, 0L) != pixels) prefs.edit { putLong(HOME_VIEW_SIZE, pixels) }
        // A gesture only moves the existing image or uses vectors. Replace the single
        // buffer once the new view has settled, cancelling work on the next gesture.
        androidx.compose.runtime.snapshotFlow { currentView.value() }.collectLatest { view ->
            if (view.zoom <= 1f || lookup(g, air, view) != null) return@collectLatest
            delay(400)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) prepare(g, air, view)
        }
    }
}
