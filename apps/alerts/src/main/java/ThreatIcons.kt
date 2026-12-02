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
private val missile = Path().apply {
    moveTo(0f, -1f); cubicTo(0.2f, -0.8f, 0.2f, -0.55f, 0.2f, -0.4f); lineTo(0.2f, 0.4f)
    lineTo(0.62f, 0.86f); lineTo(0.62f, 1f); lineTo(0.2f, 0.84f); lineTo(0.12f, 1f); lineTo(-0.12f, 1f); lineTo(-0.2f, 0.84f)
    lineTo(-0.62f, 1f); lineTo(-0.62f, 0.86f); lineTo(-0.2f, 0.4f); lineTo(-0.2f, -0.4f)
    cubicTo(-0.2f, -0.55f, -0.2f, -0.8f, 0f, -1f); close()
}
/** Pictograms drawn on a 24 unit grid (as Material Symbols are), turned into paths centred on 0 in a box from -1 to 1. */
private fun fromSvg(d: String): Path = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath().apply {
    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
    translate(Offset(-12f, -12f))
    transform(androidx.compose.ui.graphics.Matrix().apply { scale(1f / 12f, 1f / 12f) })
}
private val plane by lazy { fromSvg("M 12 2 Q 12.6 2.5 13.5 5.4 Q 14.3 7.4 14.4 8.8 L 21.1 13.8 Q 21.8 14.3 21.8 15.1 L 21.8 15.7 Q 21.8 16.4 21.0 16.3 L 14.3 15.6 L 14.2 17.3 L 17.3 19.0 Q 17.9 19.4 17.9 20.1 L 17.9 20.5 Q 17.9 21.2 17.1 21.1 L 14.0 20.4 L 13.9 21.3 Q 13.9 21.9 13.3 21.9 L 12.7 21.9 Q 12.2 21.9 12.1 21.3 L 12 20.6 L 11.9 21.3 Q 11.8 21.9 11.3 21.9 L 10.7 21.9 Q 10.1 21.9 10.1 21.3 L 10.0 20.4 L 6.9 21.1 Q 6.1 21.2 6.1 20.5 L 6.1 20.1 Q 6.1 19.4 6.7 19.0 L 9.8 17.3 L 9.7 15.6 L 3.0 16.3 Q 2.2 16.4 2.2 15.7 L 2.2 15.1 Q 2.2 14.3 2.9 13.8 L 9.6 8.8 Q 9.7 7.4 10.5 5.4 Q 11.4 2.5 12 2 Z M 12 5.4 C 12.45 5.4 12.7 6.1 12.7 7.1 C 12.7 8.1 12.45 8.8 12 8.8 C 11.55 8.8 11.3 8.1 11.3 7.1 C 11.3 6.1 11.55 5.4 12 5.4 Z") }
private val bomb by lazy { fromSvg("M 12 2 C 13.8 2 14.8 3.3 14.8 5.2 L 14.8 9.6 L 19.2 11.4 Q 19.9 11.7 19.9 12.4 L 19.9 13.2 Q 19.9 13.9 19.1 13.8 L 14.7 13.2 C 14.6 15.6 13.9 17.3 13.3 18.3 L 15.3 19.3 Q 16.0 19.6 16.0 20.3 L 16.0 21.0 Q 16.0 21.7 15.2 21.7 L 8.8 21.7 Q 8.0 21.7 8.0 21.0 L 8.0 20.3 Q 8.0 19.6 8.7 19.3 L 10.7 18.3 C 10.1 17.3 9.4 15.6 9.3 13.2 L 4.9 13.8 Q 4.1 13.9 4.1 13.2 L 4.1 12.4 Q 4.1 11.7 4.8 11.4 L 9.2 9.6 L 9.2 5.2 C 9.2 3.3 10.2 2 12 2 Z M 10.3 6.5 L 13.7 6.5 C 14.0 6.5 14.2 6.7 14.2 7.0 C 14.2 7.3 14.0 7.5 13.7 7.5 L 10.3 7.5 C 10.0 7.5 9.8 7.3 9.8 7.0 C 9.8 6.7 10.0 6.5 10.3 6.5 Z M 12 16.2 C 12.3 16.2 12.5 16.5 12.5 16.8 L 12.5 20.4 C 12.5 20.7 12.3 21.0 12 21.0 C 11.7 21.0 11.5 20.7 11.5 20.4 L 11.5 16.8 C 11.5 16.5 11.7 16.2 12 16.2 Z") }
private val quad by lazy { fromSvg("M 12 5.4 L 12.4 5.4 Q 13.0 5.4 13.2 6.0 L 13.6 7.2 L 14.80 8.15 A 3.7 3.7 0 1 1 16.15 9.50 L 14.2 11.2 L 14.2 12.8 L 16.15 14.50 A 3.7 3.7 0 1 1 14.80 15.85 L 13.8 16.6 Q 13.8 17.4 13.0 17.4 L 11.0 17.4 Q 10.2 17.4 10.2 16.6 L 9.20 15.85 A 3.7 3.7 0 1 1 7.85 14.50 L 9.8 12.8 L 9.8 11.2 L 7.85 9.50 A 3.7 3.7 0 1 1 9.20 8.15 L 10.4 7.2 L 10.8 6.0 Q 11.0 5.4 11.6 5.4 Z M 18.0 4.3 A 2.0 2.0 0 1 0 18.0 8.3 A 2.0 2.0 0 1 0 18.0 4.3 Z M 18.0 15.7 A 2.0 2.0 0 1 0 18.0 19.7 A 2.0 2.0 0 1 0 18.0 15.7 Z M 6.0 15.7 A 2.0 2.0 0 1 0 6.0 19.7 A 2.0 2.0 0 1 0 6.0 15.7 Z M 6.0 4.3 A 2.0 2.0 0 1 0 6.0 8.3 A 2.0 2.0 0 1 0 6.0 4.3 Z") }

/**
 * The pictogram itself, no badge: solid in the kind's colour with a thin light outline so it stays readable on any fill,
 * turned [heading] degrees clockwise from north (nose up when the post gives no heading).
 */
internal fun DrawScope.drawThreat(type: ThreatType, c: Offset, r: Float, heading: Float?, colour: Color, halo: Color = Color.White) {
    val shape = when (type) { ThreatType.DRONE -> delta; ThreatType.JET_DRONE -> jet; ThreatType.MISSILE -> missile; ThreatType.BOMB -> bomb; ThreatType.AIRCRAFT -> plane; ThreatType.RECON -> quad }
    withTransform({ translate(c.x, c.y); rotate(heading ?: 0f, Offset.Zero); scale(r, r, Offset.Zero) }) {
        drawPath(shape, halo, style = Stroke(width = (r * 0.22f).coerceAtLeast(2.5f) / r, join = StrokeJoin.Round))
        drawPath(shape, colour)
        // A fuselage line for the delta and a band on the missile, in the outline colour: what tells them from a plain arrow.
        if (type == ThreatType.DRONE) drawLine(halo, Offset(0f, -0.5f), Offset(0f, 0.6f), 0.1f)
        if (type == ThreatType.MISSILE) drawLine(halo, Offset(-0.2f, -0.1f), Offset(0.2f, -0.1f), 0.09f)
    }
}

/** A silhouette at a fixed size, for legends and cards. */
@Composable
internal fun ThreatGlyph(type: ThreatType, size: Dp = 18.dp, heading: Float? = null, halo: Color = Color.Transparent) {
    Canvas(Modifier.size(size)) { drawThreat(type, center, this.size.minDimension * 0.46f, heading, threatColour(type), halo) }
}
