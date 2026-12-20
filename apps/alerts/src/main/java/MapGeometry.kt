package ua.olex.alerts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.model.MapOutline
import ua.olex.alerts.model.UkraineMap

/** Map coordinates. Tiers 1, 2 and 3 correspond to oblast, raion and hromada centres. */
internal class Town(val tier: Int, val x: Float, val y: Float, val name: String)

internal fun parseTowns(text: String, map: UkraineMap): List<Town> = text.lineSequence().mapNotNull { line ->
    val f = line.split('|')
    if (f.size < 4) return@mapNotNull null
    val at = map.project(f[1].toDouble(), f[2].toDouble())
    Town(f[0].toInt(), at.first, at.second, f[3])
}.toList()

internal class MapGeometry(val map: UkraineMap, val hromadas: List<Hromada>, townsText: String = "") {
    val towns: List<Town> = parseTowns(townsText, map)
    // Smooth the outline through consecutive segment midpoints.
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

internal class MapColors(cs: androidx.compose.material3.ColorScheme) {
    val dark = cs.surface.luminance() < 0.5f
    // Wallpaper colours can make the water blend into the page.
    val water = if (dark) Color(0xFF1A2330) else Color(0xFFD5DEE8)
    val land = if (dark) androidx.compose.ui.graphics.lerp(cs.surfaceContainerHighest, cs.onSurface, 0.06f) else cs.surfaceContainerLowest
    val raionLine = cs.onSurfaceVariant.copy(alpha = if (dark) 0.22f else 0.2f)
    val oblastLine = cs.onSurfaceVariant.copy(alpha = 0.55f)
    // Fixed dark-theme red keeps area fills distinct from amber. Missing levels use red.
    val alert = if (dark) Color(0xFFE5383B) else cs.error
    val alertEdge = if (dark) Color(0xFFFF8A80) else cs.onErrorContainer
    // Amber needs a darker boundary against a light map.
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
