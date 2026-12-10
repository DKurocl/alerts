package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
    ThreatType.BALLISTIC -> Color(0xFFB91C1C)
    ThreatType.BOMB -> Color(0xFF9333EA); ThreatType.AIRCRAFT -> Color(0xFF2563EB); ThreatType.RECON -> Color(0xFF16A34A)
}

/** Pictograms drawn on a 24 unit grid (as Material Symbols are), turned into paths centred on 0 in a box from -1 to 1. */
private fun fromSvg(d: String): Path = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath().apply {
    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
    translate(Offset(-12f, -12f))
    transform(androidx.compose.ui.graphics.Matrix().apply { scale(1f / 12f, 1f / 12f) })
}
private val delta by lazy { fromSvg("M 12 2 C 12.6 2 13 2.5 13 3.2 L 13.1 6.2 L 21.1 15.6 Q 21.8 16.3 21.8 17.2 L 21.8 18.8 Q 21.8 19.6 21.0 19.6 Q 20.3 19.6 20.2 18.8 L 13.3 17.6 L 13.1 19.8 L 15.2 19.8 Q 16 19.8 16 20.6 Q 16 21.4 15.2 21.4 L 8.8 21.4 Q 8 21.4 8 20.6 Q 8 19.8 8.8 19.8 L 10.9 19.8 L 10.7 17.6 L 3.8 18.8 Q 3.7 19.6 3.0 19.6 Q 2.2 19.6 2.2 18.8 L 2.2 17.2 Q 2.2 16.3 2.9 15.6 L 10.9 6.2 L 11 3.2 C 11 2.5 11.4 2 12 2 Z") }
private val jet by lazy { fromSvg("M 12 2 C 12.7 2 13.2 2.5 13.2 3.3 L 13.2 6.6 L 21.0 14.8 Q 21.6 15.4 21.6 16.2 L 21.6 17.5 Q 21.6 18.3 20.8 18.3 L 14.8 18.3 Q 14.4 18.3 14.2 17.4 Q 14.0 16.6 13.7 16.6 Q 13.4 16.6 13.4 17.4 L 13.4 20.9 Q 13.4 21.7 12.6 21.7 L 11.4 21.7 Q 10.6 21.7 10.6 20.9 L 10.6 17.4 Q 10.6 16.6 10.3 16.6 Q 10.0 16.6 9.8 17.4 Q 9.6 18.3 9.2 18.3 L 3.2 18.3 Q 2.4 18.3 2.4 17.5 L 2.4 16.2 Q 2.4 15.4 3.0 14.8 L 10.8 6.6 L 10.8 3.3 C 10.8 2.5 11.3 2 12 2 Z M 12 17.8 C 12.3 17.8 12.55 18.05 12.55 18.35 L 12.55 20.05 C 12.55 20.35 12.3 20.6 12 20.6 C 11.7 20.6 11.45 20.35 11.45 20.05 L 11.45 18.35 C 11.45 18.05 11.7 17.8 12 17.8 Z") }
private val missile by lazy { fromSvg("M 12 2 Q 12.5 2.4 13.3 4.8 L 13.4 9.8 L 21.0 12.2 Q 21.7 12.4 21.7 13.1 L 21.7 13.7 Q 21.7 14.3 21.0 14.2 L 13.4 12.8 L 13.4 17.8 L 16.5 19.6 Q 17.1 20.0 17.1 20.7 L 17.1 21.2 Q 17.1 21.8 16.4 21.6 L 13.3 20.7 L 13.1 21.4 Q 13.1 21.9 12.6 21.9 L 11.4 21.9 Q 10.9 21.9 10.9 21.4 L 10.7 20.7 L 7.6 21.6 Q 6.9 21.8 6.9 21.2 L 6.9 20.7 Q 6.9 20.0 7.5 19.6 L 10.6 17.8 L 10.6 12.8 L 3.0 14.2 Q 2.3 14.3 2.3 13.7 L 2.3 13.1 Q 2.3 12.4 3.0 12.2 L 10.6 9.8 L 10.7 4.8 Q 11.5 2.4 12 2 Z M 12 17.6 C 12.3 17.6 12.5 17.9 12.5 18.2 L 12.5 20.8 C 12.5 21.1 12.3 21.4 12 21.4 C 11.7 21.4 11.5 21.1 11.5 20.8 L 11.5 18.2 C 11.5 17.9 11.7 17.6 12 17.6 Z") }
/** A ballistic missile: a slim body with small fins and no wings, so it never reads as a cruise missile or an aircraft. */
private val ballistic by lazy { fromSvg("M 12 1.6 Q 13.7 3.6 13.7 6.8 L 13.7 16.4 L 16.3 19.6 L 16.3 21.6 L 13.5 20.3 L 13.1 21.9 L 10.9 21.9 L 10.5 20.3 L 7.7 21.6 L 7.7 19.6 L 10.3 16.4 L 10.3 6.8 Q 10.3 3.6 12 1.6 Z M 12 8.2 C 12.4 8.2 12.6 8.5 12.6 8.9 L 12.6 13.5 C 12.6 13.9 12.4 14.2 12 14.2 C 11.6 14.2 11.4 13.9 11.4 13.5 L 11.4 8.9 C 11.4 8.5 11.6 8.2 12 8.2 Z") }
private val plane by lazy { fromSvg("M 12 2 Q 12.6 2.5 13.5 5.4 Q 14.3 7.4 14.4 8.8 L 21.1 13.8 Q 21.8 14.3 21.8 15.1 L 21.8 15.7 Q 21.8 16.4 21.0 16.3 L 14.3 15.6 L 14.2 17.3 L 17.3 19.0 Q 17.9 19.4 17.9 20.1 L 17.9 20.5 Q 17.9 21.2 17.1 21.1 L 14.0 20.4 L 13.9 21.3 Q 13.9 21.9 13.3 21.9 L 12.7 21.9 Q 12.2 21.9 12.1 21.3 L 12 20.6 L 11.9 21.3 Q 11.8 21.9 11.3 21.9 L 10.7 21.9 Q 10.1 21.9 10.1 21.3 L 10.0 20.4 L 6.9 21.1 Q 6.1 21.2 6.1 20.5 L 6.1 20.1 Q 6.1 19.4 6.7 19.0 L 9.8 17.3 L 9.7 15.6 L 3.0 16.3 Q 2.2 16.4 2.2 15.7 L 2.2 15.1 Q 2.2 14.3 2.9 13.8 L 9.6 8.8 Q 9.7 7.4 10.5 5.4 Q 11.4 2.5 12 2 Z M 12 5.4 C 12.45 5.4 12.7 6.1 12.7 7.1 C 12.7 8.1 12.45 8.8 12 8.8 C 11.55 8.8 11.3 8.1 11.3 7.1 C 11.3 6.1 11.55 5.4 12 5.4 Z") }
private val bomb by lazy { fromSvg("M 12 2 C 14.1 2 15.6 3.6 15.6 6 L 15.6 10.5 L 17.6 11.7 Q 18.2 12 18.2 12.6 L 18.2 13.2 Q 18.2 13.8 17.4 13.7 L 15.5 13 L 14.8 17.5 L 16.5 19 Q 17.1 19.5 17.1 20.2 L 17.1 21 Q 17.1 21.7 16.3 21.7 L 12.9 20.8 L 12.8 21.4 Q 12.8 21.9 12 21.9 Q 11.2 21.9 11.2 21.4 L 11.1 20.8 L 7.7 21.7 Q 6.9 21.7 6.9 21 L 6.9 20.2 Q 6.9 19.5 7.5 19 L 9.2 17.5 L 8.5 13 L 6.6 13.7 Q 5.8 13.8 5.8 13.2 L 5.8 12.6 Q 5.8 12 6.4 11.7 L 8.4 10.5 L 8.4 6 C 8.4 3.6 9.9 2 12 2 Z M 12 16.3 C 12.35 16.3 12.6 16.6 12.6 16.9 L 12.6 19.8 C 12.6 20.15 12.35 20.4 12 20.4 C 11.65 20.4 11.4 20.15 11.4 19.8 L 11.4 16.9 C 11.4 16.6 11.65 16.3 12 16.3 Z M 10.5 5.2 L 13.5 5.2 C 13.8 5.2 14 5.4 14 5.7 C 14 6 13.8 6.2 13.5 6.2 L 10.5 6.2 C 10.2 6.2 10 6 10 5.7 C 10 5.4 10.2 5.2 10.5 5.2 Z") }
private val quad by lazy { fromSvg("M 12 5.4 L 12.4 5.4 Q 13.0 5.4 13.2 6.0 L 13.6 7.2 L 14.80 8.15 A 3.7 3.7 0 1 1 16.15 9.50 L 14.2 11.2 L 14.2 12.8 L 16.15 14.50 A 3.7 3.7 0 1 1 14.80 15.85 L 13.8 16.6 Q 13.8 17.4 13.0 17.4 L 11.0 17.4 Q 10.2 17.4 10.2 16.6 L 9.20 15.85 A 3.7 3.7 0 1 1 7.85 14.50 L 9.8 12.8 L 9.8 11.2 L 7.85 9.50 A 3.7 3.7 0 1 1 9.20 8.15 L 10.4 7.2 L 10.8 6.0 Q 11.0 5.4 11.6 5.4 Z M 18.0 4.3 A 2.0 2.0 0 1 0 18.0 8.3 A 2.0 2.0 0 1 0 18.0 4.3 Z M 18.0 15.7 A 2.0 2.0 0 1 0 18.0 19.7 A 2.0 2.0 0 1 0 18.0 15.7 Z M 6.0 15.7 A 2.0 2.0 0 1 0 6.0 19.7 A 2.0 2.0 0 1 0 6.0 15.7 Z M 6.0 4.3 A 2.0 2.0 0 1 0 6.0 8.3 A 2.0 2.0 0 1 0 6.0 4.3 Z") }

