package ua.olex.alerts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import ua.olex.family.Glyph
import kotlin.math.roundToInt

internal val SurfaceContent.symbolColor: Int
    get() = when (tone) {
        Tone.ALERT -> R.color.single_red
        Tone.YELLOW -> R.color.single_yellow
        Tone.CALM -> R.color.single_calm
        Tone.PARTIAL -> R.color.single_nearby
        Tone.UNKNOWN -> R.color.single_time
    }

/** One transparent symbol. Only a local warning changes the whole widget's surface. */
internal fun homeAlertSymbol(context: Context, content: SurfaceContent): Bitmap {
    val symbol = when (content.tone) {
        Tone.ALERT -> Glyph.WARNING
        Tone.YELLOW -> Glyph.NOTIFICATIONS
        Tone.CALM -> Glyph.CHECK_CIRCLE
        Tone.PARTIAL -> Glyph.RADAR
        Tone.UNKNOWN -> if (content.checked.isBlank()) Glyph.HELP else Glyph.HISTORY
    }
    return widgetSymbol(context, symbol, content.symbolColor, 48, filled = content.tone.localAlert || content.tone == Tone.CALM)
}

// Launcher hosts can replace a TextView's font, turning the private Material glyph into a missing character.
internal fun widgetSymbol(context: Context, symbol: Glyph, color: Int, dp: Int, filled: Boolean): Bitmap {
    val size = (dp * context.resources.displayMetrics.density).roundToInt()
    val bitmap = createBitmap(size, size)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(ua.olex.family.R.font.material_symbols)
        fontVariationSettings = if (filled) "'FILL' 1, 'wght' 450" else "'FILL' 0, 'wght' 500"
        textAlign = Paint.Align.CENTER
        textSize = size.toFloat()
        this.color = context.getColor(color)
    }
    val canvas = Canvas(bitmap)
    val baseline = if (symbol == Glyph.WARNING) size * .94f else size.toFloat()
    canvas.drawText(symbol.text, size / 2f, baseline, paint)
    return bitmap
}
