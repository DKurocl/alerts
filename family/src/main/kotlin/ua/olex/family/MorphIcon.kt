package ua.olex.family

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Where one part of an icon stands: a pivot, a shift, a turn, a stretch (also along one axis). */
class PartPose {
    var px = 480f; var py = -480f
    var dx = 0f; var dy = 0f
    var rotation = 0f   // degrees
    var sx = 1f; var sy = 1f
    var axis = 0f       // degrees: sx and sy apply along this axis and across it
    fun reset(cx: Float = 480f, cy: Float = -480f) { px = cx; py = cy; dx = 0f; dy = 0f; rotation = 0f; sx = 1f; sy = 1f; axis = 0f }

    /** The 2x3 affine matrix (a b c d e f) of this pose: x' = a x + c y + e, y' = b x + d y + f. */
    fun matrix(m: FloatArray) {
        val r = rotation * (PI.toFloat() / 180f); val q = axis * (PI.toFloat() / 180f)
        val cr = cos(r); val sr = sin(r); val cq = cos(q); val sq = sin(q)
        val b11 = sx * cq * cq + sy * sq * sq; val b12 = (sx - sy) * cq * sq; val b22 = sx * sq * sq + sy * cq * cq
        val a = cr * b11 - sr * b12; val c = cr * b12 - sr * b22
        val b = sr * b11 + cr * b12; val d = sr * b12 + cr * b22
        m[0] = a; m[1] = b; m[2] = c; m[3] = d
        m[4] = px + dx - (a * px + c * py); m[5] = py + dy - (b * px + d * py)
    }
}

typealias PartFn = (part: Int, t: Float, pose: PartPose) -> Unit

/**
 * An icon that morphs. Its parts are the outline and filled masters of a Material Symbol (the same
 * contours at FILL 0 and FILL 1), so choosing it truly morphs one into the other, while each part
 * also moves in its own way: [on] plays when it is chosen, [off] when it is let go. Poses at the
 * start and the end of a gesture are the rest pose, so a gesture can be cut and replaced mid-way.
 */
class MorphIcon(val name: String, val contours: List<GlyphContour>, val on: PartFn, val off: PartFn, val onMs: Int = 380, val offMs: Int = 300) {
    /** Centre of each part at rest, in glyph units (y down, negative). */
    val centres: List<Pair<Float, Float>> = contours.map { c ->
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in c.empty.indices step 2) { minX = min(minX, c.empty[i]); maxX = max(maxX, c.empty[i]); minY = min(minY, c.empty[i + 1]); maxY = max(maxY, c.empty[i + 1]) }
        for (i in c.solid.indices step 2) { minX = min(minX, c.solid[i]); maxX = max(maxX, c.solid[i]); minY = min(minY, c.solid[i + 1]); maxY = max(maxY, c.solid[i + 1]) }
        ((minX + maxX) / 2f) to ((minY + maxY) / 2f)
    }

    /** Builds the whole icon for [fill] (0 outline, 1 filled) with each part's matrix from [matrices] (6 floats per part). */
    fun build(fill: Float, matrices: FloatArray, into: Path) {
        into.reset()
        contours.forEachIndexed { index, c ->
            val o = index * 6
            val a = matrices[o]; val b = matrices[o + 1]; val cc = matrices[o + 2]; val d = matrices[o + 3]; val e = matrices[o + 4]; val f = matrices[o + 5]
            fun vx(i: Int) = c.empty[i] + (c.solid[i] - c.empty[i]) * fill
            fun vy(i: Int) = c.empty[i + 1] + (c.solid[i + 1] - c.empty[i + 1]) * fill
            fun x(i: Int) = a * vx(i) + cc * vy(i) + e
            fun y(i: Int) = b * vx(i) + d * vy(i) + f
            var k = 0
            for (op in c.ops) when (op) {
                'M' -> { into.moveTo(x(k), y(k)); k += 2 }
                'L' -> { into.lineTo(x(k), y(k)); k += 2 }
                'Q' -> { into.quadraticTo(x(k), y(k), x(k + 2), y(k + 2)); k += 4 }
                'C' -> { into.cubicTo(x(k), y(k), x(k + 2), y(k + 2), x(k + 4), y(k + 4)); k += 6 }
            }
            into.close()
        }
    }

    fun evaluate(fn: PartFn, t: Float, out: FloatArray) {
        val pose = PartPose()
        contours.indices.forEach { i ->
            pose.reset(centres[i].first, centres[i].second)
            if (t > 0f && t < 1f) fn(i, t, pose)
            pose.matrix(scratch); System.arraycopy(scratch, 0, out, i * 6, 6)
        }
    }
    private val scratch = FloatArray(6)
}

/** The bar's icons: outline and filled masters of each Material Symbol, and a move for the few whose object does something. */
object MorphIcons {
    private val cache = HashMap<String, MorphIcon>()

    fun of(name: String): MorphIcon = cache.getOrPut(name) { build(name) }

