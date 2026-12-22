package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.olex.family.Glyph

/** Paper and a number always refer to publications. The source's × label is separate. */
internal class PublicationBadge(measurer: TextMeasurer, text: String, style: TextStyle, showPaper: Boolean = true) {
    private val paper = if (!showPaper) null else measurer.measure(Glyph.DESCRIPTION.text, TextStyle(
        fontFamily = FontFamily(Font(ua.olex.family.R.font.material_symbols)), fontSize = 13.sp))
    private val number = measurer.measure(text, style.copy(fontWeight = FontWeight.Bold))
    val textWidth = (paper?.size?.width ?: 0) + number.size.width
    val textHeight = maxOf(paper?.size?.height ?: 0, number.size.height)

    fun draw(scope: DrawScope, centre: Offset, background: Color, ink: Color, halo: Color, outline: Float) = with(scope) {
        val w = textWidth + 9.dp.toPx()
        val h = textHeight + 3.dp.toPx()
        fun capsule(extra: Float, color: Color) {
            val bounds = Size(w + extra * 2, h + extra * 2)
            drawRoundRect(color, centre - bounds.center, bounds, CornerRadius(bounds.height / 2f))
        }
        if (outline > 0f) capsule(outline, halo)
        capsule(0f, background)
        val x = centre.x - w / 2f + 4.dp.toPx()
        paper?.let { drawText(it, color = ink, topLeft = Offset(x, centre.y - it.size.height / 2f)) }
        val after = paper?.let { it.size.width + 1.dp.toPx() } ?: 0.5.dp.toPx()
        drawText(number, color = ink, topLeft = Offset(x + after, centre.y - number.size.height / 2f))
    }
}

@Composable
internal fun PublicationBadgeSample() {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val colors = MaterialTheme.colorScheme
    val badge = remember(measurer, style) { PublicationBadge(measurer, "2", style) }
    val density = LocalDensity.current
    val w = with(density) { badge.textWidth.toDp() } + 10.dp
    val h = with(density) { badge.textHeight.toDp() } + 4.dp
    Canvas(Modifier.size(w, h).semantics { contentDescription = "2 reports" }) {
        badge.draw(this, center, colors.primary, colors.onPrimary, Color.Transparent, 0f)
    }
}
