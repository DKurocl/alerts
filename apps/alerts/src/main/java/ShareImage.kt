package ua.olex.alerts

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb

/** What a shared picture shows. It is drawn by [ShareImage], never by the screen, so it looks the same on every phone and theme. */
internal sealed interface ShareCard {
    val slug: String

    class Classes(val title: String, val subtitle: String, val days: List<Day>) : ShareCard {
        override val slug = "classes"
        class Day(val title: String, val note: String?, val rows: List<Row>)
        class Row(val time: String, val subject: String, val detail: String)
    }

    /** The alert map as it is now, with the oblasts under alert listed under it. Shapes are in map units; raions go over oblasts. */
    class Map(val title: String, val subtitle: String, val mapWidth: Int, val mapHeight: Int, val shapes: List<Shape>, val lines: List<String>) : ShareCard {
        override val slug = "map"
        class Shape(val xs: IntArray, val ys: IntArray, val state: ua.olex.alerts.model.AirAlertState, val raion: Boolean)
    }

    /** Outage bars for one or more subqueues on one day. [now] is the share of the day already past, or null for another day. */
    class Power(val title: String, val subtitle: String, val rows: List<Row>, val windows: String?, val now: Float?, val source: String) : ShareCard {
        override val slug = "power"
        class Row(val label: String, val segments: List<ClosedFloatingPointRange<Float>>)
    }
}

/** The colours of a shared picture: the phone's own Material 3 theme, so the picture looks like the app it came from. */
internal class SharePalette(val ink: Int, val muted: Int, val page: Int, val card: Int, val brand: Int, val onBrand: Int, val brandSoft: Int, val track: Int, val dark: Boolean = false) {
    companion object {
        /** The page and card tones follow the family's [ua.olex.family.Surfaces]: light grey page under white cards, low page under bright cards in dark. */
        fun of(scheme: androidx.compose.material3.ColorScheme, dark: Boolean) = SharePalette(
            ink = scheme.onSurface.toArgb(), muted = scheme.onSurfaceVariant.toArgb(),
            page = (if (dark) scheme.surfaceContainerLow else scheme.surfaceContainer).toArgb(),
            card = (if (dark) scheme.surfaceContainerHighest else scheme.surfaceBright).toArgb(),
            brand = scheme.primary.toArgb(), onBrand = scheme.onPrimary.toArgb(), brandSoft = scheme.secondaryContainer.toArgb(),
            track = scheme.onSurface.copy(alpha = 0.1f).compositeOver(if (dark) scheme.surfaceContainerHighest else scheme.surfaceBright).toArgb(),
            dark = dark,
        )

        fun of(context: android.content.Context): SharePalette {
            val dark = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            return of(if (dark) androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context), dark)
        }
    }
}

internal object ShareImage {
    private const val WIDTH = 1080
    private const val PAD = 56f
    private var palette = SharePalette.of(androidx.compose.material3.lightColorScheme(), dark = false)
    private val INK get() = palette.ink
    private val MUTED get() = palette.muted
    private val PAGE get() = palette.page
    private val CARD get() = palette.card
    private val BRAND get() = palette.brand
    private val TRACK get() = palette.track

    private fun text(size: Float, color: Int, medium: Boolean = false, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL).takeIf { medium || bold } ?: Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private fun StaticLayout.drawAt(canvas: Canvas, x: Float, y: Float) = canvas.withTranslation(x, y) { draw(this) }

