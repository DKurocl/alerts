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

/**
 * What Ukrenergo says about the grid, as one row, and only when the grid is in emergency or cut where the owner lives. A notice of schedules
 * or an attack elsewhere only repeats what the Power page already shows, so it stays silent.
 */
internal fun gridRow(status: GridStatus, now: Instant, onOpen: () -> Unit): (@Composable (ua.olex.family.RowPlace) -> Unit)? {
    if (status.level != GridLevel.EMERGENCY_HERE && status.level != GridLevel.CUTS_HERE) return null
    val ago = status.at?.let { Duration.between(it, now).coerceAtLeast(Duration.ZERO) }?.takeIf { it < Duration.ofHours(6) }?.let { " ${it.words()} ago." }.orEmpty()
    return { p -> FamilyRow(p, status.title, status.detail + ago, leading = { EntryIcon(Glyph.WARNING) }, highlighted = status.level == GridLevel.EMERGENCY_HERE, onClick = onOpen) }
}

/** The grid on the Power page, as its own group. */
@Composable
internal fun GridCard(status: GridStatus, now: Instant, onOpen: () -> Unit) {
    gridRow(status, now, onOpen)?.let { row -> FamilyGroup(null, listOf(row)) }
}
