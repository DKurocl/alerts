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

/** What Ukrenergo says about the grid, as one row, only when it says something that touches the owner: emergencies, cuts, schedules or a fresh attack. */
internal fun gridRow(status: GridStatus, now: Instant, onOpen: () -> Unit): (@Composable (ua.olex.family.RowPlace) -> Unit)? {
    if (status.level == GridLevel.CALM) return null
    val ago = status.at?.let { Duration.between(it, now).coerceAtLeast(Duration.ZERO) }?.takeIf { it < Duration.ofHours(6) }?.let { " ${it.words()} ago." }.orEmpty()
    val glyph = when (status.level) { GridLevel.EMERGENCY_HERE, GridLevel.CUTS_HERE -> Glyph.WARNING; GridLevel.SCHEDULES -> Glyph.BOLT; else -> Glyph.INFO }
    return { p -> FamilyRow(p, status.title, status.detail + ago, leading = { EntryIcon(glyph) }, highlighted = status.level == GridLevel.EMERGENCY_HERE, onClick = onOpen) }
}

/** The grid on the Power page: silent unless the grid is in emergency or cut here, because a schedule notice only repeats what the page already shows. */
@Composable
internal fun GridCard(status: GridStatus, now: Instant, onOpen: () -> Unit) {
    if (status.level != GridLevel.EMERGENCY_HERE && status.level != GridLevel.CUTS_HERE) return
    gridRow(status, now, onOpen)?.let { row -> FamilyGroup(null, listOf(row)) }
}