    private fun layout(value: String, paint: TextPaint, width: Int, lines: Int = 3): StaticLayout =
        StaticLayout.Builder.obtain(value, 0, value.length, paint, width).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.05f).build()

    @Synchronized
    fun render(card: ShareCard, colors: SharePalette = palette): Bitmap {
        palette = colors
        return when (card) {
            is ShareCard.Classes -> classes(card)
            is ShareCard.Power -> power(card)
            is ShareCard.Map -> map(card)
        }
    }

    private fun map(card: ShareCard.Map): Bitmap {
        val inner = WIDTH - 2 * PAD - 2 * 24f
        val k = inner / card.mapWidth
        val mapHeight = card.mapHeight * k
        val lineHeight = 52f
        val listHeight = if (card.lines.isEmpty()) 0f else card.lines.size * lineHeight + 36
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD)
            val cardHeight = mapHeight + 48
            if (canvas != null) {
                // The same colours as the map in the app: cool water, plain land, one red for an alert.
                val dark = palette.dark
                val water = if (dark) 0xFF1A2330.toInt() else 0xFFD5DEE8.toInt()
                val land = if (dark) androidx.core.graphics.ColorUtils.blendARGB(CARD, INK, 0.06f) else 0xFFFFFFFF.toInt()
                val alert = if (dark) 0xFFFF5A52.toInt() else 0xFFD7261E.toInt()
                fun colour(state: ua.olex.alerts.model.AirAlertState) = when (state) {
                    ua.olex.alerts.model.AirAlertState.ACTIVE -> alert
                    ua.olex.alerts.model.AirAlertState.PARTIAL -> androidx.core.graphics.ColorUtils.blendARGB(land, alert, 0.45f)
                    ua.olex.alerts.model.AirAlertState.NO_ALERT_REPORTED -> land
                    ua.olex.alerts.model.AirAlertState.UNKNOWN -> androidx.core.graphics.ColorUtils.blendARGB(land, water, 0.45f)
                }
                canvas.drawRoundRect(RectF(PAD, y, WIDTH - PAD, y + cardHeight), 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = water })
                canvas.withTranslation(PAD + 24, y + 24) {
                    scale(k, k)
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = androidx.core.graphics.ColorUtils.setAlphaComponent(MUTED, 0x38); strokeWidth = 1.6f / k }
                    for (shape in card.shapes) {
                        val path = android.graphics.Path().apply {
                            moveTo(shape.xs[0].toFloat(), shape.ys[0].toFloat())
                            for (i in 1 until shape.xs.size) lineTo(shape.xs[i].toFloat(), shape.ys[i].toFloat())
                            close()
                        }
                        fill.color = colour(shape.state); drawPath(path, fill)
                        if (shape.raion) drawPath(path, line)
                    }
                    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = androidx.core.graphics.ColorUtils.setAlphaComponent(MUTED, 0x8C); strokeWidth = 2.2f / k }
                    for (shape in card.shapes.filterNot { it.raion }) {
                        val path = android.graphics.Path().apply {
                            moveTo(shape.xs[0].toFloat(), shape.ys[0].toFloat())
                            for (i in 1 until shape.xs.size) lineTo(shape.xs[i].toFloat(), shape.ys[i].toFloat())
                            close()
                        }
                        drawPath(path, edge)
                    }
                }
            }
            y += cardHeight + 28
            if (card.lines.isNotEmpty()) {
                if (canvas != null) {
                    canvas.drawRoundRect(RectF(PAD, y, WIDTH - PAD, y + listHeight), 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD })
                    card.lines.forEachIndexed { i, text -> canvas.drawText(text, PAD + 36, y + 18 + (i + 1) * lineHeight - 12, text(38f, INK, medium = true)) }
                }
                y += listHeight + 28
            }
            return footer(canvas, y, "Alerts. Map feed: vadimklimenko.com")
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun header(canvas: Canvas?, title: String, subtitle: String, top: Float): Float {
        val titleLayout = layout(title, text(66f, INK, medium = true), (WIDTH - 2 * PAD).toInt(), 2)
        val subLayout = layout(subtitle, text(38f, MUTED), (WIDTH - 2 * PAD).toInt(), 2)
        if (canvas != null) {
            titleLayout.drawAt(canvas, PAD, top)
            subLayout.drawAt(canvas, PAD, top + titleLayout.height + 10)
        }
        return top + titleLayout.height + 10 + subLayout.height + 40
    }

    private fun footer(canvas: Canvas?, top: Float, line: String): Float {
        if (canvas != null) canvas.drawText(line, PAD, top + 34, text(30f, MUTED))
        return top + 34 + 56
    }

    private fun classes(card: ShareCard.Classes): Bitmap {
        val inner = (WIDTH - 2 * PAD - 2 * 36f).toInt()
        val timeWidth = 150
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD)
            for (day in card.days) {
                val subjects = day.rows.map { layout(it.subject, text(40f, INK, medium = true), inner - timeWidth, 3) }
                val details = day.rows.map { layout(it.detail, text(33f, MUTED), inner - timeWidth, 2) }
                val rowHeights = day.rows.indices.map { subjects[it].height + 6 + details[it].height + 34 }
                val noteLayout = day.note?.let { layout(it, text(32f, MUTED), inner, 1) }
                val cardHeight = 36 + 46 + 18 + (noteLayout?.height?.plus(14) ?: 0) + rowHeights.sum() + 6
                if (canvas != null) {
                    canvas.drawRoundRect(RectF(PAD, y, WIDTH - PAD, y + cardHeight), 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD })
                    canvas.drawText(day.title, PAD + 36, y + 36 + 40, text(42f, BRAND, medium = true))
                }
                var rowY = y + 36 + 46 + 18
                if (noteLayout != null) {
                    if (canvas != null) { noteLayout.drawAt(canvas, PAD + 36, rowY) }
                    rowY += noteLayout.height + 14
                }
                day.rows.forEachIndexed { i, row ->
                    if (canvas != null) {
                        canvas.drawText(row.time, PAD + 36, rowY + 38, text(40f, INK, bold = true))
                        subjects[i].drawAt(canvas, PAD + 36 + timeWidth, rowY)
                        details[i].drawAt(canvas, PAD + 36 + timeWidth, rowY + subjects[i].height + 6)
                    }
                    rowY += rowHeights[i]
                }
                y += cardHeight + 28
            }
            return footer(canvas, y, "Alerts")
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun power(card: ShareCard.Power): Bitmap {
        val labelWidth = 120f
        val barLeft = PAD + 36 + labelWidth
        val barRight = WIDTH - PAD - 36
        val rowHeight = 84f
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD)
            val headline = card.windows?.substringBefore(": ")?.takeIf { card.windows.contains(": ") }
            val times = card.windows?.let { if (headline != null) it.substringAfter(": ") else it }
            val headlineLayout = headline?.let { layout(it, text(52f, INK, medium = true), (WIDTH - 2 * PAD - 72).toInt(), 1) }
            val windows = times?.let { layout(it, text(38f, MUTED), (WIDTH - 2 * PAD - 72).toInt(), 4) }
            val head = (headlineLayout?.height?.plus(8) ?: 0) + (windows?.height ?: 0)
            val cardHeight = 36f + (if (head > 0) head + 28 else 0) + card.rows.size * rowHeight + 60 + 20
            if (canvas != null) {
                canvas.drawRoundRect(RectF(PAD, y, WIDTH - PAD, y + cardHeight), 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD })
            }
            var rowY = y + 36
            if (head > 0) {
                if (canvas != null) {
                    headlineLayout?.drawAt(canvas, PAD + 36, rowY)
                    windows?.drawAt(canvas, PAD + 36, rowY + (headlineLayout?.height?.plus(8) ?: 0))
                }
                rowY += head + 28
            }
            val top = rowY
            card.rows.forEach { row ->
                if (canvas != null) {
                    canvas.drawText(row.label, PAD + 36, rowY + rowHeight / 2 + 14, text(40f, INK))
                    val cy = rowY + rowHeight / 2
                    val track = RectF(barLeft, cy - 12, barRight, cy + 12)
                    canvas.drawRoundRect(track, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TRACK })
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BRAND }
                    row.segments.forEach { s ->
                        canvas.drawRoundRect(RectF(barLeft + (barRight - barLeft) * s.start + 1.5f, cy - 12, barLeft + (barRight - barLeft) * s.endInclusive - 1.5f, cy + 12), 12f, 12f, fill)
                    }
                }
                rowY += rowHeight
            }
            if (canvas != null) {
                val axis = text(30f, MUTED)
                listOf("00", "06", "12", "18", "24").forEachIndexed { i, label ->
                    val x = barLeft + (barRight - barLeft) * i / 4f
                    val w = axis.measureText(label)
                    canvas.drawText(label, if (i == 0) x else if (i == 4) x - w else x - w / 2, rowY + 38, axis)
                }
                card.now?.let { share ->
                    val x = barLeft + (barRight - barLeft) * share
                    canvas.drawRoundRect(RectF(x - 2, top - 6, x + 2, rowY + 4), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK })
                }
            }
            y += cardHeight + 28
            return footer(canvas, y, card.source)
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun draw(height: Float, content: (Canvas) -> Float): Bitmap {
        val bitmap = createBitmap(WIDTH, height.toInt())
        val canvas = Canvas(bitmap)
        canvas.drawColor(PAGE)
        content(canvas)
        return bitmap
    }
}
