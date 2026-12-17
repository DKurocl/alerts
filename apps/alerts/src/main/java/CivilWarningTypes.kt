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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import ua.olex.family.Symbol
import ua.olex.alerts.model.AlertCause
import ua.olex.family.RowPlace
import ua.olex.family.FamilyRow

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
