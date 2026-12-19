package ua.olex.alerts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import ua.olex.family.Glyph
import kotlin.math.roundToInt

/** One transparent symbol. Only a local warning changes the whole widget's surface. */
internal fun homeAlertSymbol(context: Context, content: SurfaceContent): Bitmap {
    val (color, symbol) = when (content.tone) {
        Tone.ALERT -> R.color.single_red to Glyph.WARNING
        Tone.YELLOW -> R.color.single_yellow to Glyph.NOTIFICATIONS
        Tone.CALM -> R.color.single_calm to Glyph.CHECK_CIRCLE
        Tone.PARTIAL -> R.color.single_nearby to Glyph.RADAR
        Tone.UNKNOWN -> R.color.single_time to if (content.checked.isBlank()) Glyph.HELP else Glyph.HISTORY
    }
    val size = (48 * context.resources.displayMetrics.density).roundToInt()
    val bitmap = createBitmap(size, size)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(ua.olex.family.R.font.material_symbols)
        fontVariationSettings = if (content.tone.localAlert || content.tone == Tone.CALM) "'FILL' 1, 'wght' 450" else "'FILL' 0, 'wght' 500"
        textAlign = Paint.Align.CENTER
        textSize = size.toFloat()
        this.color = context.getColor(color)
    }
    val canvas = Canvas(bitmap)
    val baseline = if (content.tone == Tone.ALERT) size * .94f else size.toFloat()
    canvas.drawText(symbol.text, size / 2f, baseline, paint)
    return bitmap
}
