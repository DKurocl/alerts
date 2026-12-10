@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package ua.olex.alerts

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb

/** What a shared picture shows. It is drawn by [ShareImage], never by the screen, so it looks the same on every phone and theme. */
internal sealed interface ShareCard {
    val slug: String

    class Classes(val title: String, val subtitle: String, val days: List<Day>) : ShareCard {
        override val slug = "classes"
        class Day(val title: String, val note: String?, val rows: List<Row>)
        class Row(val time: String, val subject: String, val detail: String)
    }

    /** The alert map as it is now. Shapes are in map units; raions go over oblasts. */
    class Map(val title: String, val subtitle: String, val mapWidth: Int, val mapHeight: Int, val shapes: List<Shape>, val legend: List<Key> = emptyList()) : ShareCard {
        override val slug = "map"
        class Shape(val xs: IntArray, val ys: IntArray, val state: ua.olex.alerts.model.AirAlertState, val raion: Boolean, val level: ua.olex.alerts.model.AirAlertLevel?, val continuous: Boolean)
        /** One colour the picture uses and what it means: drawn under the map, so the picture reads without the app. */
        class Key(val label: String, val level: ua.olex.alerts.model.AirAlertLevel?, val continuous: Boolean, val partial: Boolean = false)
    }

    class Power(val date: String, val rows: List<Row>, val checked: String?) : ShareCard {
        override val slug = "power"
        class Row(val queue: String, val times: String)
    }
}

internal class SharePalette(val scheme: androidx.compose.material3.ColorScheme, val face: Typeface?) {
    companion object {
        fun font(context: android.content.Context): Typeface? =
            androidx.core.content.res.ResourcesCompat.getFont(context, ua.olex.family.R.font.google_sans_flex)

        fun of(scheme: androidx.compose.material3.ColorScheme, face: Typeface? = null) =
            SharePalette(scheme, face)

        fun of(context: android.content.Context): SharePalette {
            val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            val scheme = if (night == android.content.res.Configuration.UI_MODE_NIGHT_YES)
                androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context)
            return SharePalette(scheme, font(context))
        }
    }
}

internal object ShareImage {
    fun render(card: ShareCard, colors: SharePalette): Bitmap = ChatImage(colors).render(card)
}

/** Measures and paints the same text blocks so long ranges wrap without hiding another queue. */
private class ChatImage(private val palette: SharePalette) {
    private val scheme = palette.scheme
    private val width = 1080
    private val pad = 54
    private val inner = width - 2 * pad
    private var y = 48f
    private var canvas: Canvas? = null
    private val ink = scheme.onSurface.toArgb()
    private val muted = scheme.onSurfaceVariant.toArgb()
    private val accent = scheme.primary.toArgb()

