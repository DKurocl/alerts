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
internal fun gridLine(status: GridStatus, now: Instant): InfoLine? {
    if (status.level != GridLevel.EMERGENCY_HERE && status.level != GridLevel.CUTS_HERE) return null
    val ago = status.at?.let { Duration.between(it, now).coerceAtLeast(Duration.ZERO) }?.takeIf { it < Duration.ofHours(6) }?.let { " ${it.words()} ago." }.orEmpty()
    return InfoLine(status.title, status.detail + ago, Glyph.WARNING, alert = status.level == GridLevel.EMERGENCY_HERE)
}

internal fun gridRow(status: GridStatus, now: Instant, onOpen: () -> Unit): (@Composable (ua.olex.family.RowPlace) -> Unit)? {
    val line = gridLine(status, now) ?: return null
    return { p -> FamilyRow(p, line.title, line.summary, leading = { EntryIcon(Glyph.WARNING) }, highlighted = line.alert, onClick = onOpen) }
}

/** The grid on the Power page, as its own group. */
@Composable
internal fun GridCard(status: GridStatus, now: Instant, onOpen: () -> Unit) {
    gridRow(status, now, onOpen)?.let { row -> FamilyGroup(null, listOf(row)) }
}
