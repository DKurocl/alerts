package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
        ThreatType.AIRCRAFT -> null
    }

@Composable
internal fun ReportSymbol(type: ThreatType, direction: ReportDirection = ReportDirection.UNKNOWN) {
    val heading = direction.rotation
    val ink = androidx.compose.material3.LocalContentColor.current
    val modifier = if (heading == null) Modifier else Modifier.rotate(heading).drawWithContent {
        drawContent()
        val tip = androidx.compose.ui.geometry.Offset(size.width / 2f, -3.dp.toPx())
        val delta = androidx.compose.ui.geometry.Offset(4.dp.toPx(), 3.dp.toPx())
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(ink, tip, tip + delta, 1.8.dp.toPx(), cap)
        drawLine(ink, tip, tip + delta.copy(x = -delta.x), 1.8.dp.toPx(), cap)
    }
    Symbol(drawable = type.reportDrawable ?: return, modifier = modifier, size = 22.dp)
}

/** A shortcut to the source list. Each symbol stands for a category, never an object count. */
@Composable
internal fun ReportShortcut(reports: List<MapReport>, emptyState: String?, modifier: Modifier, open: () -> Unit) {
    val types = reports.map { it.mark.threat.type }.distinct().sortedBy { it.ordinal }
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    Surface(onClick = open, modifier = modifier.semantics {
        contentDescription = if (types.isEmpty()) emptyState ?: "Reports off" else types.joinToString(", ", prefix = "Public reports: ") { it.label }
    }, shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (emptyState == null) "Reports off" else "Reports", style = MaterialTheme.typography.labelLarge)
            types.take(if (large) 2 else 3).forEach { ReportSymbol(it) }
            Symbol(ua.olex.family.Glyph.CHEVRON_RIGHT, size = 18.dp)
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
