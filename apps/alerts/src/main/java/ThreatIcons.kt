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

// Each pictogram is drawn nose up in a box from -1 to 1. Details are cut out of the white shape in the badge colour, so it reads at 20 dp.
private val delta = poly(0f, -1f, 0.18f, -0.4f, 1f, 0.62f, 1f, 0.86f, 0.3f, 0.66f, 0.1f, 0.9f, -0.1f, 0.9f, -0.3f, 0.66f, -1f, 0.86f, -1f, 0.62f, -0.18f, -0.4f)
private val jet = poly(0f, -1f, 0.13f, -0.62f, 0.14f, -0.12f, 0.95f, 0.5f, 0.95f, 0.72f, 0.14f, 0.38f, 0.13f, 0.7f, 0.46f, 0.92f, 0.46f, 1f, 0f, 0.9f, -0.46f, 1f, -0.46f, 0.92f, -0.13f, 0.7f, -0.14f, 0.38f, -0.95f, 0.72f, -0.95f, 0.5f, -0.14f, -0.12f, -0.13f, -0.62f)
private val plane = poly(0f, -1f, 0.12f, -0.8f, 0.12f, -0.28f, 1f, 0.28f, 1f, 0.52f, 0.12f, 0.2f, 0.12f, 0.68f, 0.42f, 0.88f, 0.42f, 1f, 0f, 0.92f, -0.42f, 1f, -0.42f, 0.88f, -0.12f, 0.68f, -0.12f, 0.2f, -1f, 0.52f, -1f, 0.28f, -0.12f, -0.28f, -0.12f, -0.8f)
private val missile = Path().apply {
    moveTo(0f, -1f); cubicTo(0.2f, -0.8f, 0.2f, -0.55f, 0.2f, -0.4f); lineTo(0.2f, 0.4f)
    lineTo(0.62f, 0.86f); lineTo(0.62f, 1f); lineTo(0.2f, 0.84f); lineTo(0.12f, 1f); lineTo(-0.12f, 1f); lineTo(-0.2f, 0.84f)
    lineTo(-0.62f, 1f); lineTo(-0.62f, 0.86f); lineTo(-0.2f, 0.4f); lineTo(-0.2f, -0.4f)
    cubicTo(-0.2f, -0.55f, -0.2f, -0.8f, 0f, -1f); close()
}
private val bomb = Path().apply {
    moveTo(0f, -1f); cubicTo(0.42f, -0.82f, 0.46f, -0.2f, 0.34f, 0.3f); lineTo(0.34f, 0.5f); lineTo(0.78f, 0.82f); lineTo(0.78f, 1f)
    lineTo(0.14f, 0.84f); lineTo(-0.14f, 0.84f); lineTo(-0.78f, 1f); lineTo(-0.78f, 0.82f); lineTo(-0.34f, 0.5f); lineTo(-0.34f, 0.3f)
    cubicTo(-0.46f, -0.2f, -0.42f, -0.82f, 0f, -1f); close()
}

/**
 * One badge for every kind: a disc in the kind's colour with a white pictogram, so the map stays calm and every target reads the same way.
 * The pictogram always stands upright; the heading is a small pointer on the rim, turned [heading] degrees clockwise from north.
 */
internal fun DrawScope.drawThreat(type: ThreatType, c: Offset, r: Float, heading: Float?, colour: Color, halo: Color = Color.White) {
    val ring = (r * 0.16f).coerceAtLeast(1.5f)
    if (heading != null) withTransform({ translate(c.x, c.y); rotate(heading, Offset.Zero) }) {
        val tip = Path().apply { moveTo(0f, -r * 1.55f); lineTo(r * 0.5f, -r * 0.92f); lineTo(-r * 0.5f, -r * 0.92f); close() }
        drawPath(tip, halo, style = Stroke(width = ring * 2, join = StrokeJoin.Round)); drawPath(tip, colour)
    }
    drawCircle(halo, r + ring, c); drawCircle(colour, r, c)
    withTransform({ translate(c.x, c.y); scale(r * 0.66f, r * 0.66f, Offset.Zero) }) {
        when (type) {
            ThreatType.RECON -> {
                for (sx in listOf(-0.62f, 0.62f)) for (sy in listOf(-0.62f, 0.62f)) drawCircle(Color.White, 0.3f, Offset(sx, sy))
                drawLine(Color.White, Offset(-0.62f, -0.62f), Offset(0.62f, 0.62f), 0.16f); drawLine(Color.White, Offset(0.62f, -0.62f), Offset(-0.62f, 0.62f), 0.16f)
                drawCircle(Color.White, 0.28f)
            }
            else -> {
                drawPath(when (type) { ThreatType.DRONE -> delta; ThreatType.JET_DRONE -> jet; ThreatType.MISSILE -> missile; ThreatType.BOMB -> bomb; else -> plane }, Color.White)
                // A fuselage line in the badge colour for the delta, a window band for the missile: what tells them from a plain arrow.
                if (type == ThreatType.DRONE) drawLine(colour, Offset(0f, -0.5f), Offset(0f, 0.6f), 0.12f)
                if (type == ThreatType.MISSILE || type == ThreatType.BOMB) drawLine(colour, Offset(-0.2f, -0.1f), Offset(0.2f, -0.1f), 0.1f)
            }
        }
    }
}

/** A silhouette at a fixed size, for legends and cards. */
@Composable
internal fun ThreatGlyph(type: ThreatType, size: Dp = 18.dp, heading: Float? = null, halo: Color = Color.Transparent) {
    Canvas(Modifier.size(size)) { drawThreat(type, center, this.size.minDimension * (if (heading == null) 0.46f else 0.34f), heading, threatColour(type), halo) }
}
