package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawWithContent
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
internal fun ReportSymbol(type: ThreatType, direction: ReportDirection = ReportDirection.UNKNOWN) {
    val heading = direction.rotation
    val ink = androidx.compose.material3.LocalContentColor.current
    val modifier = if (heading == null) Modifier else Modifier.rotate(heading).drawWithContent {
        drawContent()
        val tip = androidx.compose.ui.geometry.Offset(size.width / 2f, -5.dp.toPx())
        val delta = androidx.compose.ui.geometry.Offset(5.dp.toPx(), 4.dp.toPx())
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(ink, tip, tip + delta, 1.8.dp.toPx(), cap)
        drawLine(ink, tip, tip + delta.copy(x = -delta.x), 1.8.dp.toPx(), cap)
    }
    Symbol(drawable = type.reportDrawable ?: return, modifier = modifier, size = 22.dp)
}

/** Categories, the total and the map/list split count distinct reports. */
@Composable
internal fun ReportShortcut(
    reports: List<MapReport>, emptyState: String?, topSpaceDp: Float, modifier: Modifier,
    sourceTime: String?, onOpenSource: (String) -> Unit, open: () -> Unit,
) {
    val types = reports.groupingBy { it.mark.threat.type }.eachCount().toSortedMap()
    val counts = reports.breakdown()
    val published = reports.firstOrNull()?.provider == true
    val total = reports.size
    val groupTotal = if (published) reports.sumOf { it.units }.takeIf { it > total } else null
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = androidx.compose.ui.platform.LocalDensity.current
    val font = density.fontScale.coerceAtLeast(1f)
    val large = font > 1.3f
    val roomy = !large && window.height > window.width && reports.isNotEmpty()
    val headerHeight = if (sourceTime == null) 84f else 102f
    val lines = if (roomy) ((topSpaceDp - headerHeight * font) / (28f * font)).toInt().coerceIn(0, 3) else 0
    val unpinned = reports.filterNot { it.canPin }
        .sortedByDescending { published && it.direction.rotation != null }.take(lines)
    val haptics = ua.olex.family.rememberHaptics()
    Surface(onClick = { haptics.tick(); open() }, modifier = modifier.semantics {
        contentDescription = if (types.isEmpty()) emptyState ?: "Reports off" else
            types.entries.joinToString(", ", prefix = "Public reports: ", postfix = ". $counts") { "${it.key.label} ${it.value}" } +
                if (published) ". " + reports.courseSummary() else ""
    }, shape = if (roomy || sourceTime != null) RoundedCornerShape(22.dp) else CircleShape,
        color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Column(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(when {
                    emptyState == null -> "Reports off"
                    groupTotal != null && !roomy -> "$total reports · $groupTotal objects"
                    published || (!roomy && reports.isNotEmpty()) -> "Reports · $total"
                    else -> "Reports"
                }, style = MaterialTheme.typography.labelLarge)
                if (roomy) {
                    val available = window.width / (density.density * font)
                    val limit = when {
                        published && (available < 340 || total >= 1000) -> 1
                        available < 390 || total >= 100 -> 2
                        else -> 3
                    }
                    types.entries.sortedByDescending { it.value }.take(limit).forEach { (type, count) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ReportSymbol(type)
                            Text(count.toString(), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (types.size > limit) Text("+${types.size - limit}", style = MaterialTheme.typography.labelMedium)
                }
                Symbol(ua.olex.family.Glyph.CHEVRON_RIGHT, size = 18.dp)
            }
            if (roomy) {
                Text(counts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // A reported course belongs beside its destination, never at a made-up position.
            for (item in unpinned) {
                Row(Modifier.padding(top = 6.dp).widthIn(max = 246.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportSymbol(item.mark.threat.type, if (published) ReportDirection.UNKNOWN else item.direction)
                    val group = if (item.units > 1L) "×${item.units} " else ""
                    Text(group + item.placeLabel, modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (published) item.direction.rotation?.let { course ->
                        Symbol(ua.olex.family.Glyph.ARROW_UPWARD, size = 20.dp,
                            modifier = Modifier.rotate(course).semantics { contentDescription = item.direction.description })
                    }
                }
            }
            // Keep the link at the end of the footer, away from the main tap on Reports.
            if (sourceTime != null) ReportSourceLine(sourceTime, onOpenSource,
                modifier = if (unpinned.isEmpty()) Modifier else Modifier.padding(top = 6.dp),
                prefix = if (roomy && groupTotal != null) "$groupTotal objects" else null)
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
