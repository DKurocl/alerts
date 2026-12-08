@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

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
import androidx.graphics.shapes.toPath

/** What a shared picture shows. It is drawn by [ShareImage], never by the screen, so it looks the same on every phone and theme. */
internal sealed interface ShareCard {
    val slug: String

    class Classes(val title: String, val subtitle: String, val days: List<Day>) : ShareCard {
        override val slug = "classes"
        class Day(val title: String, val note: String?, val rows: List<Row>)
        class Row(val time: String, val subject: String, val detail: String)
    }

    /** The alert map as it is now. Shapes are in map units; raions go over oblasts. */
    class Map(val title: String, val subtitle: String, val mapWidth: Int, val mapHeight: Int, val shapes: List<Shape>) : ShareCard {
        override val slug = "map"
        class Shape(val xs: IntArray, val ys: IntArray, val state: ua.olex.alerts.model.AirAlertState, val raion: Boolean,
            val level: ua.olex.alerts.model.AirAlertLevel? = null, val occupied: Boolean = false)
    }

    /** Outage bars for one or more subqueues on one day. [now] is the share of the day already past, or null for another day. */
    class Power(val title: String, val subtitle: String, val rows: List<Row>, val mine: String?, val summary: String?, val now: Float?) : ShareCard {
        override val slug = "power"
        class Row(val label: String, val segments: List<ClosedFloatingPointRange<Float>>, val published: Boolean = true)
    }
}

/**
 * The colours and type of a shared picture: the phone's own Material 3 theme, so the picture looks like the app it came from,
 * in the app's own Google Sans Flex ([face]) and with its bell ([mark]) on the label at the top.
 */
internal class SharePalette(
    val ink: Int, val muted: Int, val page: Int, val card: Int, val brand: Int, val onBrand: Int, val brandSoft: Int, val track: Int,
    val dark: Boolean = false, val face: Typeface? = null, val mark: Bitmap? = null,
) {
    companion object {
        /** The page and card tones follow the family's [ua.olex.family.Surfaces]: light grey page under white cards, low page under bright cards in dark. */
        fun of(scheme: androidx.compose.material3.ColorScheme, dark: Boolean, face: Typeface? = null, mark: Bitmap? = null) = SharePalette(
            ink = scheme.onSurface.toArgb(), muted = scheme.onSurfaceVariant.toArgb(),
            page = (if (dark) scheme.surfaceContainerLow else scheme.surfaceContainer).toArgb(),
            card = (if (dark) scheme.surfaceContainerHighest else scheme.surfaceBright).toArgb(),
            brand = scheme.primary.toArgb(), onBrand = scheme.onPrimary.toArgb(), brandSoft = scheme.primaryContainer.toArgb(),
            track = scheme.onSurface.copy(alpha = 0.08f).compositeOver(if (dark) scheme.surfaceContainerHighest else scheme.surfaceBright).toArgb(),
            dark = dark, face = face, mark = mark,
        )

        /** The app's font and bell, for [of]. */
        fun assets(context: android.content.Context): Pair<Typeface?, Bitmap?> =
            runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, ua.olex.family.R.font.google_sans_flex) }.getOrNull() to
                runCatching { android.graphics.BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher_foreground) }.getOrNull()

        fun of(context: android.content.Context): SharePalette {
            val dark = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val (face, mark) = assets(context)
            return of(if (dark) androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context), dark, face, mark)
        }
    }
}

/**
 * Draws a [ShareCard] as a picture 1080 px wide, as Google's apps make one to share: a page washed with the theme's colour
 * and one large Material shape at the top corner, the app's label, a big title, then white cards with the answer.
 */
internal object ShareImage {
    private const val WIDTH = 1080
    private const val PAD = 56f
    private const val INSET = 44f
    private const val RADIUS = 48f
    private var palette = SharePalette.of(androidx.compose.material3.lightColorScheme(), dark = false)
    private val INK get() = palette.ink
    private val MUTED get() = palette.muted
    private val PAGE get() = palette.page
    private val CARD get() = palette.card
    private val BRAND get() = palette.brand
    private val TRACK get() = palette.track

    private fun blend(a: Int, b: Int, k: Float) = androidx.core.graphics.ColorUtils.blendARGB(a, b, k)

    /** Google Sans Flex at [weight], its optical size following [size]; the system sans when the font is not there. */
    private fun text(size: Float, color: Int, weight: Int = 400, spacing: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; letterSpacing = spacing
        val face = palette.face
        if (face != null) { typeface = face; fontVariationSettings = "'wght' $weight, 'opsz' ${(size / 2.6f).coerceIn(8f, 144f)}" }
        else typeface = Typeface.create(Typeface.SANS_SERIF, weight, false)
    }

