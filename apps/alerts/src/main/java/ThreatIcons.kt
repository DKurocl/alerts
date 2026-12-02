package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.ThreatType

/** Each kind of threat has its own silhouette, drawn pointing north in a box from -1 to 1, then turned to its heading. */
internal fun threatColour(type: ThreatType): Color = when (type) {
    ThreatType.DRONE -> Color(0xFFF59E0B); ThreatType.JET_DRONE -> Color(0xFFEA580C); ThreatType.MISSILE -> Color(0xFFDC2626)
    ThreatType.BOMB -> Color(0xFF9333EA); ThreatType.AIRCRAFT -> Color(0xFF2563EB); ThreatType.RECON -> Color(0xFF16A34A)
}

private fun poly(vararg p: Float): Path = Path().apply {
    moveTo(p[0], p[1]); var i = 2
    while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
    close()
}

private val delta = poly(0f, -1f, 0.95f, 0.85f, 0.28f, 0.62f, 0f, 0.92f, -0.28f, 0.62f, -0.95f, 0.85f)
private val jet = poly(0f, -1f, 0.2f, -0.45f, 0.95f, 0.3f, 0.95f, 0.55f, 0.28f, 0.38f, 0.22f, 0.8f, 0.5f, 0.98f, 0.5f, 1.05f, -0.5f, 1.05f, -0.5f, 0.98f, -0.22f, 0.8f, -0.28f, 0.38f, -0.95f, 0.55f, -0.95f, 0.3f, -0.2f, -0.45f)
private val plane = poly(0f, -1f, 0.14f, -0.7f, 0.14f, -0.2f, 1f, 0.35f, 1f, 0.58f, 0.14f, 0.3f, 0.14f, 0.72f, 0.5f, 0.92f, 0.5f, 1.05f, 0f, 0.95f, -0.5f, 1.05f, -0.5f, 0.92f, -0.14f, 0.72f, -0.14f, 0.3f, -1f, 0.58f, -1f, 0.35f, -0.14f, -0.2f, -0.14f, -0.7f)
private val missile = Path().apply {
    moveTo(0f, -1f); cubicTo(0.2f, -0.78f, 0.24f, -0.5f, 0.24f, -0.3f); lineTo(0.24f, 0.45f)
    lineTo(0.62f, 0.9f); lineTo(0.62f, 1f); lineTo(0.24f, 0.88f); lineTo(0.12f, 0.88f); lineTo(0f, 0.95f)
    lineTo(-0.12f, 0.88f); lineTo(-0.24f, 0.88f); lineTo(-0.62f, 1f); lineTo(-0.62f, 0.9f); lineTo(-0.24f, 0.45f); lineTo(-0.24f, -0.3f)
    cubicTo(-0.24f, -0.5f, -0.2f, -0.78f, 0f, -1f); close()
}
private val bomb = Path().apply {
    moveTo(0f, -0.95f); cubicTo(0.42f, -0.8f, 0.46f, -0.1f, 0.38f, 0.32f); lineTo(0.38f, 0.5f); lineTo(0.8f, 0.86f); lineTo(0.8f, 1f); lineTo(0.12f, 0.82f)
    lineTo(-0.12f, 0.82f); lineTo(-0.8f, 1f); lineTo(-0.8f, 0.86f); lineTo(-0.38f, 0.5f); lineTo(-0.38f, 0.32f)
    cubicTo(-0.46f, -0.1f, -0.42f, -0.8f, 0f, -0.95f); close()
}

/** Draws one silhouette centred on [c], [r] pixels from the middle to the edge, turned [heading] degrees clockwise from north. */
internal fun DrawScope.drawThreat(type: ThreatType, c: Offset, r: Float, heading: Float, colour: Color, halo: Color = Color.White) {
    withTransform({ translate(c.x, c.y); rotate(heading, Offset.Zero); scale(r, r, Offset.Zero) }) {
        val edge = 2.2f / r * (r / 10f).coerceIn(0.8f, 1.6f) * 3f
        when (type) {
            ThreatType.RECON -> {
                for (sx in listOf(-0.62f, 0.62f)) for (sy in listOf(-0.62f, 0.62f)) {
                    drawCircle(halo, 0.36f + edge * 0.5f, Offset(sx, sy)); drawCircle(colour, 0.34f, Offset(sx, sy))
                }
                drawLine(colour, Offset(-0.62f, -0.62f), Offset(0.62f, 0.62f), 0.14f); drawLine(colour, Offset(0.62f, -0.62f), Offset(-0.62f, 0.62f), 0.14f)
                drawCircle(halo, 0.3f + edge * 0.5f); drawCircle(colour, 0.26f)
            }
            else -> {
                val shape = when (type) { ThreatType.DRONE -> delta; ThreatType.JET_DRONE -> jet; ThreatType.MISSILE -> missile; ThreatType.BOMB -> bomb; else -> plane }
                if (type == ThreatType.MISSILE) drawPath(poly(0f, 0.95f, 0.15f, 1.3f, 0f, 1.75f, -0.15f, 1.3f), Color(0xFFFFB020))
                drawPath(shape, halo, style = Stroke(width = edge, join = StrokeJoin.Round))
                drawPath(shape, colour)
            }
        }
    }
}

/** A silhouette at a fixed size, for legends and cards. */
@Composable
internal fun ThreatGlyph(type: ThreatType, size: Dp = 18.dp, heading: Float = 0f, halo: Color = Color.Transparent) {
    Canvas(Modifier.size(size)) { drawThreat(type, center, this.size.minDimension * 0.42f, heading, threatColour(type), halo) }
}