    private fun data(name: String): List<GlyphContour> = when (name) {
        "home" -> MorphGlyphData.HOME; "search" -> MorphGlyphData.SEARCH; "queue_music" -> MorphGlyphData.QUEUE_MUSIC; "apps" -> MorphGlyphData.APPS
        "menu_book" -> MorphGlyphData.MENU_BOOK; "auto_stories" -> MorphGlyphData.AUTO_STORIES; "folder" -> MorphGlyphData.FOLDER; "settings" -> MorphGlyphData.SETTINGS
        "notifications" -> MorphGlyphData.NOTIFICATIONS; "download" -> MorphGlyphData.DOWNLOAD; "movie" -> MorphGlyphData.MOVIE; "tv" -> MorphGlyphData.TV
        "person" -> MorphGlyphData.PERSON; "explore" -> MorphGlyphData.EXPLORE; "library_music" -> MorphGlyphData.LIBRARY_MUSIC; "storage" -> MorphGlyphData.STORAGE
        "schedule" -> MorphGlyphData.SCHEDULE; "history" -> MorphGlyphData.HISTORY; "computer" -> MorphGlyphData.COMPUTER; "headphones" -> MorphGlyphData.HEADPHONES
        "bolt" -> MorphGlyphData.BOLT; "shield" -> MorphGlyphData.SHIELD; "widgets" -> MorphGlyphData.WIDGETS; "map" -> MorphGlyphData.MAP
        "play_circle" -> MorphGlyphData.PLAY_CIRCLE; "bookmark" -> MorphGlyphData.BOOKMARK; "star" -> MorphGlyphData.STAR; "cloud" -> MorphGlyphData.CLOUD
        "lock" -> MorphGlyphData.LOCK; "battery_full" -> MorphGlyphData.BATTERY_FULL; "sync" -> MorphGlyphData.SYNC; "description" -> MorphGlyphData.DESCRIPTION
        "image" -> MorphGlyphData.IMAGE; "radar" -> MorphGlyphData.RADAR; "emoji_objects" -> MorphGlyphData.EMOJI_OBJECTS; "school" -> MorphGlyphData.SCHOOL
        "bar_chart" -> MorphGlyphData.BAR_CHART
        else -> throw IllegalArgumentException("No morph icon named $name")
    }

    /** Every icon that has been drawn, for tests and galleries. */
    val names = listOf("home", "search", "queue_music", "apps", "menu_book", "auto_stories", "folder", "settings", "notifications", "download", "movie", "tv", "person", "explore",
        "library_music", "storage", "schedule", "history", "computer", "headphones", "bolt", "shield", "widgets", "map", "play_circle", "bookmark", "star", "cloud", "lock", "battery_full", "sync", "description", "image",
        "radar", "emoji_objects", "school", "bar_chart")

    private fun build(name: String): MorphIcon {
        val contours = data(name)
        val (on, ms) = gestures[name] ?: (NONE to 0)
        return MorphIcon(name, contours, on, NONE, onMs = ms, offMs = 0)
    }

    /** No move: the icon only changes from outline to filled, as Contacts' older bar does. */
    val NONE: PartFn = { _, _, _ -> }

    /** Icons with a move of their own, for tests and galleries. */
    val moving: Set<String> get() = gestures.keys

    /*
     * Measured on Google Clock (owner's recording, 5 Dec 2026, pixel change per frame): the icon fills at once, in the first frame, and is
     * outlined at once when let go. Then each Clock icon seen makes one calm move of about 400 to 450 ms: the globe turns two meridians round
     * (about 90 degrees), the hourglass turns over and fills, the stopwatch hand sweeps, a z rises over the bed. No wind up, no squash,
     * no bounce, nothing on letting go. (Contacts' older bar keeps its icons still.) Each move here starts and ends at rest, so it can be cut short.
     */
    private val gestures: Map<String, Pair<PartFn, Int>> = mapOf(
        // The bell rings: two swings from its top that die away; the clapper swings against it.
        "notifications" to ({ i: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -880f; p.rotation = (if (i == 2) -1f else 1f) * ring(seg(t, 0.08f, 1f), 12f) } to 500),
        // The radar sweeps once round; the rings answer the ping from the middle out, one after another.
        "radar" to ({ i: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -480f
            if (i == 2) p.rotation = 360f * glide(t)
            else { val from = if (i == 1) 0.12f else 0.24f; val s = 1f + (if (i == 1) 0.07f else 0.05f) * bump(t, from, from + 0.42f); p.sx = s; p.sy = s } } to 650),
        // The bulb sways from its cap as the bell does, and its filament glows up once.
        "emoji_objects" to ({ i: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -100f; p.rotation = ring(seg(t, 0.08f, 1f), 9f)
            if (i == 5) { p.px = 480f; p.py = -520f; val s = 1f + 0.22f * bump(t, 0.08f, 0.45f); p.sx = s; p.sy = s } } to 560),
        // The cap is tossed: it rises tilted, lands and rocks a little.
        "school" to ({ _: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -200f; val up = bump(t, 0.08f, 0.5f)
            p.dy = -100f * up; p.rotation = -12f * up + ring(seg(t, 0.5f, 1f), 7f, 1.5f) } to 600),
        // The bars grow one after another from the left and settle.
        "bar_chart" to ({ i: Int, t: Float, p: PartPose -> val d = 0.08f + 0.12f * (2 - i); p.px = 480f; p.py = -160f
            val g = ring(seg(t, d, d + 0.6f), 1f, 0.75f); p.sy = 1f + 0.26f * (if (g < 0f) g * 0.4f else g) } to 600),
        // The gear turns an eighth of a turn.
        "settings" to ({ _: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -480f; p.rotation = 45f * glide(t) } to 420),
        // The needle swings round once and settles north.
        "explore" to ({ i: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -480f; if (i <= 1) p.rotation = 360f * glide(t) } to 450),
        // The arrows turn half a round.
        "sync" to ({ _: Int, t: Float, p: PartPose -> p.px = 480f; p.py = -480f; p.rotation = 180f * glide(t) } to 450),
        // The arrow drops into the tray and comes back up.
        "download" to ({ i: Int, t: Float, p: PartPose -> if (i == 0) p.dy = 60f * kotlin.math.sin(PI.toFloat() * glide(t)) } to 420),
    )

