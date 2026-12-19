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
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

internal class BackdropKey(private val geometry: MapGeometry, private val air: AirSnapshot, private val view: MapViewport) {
    fun matches(g: MapGeometry, reading: AirSnapshot, viewport: MapViewport) =
        geometry === g && view == viewport && air.sameMapPaint(reading)
}

internal fun DrawScope.drawCivilLand(land: CivilLayers, colours: MapColors, total: Float, zoom: Float) {
    land.base.forEach { drawPath(it.path, it.fill) }
    val seam = 0.3f + 0.7f * ((zoom - 1f) / 2.5f).coerceIn(0f, 1f)
    val line = colours.raionLine.copy(alpha = colours.raionLine.alpha * seam)
    val seamStroke = Stroke(width = 0.7.dp.toPx() / total, join = StrokeJoin.Round)
    land.districts.forEach {
        drawPath(it.path, it.fill)
        drawPath(it.path, line, style = seamStroke)
    }
    // Paint the outlines together before filling neighbours, to avoid seams.
    val edgeStroke = Stroke(width = 1.4.dp.toPx() / total * 2, join = StrokeJoin.Round)
    land.alerts.forEach { drawPath(it.path, it.edge, style = edgeStroke) }
    land.alerts.forEach { drawPath(it.path, it.fill) }
}

internal fun DrawScope.drawOblastBorders(g: MapGeometry, colours: MapColors, total: Float) {
    val border = Stroke(width = 1.05.dp.toPx() / total, join = StrokeJoin.Round)
    val ink = colours.oblastLine.copy(alpha = 0.75f)
    g.oblastPaths.forEach { drawPath(it, ink, style = border) }
}

/** One native-resolution home view per composition. All interactive overlays stay live.
 * There is no scale-to-fit, no stale fallback and no disk image. */
internal class MapBackdrop(val colours: MapColors, private val density: Float) {
    private class Entry(val key: BackdropKey, val image: ImageBitmap)
    private var entry: Entry? = null
    var visited = false

    fun lookup(g: MapGeometry, air: AirSnapshot, view: MapViewport): ImageBitmap? =
        entry?.takeIf { it.key.matches(g, air, view) }?.image

    suspend fun prepare(g: MapGeometry, air: AirSnapshot, view: MapViewport) {
        // Bound the single RGBA buffer to 12.8 MB. Large windows keep their full vector detail.
        val (w, h) = view.size
        if (w <= 0 || h <= 0 || w.toLong() * h > 3_200_000 || view.zoom >= 5f || lookup(g, air, view) != null) return
        // Record the same vector commands with the same transform on the UI thread.
        // Only the immutable recording crosses threads. Never block a frame on rasterisation.
        val total = g.fit(view.size) * view.zoom
        val picture = Picture()
        val canvas = Canvas(picture.beginRecording(w, h))
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
            drawRect(colours.water)
            withTransform({ translate(view.origin.x, view.origin.y); scale(total, total, Offset.Zero) }) {
                drawCivilLand(CivilLayers(g, air, colours, MAP_ALERT_OPACITY), colours, total, view.zoom)
                drawOblastBorders(g, colours, total)
            }
        }
        picture.endRecording()
        val image = withContext(Dispatchers.Default) {
            try {
                Bitmap.createBitmap(picture).asImageBitmap()
            } catch (_: RuntimeException) {
                null // A hardware allocation may fail. The vector route is always available.
            }
        }
        if (image != null) entry = Entry(BackdropKey(g, air, view), image)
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
internal fun rememberMapBackdrop(state: AppState, onNow: Boolean): MapBackdrop {
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val density = LocalDensity.current.density
    val cache = remember(scheme, density) { MapBackdrop(MapColors(scheme), density) }
    val context = LocalContext.current.applicationContext
    val latest = rememberUpdatedState(state)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val enabled = onNow && canPrepareBackdrop()
    LaunchedEffect(cache, enabled) {
        if (!enabled || cache.visited) return@LaunchedEffect
        // Let the launch transition and the first local reads finish. Exiting Now cancels this work.
        delay(850)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val air = latest.value.air ?: return@LaunchedEffect
        val g = CivilMapGeometry.cached ?: return@LaunchedEffect
        val home = latest.value.schedule.settings?.raion ?: return@LaunchedEffect
        val pixels = withContext(Dispatchers.IO) {
            context.getSharedPreferences("civil-map", Context.MODE_PRIVATE).getLong(HOME_VIEW_SIZE, 0L)
        }
        if (pixels == 0L) return@LaunchedEffect
        val box = IntSize((pixels shr 32).toInt(), pixels.toInt())
        if (box.width <= 0 || box.height <= 0) return@LaunchedEffect
        val key = "$HOME_OBLAST/$home"
        withContext(Dispatchers.Default) { g.townsFrom(key) }
        cache.prepare(g, air, g.homeViewport(box, key))
    }
    return cache
}

@Composable
internal fun MapBackdrop.HomeViewportEffect(g: MapGeometry, home: String, box: IntSize, air: AirSnapshot, prefs: SharedPreferences) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val enabled = canPrepareBackdrop()
    LaunchedEffect(this, g, home, box, air, enabled) {
        visited = true
        if (!enabled || box.width <= 0 || box.height <= 0) return@LaunchedEffect
        val pixels = (box.width.toLong() shl 32) or box.height.toLong()
        if (prefs.getLong(HOME_VIEW_SIZE, 0L) != pixels) prefs.edit { putLong(HOME_VIEW_SIZE, pixels) }
        val view = g.homeViewport(box, home)
        if (lookup(g, air, view) == null) {
            delay(500)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) prepare(g, air, view)
        }
    }
}