/**
 * The pictogram itself, no badge: solid in the kind's colour with a thin light outline so it stays readable on any fill,
 * turned [heading] degrees clockwise from north (nose up when the post gives no heading).
 */
internal fun DrawScope.drawThreat(type: ThreatType, c: Offset, r: Float, heading: Float?, colour: Color, halo: Color = Color.White) {
    val shape = when (type) { ThreatType.DRONE -> delta; ThreatType.JET_DRONE -> jet; ThreatType.MISSILE -> missile; ThreatType.BALLISTIC -> ballistic; ThreatType.BOMB -> bomb; ThreatType.AIRCRAFT -> plane; ThreatType.RECON -> quad }
    withTransform({ translate(c.x, c.y); rotate(heading ?: 0f, Offset.Zero); scale(r, r, Offset.Zero) }) {
        drawPath(shape, halo, style = Stroke(width = (r * 0.22f).coerceAtLeast(2.5f) / r, join = StrokeJoin.Round))
        drawPath(shape, colour)
    }
}

/** A silhouette at a fixed size, for lists and cards. */
@Composable
internal fun ThreatGlyph(type: ThreatType, size: Dp = 18.dp, heading: Float? = null, halo: Color = Color.Transparent) {
    // On a dark surface the darker silhouettes (missile, aircraft, bomb) are lifted toward white so they keep 3:1 against the card.
    // The same ink as on the map: the silhouette says the kind, so the list and the map read alike.
    val colour = androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(size)) { drawThreat(type, center, this.size.minDimension * 0.46f, heading, colour, halo) }
}