    private fun StaticLayout.drawAt(canvas: Canvas, x: Float, y: Float) = canvas.withTranslation(x, y) { draw(this) }

    private fun layout(value: String, paint: TextPaint, width: Int, lines: Int = 3): StaticLayout =
        StaticLayout.Builder.obtain(value, 0, value.length, paint, width).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.04f).setIncludePad(false).build()

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    @Synchronized
    fun render(card: ShareCard, colors: SharePalette = palette): Bitmap {
        palette = colors
        return when (card) {
            is ShareCard.Classes -> classes(card)
            is ShareCard.Power -> power(card)
            is ShareCard.Map -> map(card)
        }
    }

    /** The page: the theme's container colour washing down from the top, one big cookie shape cut by the corner. */
    private fun backdrop(canvas: Canvas, height: Float) {
        canvas.drawColor(PAGE)
        val wash = blend(PAGE, palette.brandSoft, if (palette.dark) 0.35f else 0.7f)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), height, Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, minOf(height, 900f), wash, PAGE, android.graphics.Shader.TileMode.CLAMP)
        })
        val shape = android.graphics.Path(androidx.compose.material3.MaterialShapes.Cookie9Sided.toPath())
        val bounds = RectF(); shape.computeBounds(bounds, true)
        val size = 560f
        val m = android.graphics.Matrix()
        m.setRectToRect(bounds, RectF(WIDTH - size * 0.62f, -size * 0.42f, WIDTH + size * 0.38f, size * 0.58f), android.graphics.Matrix.ScaleToFit.FILL)
        m.postRotate(14f, WIDTH - size * 0.12f, size * 0.08f)
        shape.transform(m)
        canvas.drawPath(shape, fill(blend(wash, BRAND, if (palette.dark) 0.16f else 0.12f)))
    }

    /** The app's label: the bell in its own little disc and the name, as a chip. Returns the bottom. */
    private fun label(canvas: Canvas?, top: Float): Float {
        val h = 72f
        val name = text(32f, INK, 500)
        val w = h + 14 + name.measureText("Alerts") + 30
        if (canvas != null) {
            canvas.drawRoundRect(RectF(PAD, top, PAD + w, top + h), h / 2, h / 2, fill(CARD))
            val disc = RectF(PAD + 8, top + 8, PAD + h - 8, top + h - 8)
            canvas.drawOval(disc, fill(if (palette.dark) blend(CARD, 0xFFFFFFFF.toInt(), 0.9f) else 0xFFFFFFFF.toInt()))
            palette.mark?.let { b ->
                // The bell sits in the middle 44 % of the launcher layer.
                val cut = (b.width * 0.28f).toInt()
                canvas.drawBitmap(b, android.graphics.Rect(cut, cut, b.width - cut, b.height - cut), RectF(disc.left + 4, disc.top + 4, disc.right - 4, disc.bottom - 4), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
            canvas.drawText("Alerts", PAD + h + 6, top + h / 2 + 11, name)
        }
        return top + h
    }

    private fun header(canvas: Canvas?, title: String, subtitle: String, top: Float): Float {
        var y = label(canvas, top) + 44
        val titleLayout = layout(title, text(88f, INK, 500, -0.015f), (WIDTH - 2 * PAD).toInt(), 2)
        val subLayout = layout(subtitle, text(38f, MUTED), (WIDTH - 2 * PAD).toInt(), 4)
        if (canvas != null) {
            titleLayout.drawAt(canvas, PAD, y)
            subLayout.drawAt(canvas, PAD, y + titleLayout.height + 14)
        }
        y += titleLayout.height + 14 + subLayout.height + 44
        return y
    }

    private fun card(canvas: Canvas?, top: Float, height: Float, color: Int = CARD) {
        canvas?.drawRoundRect(RectF(PAD, top, WIDTH - PAD, top + height), RADIUS, RADIUS, fill(color))
    }

    private fun map(card: ShareCard.Map): Bitmap {
        val inner = WIDTH - 2 * PAD + 24f
        val k = inner / card.mapWidth
        val mapHeight = card.mapHeight * k
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD) - 12
            val cardHeight = mapHeight
            if (canvas != null) {
                // The country itself is the card: one bright shape on the page, as wide as the page allows, oblasts parted by thin
                // lines of the page colour and one red for an alert. No frame, no legend, no empty sea around it.
                val dark = palette.dark
                val land = CARD
                // The app map's colours: red near the front, amber elsewhere, a quiet dark red for the occupied oblasts.
                val red = if (dark) 0xFFFF5A52.toInt() else 0xFFD7261E.toInt()
                val yellow = if (dark) 0xFFE3A82B.toInt() else 0xFFF2B233.toInt()
                val occupied = if (dark) 0xFF6B2626.toInt() else 0xFFD9A19C.toInt()
                fun colour(shape: ShareCard.Map.Shape): Int {
                    val alert = if (shape.occupied) occupied else if (shape.level == ua.olex.alerts.model.AirAlertLevel.YELLOW) yellow else red
                    return when (shape.state) {
                        ua.olex.alerts.model.AirAlertState.ACTIVE -> alert
                        ua.olex.alerts.model.AirAlertState.PARTIAL -> blend(land, alert, 0.45f)
                        ua.olex.alerts.model.AirAlertState.NO_ALERT_REPORTED -> land
                        ua.olex.alerts.model.AirAlertState.UNKNOWN -> blend(land, MUTED, 0.18f)
                    }
                }
                fun path(shape: ShareCard.Map.Shape) = android.graphics.Path().apply {
                    moveTo(shape.xs[0].toFloat(), shape.ys[0].toFloat())
                    for (i in 1 until shape.xs.size) lineTo(shape.xs[i].toFloat(), shape.ys[i].toFloat())
                    close()
                }
                val oblasts = card.shapes.filterNot { it.raion }.map(::path)
                canvas.withTranslation(PAD - 12, y) {
                    scale(k, k)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    // A soft drop under the whole country lifts it off the card.
                    paint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(if (dark) 0xFF000000.toInt() else palette.brand, if (dark) 0x50 else 0x22)
                    withTranslation(0f, 8f / k) { oblasts.forEach { drawPath(it, paint) } }
                    for (shape in card.shapes) { paint.color = colour(shape); drawPath(path(shape), paint) }
                    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = blend(CARD, PAGE, 0.8f); strokeWidth = 2.4f / k }
                    oblasts.forEach { drawPath(it, edge) }
                }
            }
            // Nothing under the map: the header already says what it shows and when.
            return y + cardHeight + PAD
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun classes(card: ShareCard.Classes): Bitmap {
        val inner = (WIDTH - 2 * PAD - 2 * INSET).toInt()
        val timeWidth = 168
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD)
            for (day in card.days) {
                val subjects = day.rows.map { layout(it.subject, text(40f, INK, 500), inner - timeWidth, 3) }
                val details = day.rows.map { layout(it.detail, text(32f, MUTED), inner - timeWidth, 2) }
                val rowHeights = day.rows.indices.map { subjects[it].height + 8 + details[it].height + 2 * 26 }
                val noteLayout = day.note?.let { layout(it, text(30f, MUTED), inner, 1) }
                // One day is already named in the header, so its card goes straight to the classes.
                val titleLayout = if (card.days.size > 1) layout(day.title, text(44f, BRAND, 500), inner, 1) else null
                val headHeight = if (titleLayout == null && noteLayout == null) 14f
                    else INSET + (titleLayout?.let { it.height + 6 } ?: 0) + (noteLayout?.height ?: 0) + 12
                val cardHeight = headHeight + rowHeights.sum() + 14
                card(canvas, y, cardHeight)
                if (canvas != null) {
                    titleLayout?.drawAt(canvas, PAD + INSET, y + INSET)
                    noteLayout?.drawAt(canvas, PAD + INSET, y + INSET + (titleLayout?.let { it.height + 6 } ?: 0))
                }
                var rowY = y + headHeight
                day.rows.forEachIndexed { i, row ->
                    if (canvas != null) {
                        if (i > 0) canvas.drawRect(PAD + INSET, rowY, WIDTH - PAD - INSET, rowY + 2, fill(TRACK))
                        // The time in a tonal pill: the first thing the eye looks for in a timetable.
                        val pill = text(34f, blend(INK, BRAND, 0.35f), 600)
                        val pw = pill.measureText(row.time) + 32
                        canvas.drawRoundRect(RectF(PAD + INSET, rowY + 22, PAD + INSET + pw, rowY + 22 + 56), 28f, 28f, fill(palette.brandSoft))
                        canvas.drawText(row.time, PAD + INSET + 16, rowY + 22 + 40, pill)
                        subjects[i].drawAt(canvas, PAD + INSET + timeWidth, rowY + 26)
                        details[i].drawAt(canvas, PAD + INSET + timeWidth, rowY + 26 + subjects[i].height + 8)
                    }
                    rowY += rowHeights[i]
                }
                y += cardHeight + 16
            }
            // The header already names the group and the week, so no footer repeats them.
            return y - 16 + PAD
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun power(card: ShareCard.Power): Bitmap {
        val labelWidth = 104f
        val barLeft = PAD + INSET + labelWidth
        val barRight = WIDTH - PAD - INSET
        val rowHeight = 72f
        val clock = card.now?.let { val m = Math.round(it * 24 * 60); "%02d:%02d".format(m / 60 % 24, m % 60) }
        fun pass(canvas: Canvas?): Float {
            var y = header(canvas, card.title, card.subtitle, PAD)
            // Your subqueue first, in a filled card in the theme's strong colour: the answer the picture is sent for.
            if (card.mine != null) {
                val chip = text(30f, palette.onBrand, 500)
                val big = layout(card.summary ?: "No outages planned", text(56f, palette.onBrand, 500, -0.01f), (WIDTH - 2 * PAD - 2 * INSET).toInt(), 4)
                val h = INSET + 56 + 22 + big.height + INSET
                card(canvas, y, h, BRAND)
                if (canvas != null) {
                    val label = "Subqueue ${card.mine}"
                    val cw = chip.measureText(label) + 40
                    canvas.drawRoundRect(RectF(PAD + INSET, y + INSET, PAD + INSET + cw, y + INSET + 56), 28f, 28f, fill(blend(BRAND, palette.onBrand, 0.18f)))
                    canvas.drawText(label, PAD + INSET + 20, y + INSET + 39, chip)
                    big.drawAt(canvas, PAD + INSET, y + INSET + 56 + 22)
                }
                y += h + 16
            }
            val chartTop = y + INSET + (if (clock != null) 56 else 0)
            val cardHeight = (chartTop - y) + card.rows.size * rowHeight + 64 + INSET - 12
            card(canvas, y, cardHeight)
            var rowY = chartTop
            if (canvas != null) {
                val other = blend(BRAND, CARD, if (card.mine != null) 0.5f else 0f)
                card.rows.forEach { row ->
                    val mine = row.label == card.mine
                    if (mine) canvas.drawRoundRect(RectF(PAD + 16, rowY + 4, WIDTH - PAD - 16, rowY + rowHeight - 4), 32f, 32f, fill(blend(CARD, palette.brandSoft, 0.8f)))
                    val cy = rowY + rowHeight / 2
                    canvas.drawText(row.label, PAD + INSET, cy + 13, text(36f, if (mine) INK else MUTED, if (mine) 600 else 400))
                    if (!row.published) {
                        canvas.drawText("Not published", barLeft, cy + 12, text(32f, MUTED))
                        rowY += rowHeight
                        return@forEach
                    }
                    canvas.drawRoundRect(RectF(barLeft, cy - 14, barRight, cy + 14), 14f, 14f, fill(TRACK))
                    val bar = fill(if (mine || card.mine == null) BRAND else other)
                    row.segments.forEach { s ->
                        canvas.drawRoundRect(RectF(barLeft + (barRight - barLeft) * s.start + 2f, cy - 14, barLeft + (barRight - barLeft) * s.endInclusive - 2f, cy + 14), 14f, 14f, bar)
                    }
                    rowY += rowHeight
                }
                val axis = text(28f, MUTED)
                listOf("00", "06", "12", "18", "24").forEachIndexed { i, label ->
                    val x = barLeft + (barRight - barLeft) * i / 4f
                    val w = axis.measureText(label)
                    canvas.drawText(label, if (i == 0) x else if (i == 4) x - w else x - w / 2, rowY + 40, axis)
                }
                // Now: a thin line through every row, under the time in a dark pill, as the app draws it.
                if (card.now != null && clock != null) {
                    val x = barLeft + (barRight - barLeft) * card.now
                    canvas.drawRoundRect(RectF(x - 2.5f, chartTop - 6, x + 2.5f, rowY), 2.5f, 2.5f, fill(INK))
                    val t = text(28f, CARD, 600)
                    val w = t.measureText(clock) + 28
                    val left = (x - w / 2).coerceIn(barLeft - 8, barRight - w + 8)
                    canvas.drawRoundRect(RectF(left, chartTop - 56, left + w, chartTop - 12), 22f, 22f, fill(INK))
                    canvas.drawText(clock, left + 14, chartTop - 24, t)
                }
            }
            // Nothing under the chart: the header already names the day.
            return y + cardHeight + PAD
        }
        return draw(pass(null)) { pass(it) }
    }

    private fun draw(height: Float, content: (Canvas) -> Float): Bitmap {
        val bitmap = createBitmap(WIDTH, height.toInt())
        val canvas = Canvas(bitmap)
        backdrop(canvas, height)
        content(canvas)
        return bitmap
    }
}
