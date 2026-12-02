package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.alerts.model.GridLevel
import ua.olex.alerts.model.GridStatus
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import java.time.Duration
import java.time.Instant

/** What Ukrenergo says about the grid, only when it says something that touches the owner: emergencies, cuts, schedules or a fresh attack. */
@Composable
internal fun GridCard(status: GridStatus, now: Instant, onOpen: () -> Unit) {
    if (status.level == GridLevel.CALM) return
    val ago = status.at?.let { "Ukrenergo, ${Duration.between(it, now).coerceAtLeast(Duration.ZERO).words()} ago. " }.orEmpty()
    val glyph = when (status.level) { GridLevel.EMERGENCY_HERE, GridLevel.CUTS_HERE -> Glyph.WARNING; GridLevel.SCHEDULES -> Glyph.BOLT; else -> Glyph.INFO }
    FamilyGroup(null, listOf { p -> FamilyRow(p, status.title, ago + status.detail, leading = { EntryIcon(glyph) }, highlighted = status.level == GridLevel.EMERGENCY_HERE, onClick = onOpen) })
}
