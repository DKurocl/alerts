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

internal fun parseTowns(text: String, map: UkraineMap): List<Town> = text.lineSequence().mapNotNull { line ->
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
    // Per-ring bounds include islands. The centroid lookup below only keeps the largest ring.
    val oblastBounds = oblastPaths.map { it.getBounds() }
    val raionBounds = raionPaths.map { it.getBounds() }
    // Some districts have several rings. Keep every part and reuse it across selection and repaint.
    private val pathsByKey = buildMap<String, MutableList<Path>> {
        map.oblasts.forEachIndexed { i, area -> getOrPut(area.key) { mutableListOf() }.add(oblastPaths[i]) }
        map.raions.forEachIndexed { i, area -> getOrPut(area.key) { mutableListOf() }.add(raionPaths[i]) }
    }
    fun pathsFor(key: String): List<Path> = pathsByKey[key].orEmpty()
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

    // Only the selected district affects label priority. Reuse one ordering across tab visits.
    private var orderedFor: String? = null
    private var orderedTowns: List<Town> = emptyList()

    @Synchronized fun townsFrom(homeKey: String): List<Town> {
        if (orderedFor == homeKey) return orderedTowns
        val home = centres[homeKey]
        orderedTowns = towns.sortedWith(compareBy({ it.tier }, { t ->
            home?.let { (it.x - t.x) * (it.x - t.x) + (it.y - t.y) * (it.y - t.y) } ?: 0f
        }))
        orderedFor = homeKey
        return orderedTowns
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
    // Missing observations need a distinct neutral even when the water and land are almost identical.
    val unknown = androidx.compose.ui.graphics.lerp(land, cs.onSurface, 0.62f)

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


internal object CivilMapGeometry {
    @Volatile var cached: MapGeometry? = null
        private set

    // Widgets only need the outlines. Share this parse without loading towns or hromadas in their process.
    private val outlineLock = Any()
    private var outlines: UkraineMap? = null
    fun outlines(assets: android.content.res.AssetManager): UkraineMap = synchronized(outlineLock) {
        outlines ?: assets.open("map.txt").bufferedReader().use { UkraineMap.parse(it.readText()) }
            .also { outlines = it }
    }

    @Synchronized fun load(assets: android.content.res.AssetManager): MapGeometry =
        cached ?: MapGeometry(
            outlines(assets),
            readHromadas(assets.open("hromadas.bin")),
            assets.open("towns.txt").bufferedReader().use { it.readText() }
        ).also { cached = it }
}

internal suspend fun prepareCivilMap(assets: android.content.res.AssetManager) {
    if (CivilMapGeometry.cached == null) withContext(Dispatchers.Default) { CivilMapGeometry.load(assets) }
}
