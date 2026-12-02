package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.BandCount
import ua.olex.alerts.model.RiskBand
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.PageScaffold
import java.time.Duration
import kotlin.math.roundToInt

/** "1 in 100", from a rate: the way a person holds a small chance. */
internal fun oneIn(rate: Double): String = "1 in ${(1 / rate.coerceAtLeast(0.002)).roundToInt()}"

/** The outlook for Now as one row: the next hour while calm, how long it usually lasts while an alert runs in the owner's raion. Null when there is nothing honest to say. */
internal fun outlookRow(state: AppState, onOpen: () -> Unit): (@Composable (ua.olex.family.RowPlace) -> Unit)? {
    val model = state.outlook ?: return null
    val air = state.air ?: return null
    val settings = state.schedule.settings ?: return null
    if (!air.isFresh(state.schedule.now, settings.mode) || state.airStatus == ua.olex.alerts.data.SourceStatus.UNAVAILABLE) return null
    if (state.home == AirAlertState.ACTIVE) {
        val since = state.raionSince() ?: return null
        val minutes = Duration.between(since, state.schedule.now).toMinutes().toInt().coerceAtLeast(0)
        val rest = model.remaining(minutes) ?: return null
        return { p -> FamilyRow(p, "Usually about ${rest.median} more minutes",
            "${rest.p25} to ${rest.p80} minutes is typical", leading = { EntryIcon(Glyph.TIMER) }, onClick = onOpen) }
    }
    val outlook = model.forReading(air, settings.raion) ?: return null
    val head = model.heads[settings.raion] ?: model.heads["oblast"] ?: return null
    val counts = state.observed.counts[outlook.band] ?: BandCount()
    val rate = counts.rate(if (outlook.band == RiskBand.RAISED) head.raisedRate else head.lowRate)
    val because = if (outlook.band == RiskBand.LOW || outlook.reasons.isEmpty()) "" else ". Because of " + outlook.reasons.first()
    val title = if (outlook.band == RiskBand.RAISED) "Next hour: raised risk" else "Next hour: low risk"
    return { p -> FamilyRow(p, title, "About ${oneIn(rate)}$because", leading = { EntryIcon(if (outlook.band == RiskBand.RAISED) Glyph.WARNING else Glyph.CHECK_CIRCLE) }, onClick = onOpen) }
}

/** How the outlook works and how well, with the numbers it was checked against. */
@Composable
internal fun OutlookPage(state: AppState, onBack: () -> Unit) {
    val model = state.outlook
    val raion = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val head = model?.heads?.get(raion) ?: model?.heads?.get("oblast")
    PageScaffold("Outlook", onBack) {
        if (model == null || head == null) {
            FamilyGroup(null, listOf { p -> FamilyRow(p, "The outlook is not available", "The model file could not be read.", leading = { EntryIcon(Glyph.INFO) }) })
            return@PageScaffold
        }
        val now = state.air?.let { model.forReading(it, raion) }
        FamilyGroup("Now", listOf(
            { p -> FamilyRow(p, if (now?.band == RiskBand.RAISED) "Raised risk" else "Low risk",  if (now?.band == RiskBand.RAISED) now.reasons.takeIf { it.isNotEmpty() }?.let { "Because of " + it.joinToString(" and ") } ?: "Busier than usual" else "Nothing stands out", leading = { EntryIcon(if (now?.band == RiskBand.RAISED) Glyph.WARNING else Glyph.CHECK_CIRCLE) }) },
        ))
        FamilyGroup("How well it works", listOf(
            { p -> FamilyRow(p, "Tells busy from quiet hours", "${"%.2f".format(head.auc)}, against ${"%.2f".format(head.aucHour)} for the hour alone", leading = { EntryIcon(Glyph.AUTO_AWESOME) }) },
            { p -> FamilyRow(p, "Low risk hours", "${"%.1f".format(head.lowRate * 100)}% ended in an alert (${head.lowMoments} hours)", leading = { EntryIcon(Glyph.CHECK_CIRCLE) }) },
            { p -> FamilyRow(p, "Raised risk hours", "${"%.1f".format(head.raisedRate * 100)}% ended in an alert (${head.raisedMoments} hours)", leading = { EntryIcon(Glyph.WARNING) }) },
            { p -> FamilyRow(p, "Tested on days it never saw", "The last ${model.holdoutDays} days before ${model.trainedThrough}", leading = { EntryIcon(Glyph.HISTORY) }) },
        ))
        val low = state.observed.counts[RiskBand.LOW] ?: BandCount()
        val raised = state.observed.counts[RiskBand.RAISED] ?: BandCount()
        FamilyGroup("On this phone", listOf(
            { p -> FamilyRow(p, "What this phone has seen", "${state.observed.alertsSeen} alerts. Low hours ${low.hits} of ${low.tries}, raised ${raised.hits} of ${raised.tries}", leading = { EntryIcon(Glyph.SPEED) }) },
        ))
        FamilyGroup("Please note", listOf { p -> FamilyRow(p, "A guide, never a warning", "Only the official air raid signal is a warning", leading = { EntryIcon(Glyph.WARNING) }) })
    }
}
