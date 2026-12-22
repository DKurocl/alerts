package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.family.Symbol
import ua.olex.alerts.model.AlertCause
import ua.olex.alerts.model.ThreatType
import ua.olex.family.RowPlace
import ua.olex.family.FamilyRow

internal val ThreatType.reportDrawable: Int?
    get() = when (this) {
        ThreatType.DRONE -> R.drawable.civil_warning_drones
        ThreatType.JET_DRONE -> R.drawable.civil_warning_jet
        ThreatType.RECON -> R.drawable.civil_warning_quad
        ThreatType.BALLISTIC -> R.drawable.civil_warning_ballistic
        ThreatType.MISSILE -> R.drawable.civil_warning_cruise
        ThreatType.BOMB -> R.drawable.civil_warning_bombs
        ThreatType.FPV -> R.drawable.civil_warning_fpv
        ThreatType.AIRCRAFT -> R.drawable.civil_warning_aircraft
        ThreatType.UNCLASSIFIED -> R.drawable.civil_warning_unknown
    }

@Composable
internal fun reportShape(drawable: Int): Path {
    val vector = ImageVector.vectorResource(drawable)
    return remember(vector) {
        val path = vector.root[0] as VectorPath
        path.pathData.toPath().apply { fillType = path.pathFillType }
    }
}

// The same authored symbol in the list, selected row, legend, replay and live canvas.
// The published compass sector has a chevron. An upright outline has no implied course.
internal fun DrawScope.drawReportMark(
    shape: Path?, centre: Offset, side: Float, direction: ReportDirection, ink: Color, paper: Color,
    /** The exact course of a tracked target; a publication turns only to its broad direction. */
    rotation: Float? = direction.rotation,
) {
    val heading = rotation
    withTransform({
        translate(centre.x - side / 2, centre.y - side / 2)
        scale(side / 24f, side / 24f, Offset.Zero)
        if (heading != null) rotate(heading, Offset(12f, 12f))
    }) {
        if (shape != null) {
            drawPath(shape, paper, style = Stroke(width = 3.4f, join = StrokeJoin.Round))
            if (heading == null) {
                drawPath(shape, paper)
                drawPath(shape, ink, style = Stroke(width = 1.6f, join = StrokeJoin.Round))
            } else drawPath(shape, ink)
        }
        if (heading != null) {
            val tip = Offset(12f, -6f)
            fun chevron(color: Color, width: Float) {
                drawLine(color, tip, Offset(6.5f, -1f), width, StrokeCap.Round)
                drawLine(color, tip, Offset(17.5f, -1f), width, StrokeCap.Round)
            }
            chevron(paper, 5f)
            chevron(ink, 2.5f)
        }
    }
}

@Composable
internal fun ReportSymbol(type: ThreatType, direction: ReportDirection? = null) {
    val drawable = type.reportDrawable ?: return
    if (direction == null) {
        Symbol(drawable = drawable, size = 22.dp)
        return
    }
    val shape = reportShape(drawable)
    val ink = androidx.compose.material3.LocalContentColor.current
    val paper = ua.olex.family.Surfaces.card
    Canvas(Modifier.size(32.dp)) { drawReportMark(shape, center, 21.dp.toPx(), direction, ink, paper) }
}

/** Fixed report entry outside the map. Groups, source time and individual reports have different units. */
@Composable
internal fun ReportShortcut(
    reports: List<MapReport>, emptyState: String?, modifier: Modifier,
    sourceTime: String?, onOpenSource: (String) -> Unit, showCountry: (() -> Unit)?, open: () -> Unit,
) {
    val counts = remember(reports) { ReportCounts(reports) }
    val types = counts.types
    val density = androidx.compose.ui.platform.LocalDensity.current
    val font = density.fontScale
    val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width / density.density
    val roomy = font <= 1.15f && width in 380f..600f && counts.total < 1000L
    val haptics = ua.olex.family.rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    val countryAction: @Composable () -> Unit = {
        if (showCountry != null) ua.olex.family.FamilyButton("Show Ukraine", showCountry, kind = ua.olex.family.ButtonKind.TEXT)
    }
    Surface(onClick = { haptics.tick(); open() }, modifier = modifier.fillMaxWidth().semantics {
        contentDescription = if (types.isEmpty()) emptyState ?: "Reports off" else
            types.entries.joinToString(", ", prefix = "Public reports: ", postfix = ". ${counts.breakdown}") { "${it.key.label} ${it.value}" } +
                if (counts.published) ". " + counts.summary else ""
    }, shape = RoundedCornerShape(ua.olex.family.UiTokens.rowOuterCorner), color = ua.olex.family.Surfaces.card) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(if (counts.published) counts.title else "Reports", style = MaterialTheme.typography.titleMedium)
                when {
                    sourceTime != null -> ReportSourceLine(sourceTime, onOpenSource,
                        status = when {
                            showCountry != null -> "Outside view"
                            counts.total > 0 && counts.mapped == 0L -> "List only"
                            counts.mapped < counts.total -> "${counts.mapped} on map"
                            else -> null
                        })
                    types.isNotEmpty() -> Text(counts.breakdown, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    else -> Text(emptyState ?: "Reports off", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                if (types.isEmpty() && sourceTime != null && emptyState != null) {
                    Text(emptyState, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                if (roomy && !counts.published && counts.mapped == 0L && reports.isNotEmpty()) {
                    Text(reports.first().placeLabel, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (!roomy) countryAction()
            }
            if (roomy && showCountry != null) {
                countryAction()
            } else if (types.isNotEmpty() && roomy) {
                val visible = remember(counts) { types.entries.sortedByDescending { it.value }.take(2) }
                for ((type, count) in visible) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ReportSymbol(type)
                        Text(count.toString(), style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (types.size > visible.size) {
                    Text("+${counts.total - visible.sumOf { it.value }}", style = MaterialTheme.typography.labelMedium)
                }
            }
            Symbol(ua.olex.family.Glyph.CHEVRON_RIGHT, size = 20.dp)
        }
    }
}

private val AlertCause.silhouette: Int?
    get() = when (this) {
        AlertCause.DRONES -> R.drawable.civil_warning_drones
        AlertCause.BALLISTIC -> R.drawable.civil_warning_ballistic
        AlertCause.CRUISE -> R.drawable.civil_warning_cruise
        AlertCause.BOMBS -> R.drawable.civil_warning_bombs
        else -> null
    }

/** The badge belongs to the selection, with no implied point location on the map. */
@Composable
internal fun CivilWarningBadge(causes: Set<AlertCause>, districtSpecific: Boolean, modifier: Modifier) {
    val icons = causes.sortedBy { it.ordinal }.mapNotNull { cause -> cause.silhouette?.let { cause.label to it } }
    if (icons.isEmpty()) return
    val scope = if (districtSpecific) "Raion" else "Oblast"
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp,
        modifier = modifier.clearAndSetSemantics {
            contentDescription = icons.joinToString(", ", prefix = "$scope warnings: ") { it.first }
        }) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(scope, style = MaterialTheme.typography.labelLarge)
            icons.forEach { (_, drawable) -> Symbol(drawable = drawable) }
        }
    }
}

@Composable
internal fun CivilWarningTypes(causes: Set<AlertCause>, districtSpecific: Boolean) {
    FamilyRow(RowPlace.Alone, if (districtSpecific) "Warnings in this raion" else "Warnings in this oblast",
        causes.sortedBy { it.ordinal }.joinToString(" · ") { it.label })
}