    /*
     * The pace of Clock's globe, measured per frame: still for the first 40 ms (the fill comes first), gathering speed to about 120 ms,
     * fastest from 120 to 220 ms, then a long slow stop at about 420 ms. Material's standard curve after a short wait matches it.
     */
    private fun glide(t: Float) = standard.transform(seg(t, 0.09f, 1f))
    private val standard = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** A swing that dies away by the end: [cycles] cycles, two by default. */
    private fun ring(t: Float, amp: Float, cycles: Float = 2f): Float { val k = t.coerceIn(0f, 1f); return amp * sin(2f * PI.toFloat() * cycles * k) * (1f - k) * (1f - k) }
}

/**
 * An icon that changes between outline and filled at once and, if its object does something, plays one calm move when it is chosen.
 * Interruptible: a move cut short hands its current pose on instead of jumping. Nothing animates at rest or when let go, and in Battery
 * Saver it only changes fill.
 */
@Composable
fun MorphSymbol(icon: MorphIcon, active: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = LocalContentColor.current) {
    val still = LocalPowerSave.current
    val n = icon.contours.size
    val fill = remember { Animatable(if (active) 1f else 0f) }
    val time = remember { Animatable(1f) }
    val phaseOn = remember { mutableStateOf(active) }
    val seen = remember { mutableStateOf(active) }
    val from = remember { FloatArray(n * 6).also { identity(it) } }
    val handing = remember { mutableStateOf(false) }
    LaunchedEffect(active, still) {
        if (active == seen.value && !still) return@LaunchedEffect
        if (still) { fill.snapTo(if (active) 1f else 0f); time.snapTo(1f); seen.value = active; phaseOn.value = active; return@LaunchedEffect }
        // Freeze where the running gesture is, so the next one starts from there.
        icon.evaluate(if (phaseOn.value) icon.on else icon.off, time.value, from)
        handing.value = time.value < 1f
        seen.value = active; phaseOn.value = active
        time.snapTo(0f)
        // Fill and outline change at once, as Google's bar does (measured: complete within one or two frames at 120 Hz).
        fill.snapTo(if (active) 1f else 0f)
        if (!active || icon.onMs <= 0) { time.snapTo(1f); handing.value = false; return@LaunchedEffect }
        time.animateTo(1f, tween(icon.onMs, easing = LinearEasing))
        handing.value = false
    }
    val path = remember { Path() }
    val now = remember { FloatArray(n * 6) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier.size(size)) {
        val t = time.value
        icon.evaluate(if (phaseOn.value) icon.on else icon.off, t, now)
        if (handing.value) {
            val w = seg(t, 0f, 0.2f).let { it * it * (3f - 2f * it) }
            for (i in now.indices) now[i] = from[i] + (now[i] - from[i]) * w
        }
        icon.build(fill.value.coerceIn(0f, 1f), now, path)
        paint.color = color.toArgb()
        val native = drawContext.canvas.nativeCanvas
        native.save(); native.scale(this.size.minDimension / 960f, this.size.minDimension / 960f); native.translate(0f, 960f)
        native.drawPath(path.asAndroidPath(), paint); native.restore()
    }
}

private fun identity(m: FloatArray) { for (i in 0 until m.size / 6) { m[i * 6] = 1f; m[i * 6 + 1] = 0f; m[i * 6 + 2] = 0f; m[i * 6 + 3] = 1f; m[i * 6 + 4] = 0f; m[i * 6 + 5] = 0f } }
