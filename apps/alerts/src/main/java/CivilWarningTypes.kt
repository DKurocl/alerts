package ua.olex.alerts

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.AlertCause
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow

/** Static pictograms for categories explicitly named by a civil warning. */
@Composable
internal fun CivilWarningTypes(causes: Set<AlertCause>, districtSpecific: Boolean) {
    FamilyGroup(if (districtSpecific) "Warnings in this raion" else "Warnings in this oblast",
        causes.sortedBy { it.ordinal }.map { cause -> { place ->
            val silhouette = when (cause) {
                AlertCause.DRONES -> R.drawable.civil_warning_drones
                AlertCause.BALLISTIC -> R.drawable.civil_warning_ballistic
                AlertCause.CRUISE -> R.drawable.civil_warning_cruise
                AlertCause.BOMBS -> R.drawable.civil_warning_bombs
                else -> null
            }
            FamilyRow(place, cause.label, null, leading = silhouette?.let { resource ->
                { Icon(painterResource(resource), contentDescription = null, modifier = Modifier.size(24.dp)) }
            })
        } })
}