    private fun label(value: String, size: Float, color: Int, weight: Int, x: Int = pad, top: Float = y, maxWidth: Int = width - pad - x, target: Canvas? = canvas): Float {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(palette.face ?: Typeface.SANS_SERIF, weight, false)
            fontFeatureSettings = "tnum"
        }
        val block = StaticLayout.Builder.obtain(value, 0, value.length, paint, maxWidth)
            .setIncludePad(false).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
        target?.withTranslation(x.toFloat(), top) { block.draw(this) }
        return block.height.toFloat()
    }

    private fun line() {
        canvas?.drawRect(pad.toFloat(), y, (width-pad).toFloat(), y+2, Paint().apply { color = scheme.outlineVariant.toArgb() })
    }

    private fun heading(title: String, detail: String) {
        y += label(title, 76f, ink, 550) + 8
        y += label(detail, 39f, muted, 450) + 38
    }

    private fun power(card: ShareCard.Power) {
        y += label("Khmelnytskyi oblast", 38f, accent, 550) + 12
        y += label("Power outages", 84f, ink, 570) + 4
        y += label(card.date, 46f, muted, 450) + 34
        val gap = 18
        val cellWidth = (inner - gap) / 2
        val inset = 28
        val textWidth = cellWidth - 2 * inset
        val surface = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scheme.surfaceContainer.toArgb() }
        val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scheme.primaryContainer.toArgb() }
        fun ranges(row: ShareCard.Power.Row, x: Int, top: Float, target: Canvas?): Float {
            return label(row.times, 43f, ink, 460, x + inset, top, textWidth, target)
        }
        card.rows.chunked(2).forEach { pair ->
            // Measure the longer column before painting either background.
            val origin = y
            val bodyHeight = pair.maxOf { ranges(it, pad, origin, null) }
            val h = 26f + 66 + 16 + bodyHeight + 24
            pair.forEachIndexed { column, row ->
                val x = pad + column * (cellWidth + gap)
                val left = x + inset
                canvas?.drawRoundRect(x.toFloat(), origin, (x + cellWidth).toFloat(), origin + h, 32f, 32f, surface)
                canvas?.drawRoundRect(left.toFloat(), origin + 24, left + 120f, origin + 90, 24f, 24f, badge)
                label(row.queue, 46f, scheme.onPrimaryContainer.toArgb(), 600, left + 20, origin + 29, 100)
                ranges(row, x, origin + 108, canvas)
            }
            y += h + gap
        }
        y += 8
        y += label(listOfNotNull("Khmelnytskoblenergo", card.checked?.let { "Checked " + it }).joinToString("  ·  "), 34f, muted, 400)
    }

    private fun classes(card: ShareCard.Classes) {
        heading(card.title, card.subtitle)
        for (day in card.days) {
            if (card.days.size > 1) {
                y += label(day.title, 46f, accent, 550) + 12
            }
            day.note?.let { y += label(it, 36f, muted, 400) + 12 }
            for (row in day.rows) {
                line()
                y += 18
                val time = label(row.time, 44f, accent, 550)
                val column = pad + 182
                val subject = label(row.subject, 47f, ink, 500, column)
                val detail = label(row.detail, 36f, muted, 400, column, y + subject + 5)
                y += maxOf(time, subject + detail + 5) + 18
            }
            y += 18
        }
    }

    private fun map(card: ShareCard.Map) {
        heading(card.title, card.subtitle)
        val scale = inner.toFloat() / card.mapWidth
        val top = y
        val colors = MapColors(scheme)
        fun partial(shape: ShareCard.Map.Shape) = androidx.compose.ui.graphics.lerp(colors.land, colors.alertFill(shape.level, shape.continuous), 0.55f).toArgb()
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas?.withTranslation(pad.toFloat(), top) {
            scale(scale, scale)
            fun path(shape: ShareCard.Map.Shape) = android.graphics.Path().apply {
                moveTo(shape.xs[0].toFloat(), shape.ys[0].toFloat())
                for (i in 1 until shape.xs.size) lineTo(shape.xs[i].toFloat(), shape.ys[i].toFloat())
                close()
            }
            card.shapes.forEach { shape ->
                pen.color = when (shape.state) {
                    ua.olex.alerts.model.AirAlertState.ACTIVE -> colors.alertFill(shape.level, shape.continuous).toArgb()
                    ua.olex.alerts.model.AirAlertState.PARTIAL -> partial(shape)
                    ua.olex.alerts.model.AirAlertState.UNKNOWN -> colors.unknown.toArgb()
                    else -> colors.land.toArgb()
                }
                drawPath(path(shape), pen)
            }
            // An alert is one shape with one edge, as in the app: outlined wide in its edge colour, then filled over, so the seams inside it vanish
            // and the light amber keeps a boundary on light land.
            val active = card.shapes.filter { it.state == ua.olex.alerts.model.AirAlertState.ACTIVE }
            pen.style = Paint.Style.STROKE
            pen.strokeJoin = Paint.Join.ROUND
            pen.strokeWidth = 4f / scale
            active.forEach { pen.color = edgeOf(colors, it.level, it.continuous).toArgb(); drawPath(path(it), pen) }
            pen.style = Paint.Style.FILL
            active.forEach { pen.color = colors.alertFill(it.level, it.continuous).toArgb(); drawPath(path(it), pen) }
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 1.7f / scale
            pen.color = scheme.outline.toArgb()
            card.shapes.filterNot { it.raion }.forEach { drawPath(path(it), pen) }
        }
        y += card.mapHeight * scale
        legend(card.legend, colors)
    }

    private fun edgeOf(colors: MapColors, level: ua.olex.alerts.model.AirAlertLevel?, continuous: Boolean) = when {
        continuous -> colors.occupiedEdge
        level == ua.olex.alerts.model.AirAlertLevel.YELLOW -> colors.yellowEdge
        else -> colors.alertEdge
    }

    private fun widthOf(value: String, size: Float, weight: Int): Float = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = Typeface.create(palette.face ?: Typeface.SANS_SERIF, weight, false)
        fontFeatureSettings = "tnum"
    }.measureText(value)

    /** The key under the map: a swatch in its edge and what it means, for every colour used, wrapping when the line is full. */
    private fun legend(keys: List<ShareCard.Map.Key>, colors: MapColors) {
        if (keys.isEmpty()) return
        val size = 34f
        val swatch = 30f
        val lineHeight = label("Ag", size, muted, 450, target = null)
        val rowHeight = lineHeight + 18
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        var x = pad.toFloat()
        var top = y + 30
        for (key in keys) {
            val itemWidth = swatch + 14 + widthOf(key.label, size, 450)
            if (x > pad && x + itemWidth > width - pad) { x = pad.toFloat(); top += rowHeight }
            val base = colors.alertFill(key.level, key.continuous)
            fill.color = (if (key.partial) androidx.compose.ui.graphics.lerp(colors.land, base, 0.55f) else base).toArgb()
            edge.color = edgeOf(colors, key.level, key.continuous).toArgb()
            val sy = top + (lineHeight - swatch) / 2
            canvas?.drawRoundRect(x, sy, x + swatch, sy + swatch, 9f, 9f, fill)
            canvas?.drawRoundRect(x, sy, x + swatch, sy + swatch, 9f, 9f, edge)
            label(key.label, size, muted, 450, x = (x + swatch + 14).toInt(), top = top)
            x += itemWidth + 40
        }
        y = top + lineHeight
    }

    private fun compose(card: ShareCard) {
        y = 48f
        when(card) {
            is ShareCard.Classes -> classes(card)
            is ShareCard.Map -> map(card)
            is ShareCard.Power -> power(card)
        }
    }

    fun render(card: ShareCard): Bitmap {
        compose(card)
        val bitmap = createBitmap(width, kotlin.math.ceil(y+48).toInt())
        canvas = Canvas(bitmap).apply { drawColor(scheme.surface.toArgb()) }
        compose(card)
        return bitmap
    }
}
