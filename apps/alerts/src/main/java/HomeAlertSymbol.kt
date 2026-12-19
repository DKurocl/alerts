package ua.olex.alerts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import ua.olex.family.Glyph
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** One small piece of artwork, reused across launcher sizes. All text remains native to RemoteViews. */
internal fun homeAlertSymbol(context: Context, content: SurfaceContent): Bitmap {
    val (paper, ink, symbol) = when (content.tone) {
        Tone.ALERT -> Triple(R.color.single_red, R.color.single_on_red, Glyph.WARNING)
        Tone.YELLOW -> Triple(R.color.single_yellow, R.color.single_on_yellow, Glyph.NOTIFICATIONS)
        Tone.CALM -> Triple(R.color.single_calm, R.color.single_on_calm, Glyph.CHECK)
        Tone.PARTIAL -> Triple(R.color.single_nearby, R.color.single_on_nearby, Glyph.RADAR)
        Tone.UNKNOWN -> Triple(R.color.widget_unknown_bg, R.color.widget_unknown_text,
            if (content.checked.isBlank()) Glyph.HELP else Glyph.REFRESH)
    }
    val size = (48 * context.resources.displayMetrics.density).roundToInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    canvas.scale(size / 48f, size / 48f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(paper) }
    when (content.tone) {
        Tone.CALM -> {
            // Soft scallops keep the all-clear distinct even without colour.
            val outline = Path()
            for (i in 0 until 160) {
                val a = i * PI / 80
                val r = 22.5 + 1.45 * cos(10 * a)
                val x = 24 + (r * cos(a)).toFloat()
                val y = 24 + (r * sin(a)).toFloat()
                if (i == 0) outline.moveTo(x, y) else outline.lineTo(x, y)
            }
            outline.close()
            canvas.drawPath(outline, paint)
        }
        Tone.ALERT -> canvas.drawRoundRect(1f, 1f, 47f, 47f, 14f, 14f, paint)
        else -> canvas.drawCircle(24f, 24f, 24f, paint)
    }
    paint.typeface = context.resources.getFont(ua.olex.family.R.font.material_symbols)
    paint.fontVariationSettings = if (content.tone.localAlert) "'FILL' 1, 'wght' 500" else "'FILL' 0, 'wght' 600"
    paint.textAlign = Paint.Align.CENTER
    paint.color = context.getColor(ink)
    paint.textSize = if (content.tone == Tone.CALM) 34f else 30f
    val y = if (content.tone == Tone.ALERT) 23f else 24f
    canvas.drawText(symbol.text, 24f, y + paint.textSize / 2, paint)
    return bitmap
}
