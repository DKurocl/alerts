package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.alerts.model.BandCount
import ua.olex.alerts.model.RiskBand
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.PageScaffold
import kotlin.math.roundToInt

/** "1 in 100", from a rate: the way a person holds a small chance. */
internal fun oneIn(rate: Double): String = "1 in ${(1 / rate.coerceAtLeast(0.002)).roundToInt()}"

/** A two line fact for a joined block: [alert] draws it in the error container. */
internal class InfoLine(val title: String, val summary: String, val glyph: Glyph, val alert: Boolean = false)

/** How the outlook works and how well, with the numbers it was checked against. */
@Composable
internal fun OutlookPage(state: AppState, onBack: () -> Unit) {
    val model = state.outlook
    val raion = state.schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    val head = model?.heads?.get(raion) ?: model?.heads?.get("oblast")
    PageScaffold("Outlook", onBack) {
        if (model == null || head == null) {
            FamilyGroup(null, listOf { p -> FamilyRow(p, "The outlook is not available", "The model file could not be read.") })
            return@PageScaffold
        }
        FamilyGroup("How well it works", listOf(
            { p -> FamilyRow(p, "Low risk hours", "${oneIn(head.lowRate)} ended in an alert, of ${head.lowMoments} hours checked") },
            { p -> FamilyRow(p, "Raised risk hours", "${oneIn(head.raisedRate)} ended in an alert, of ${head.raisedMoments} hours checked") },
            { p -> FamilyRow(p, "Checked on days it had not seen", "The last ${model.holdoutDays} days before ${model.trainedThrough.format(longDate)}") },
        ))
        val low = state.observed.counts[RiskBand.LOW] ?: BandCount()
        val raised = state.observed.counts[RiskBand.RAISED] ?: BandCount()
        FamilyGroup("On this phone", listOf(
            { p -> FamilyRow(p, "What this phone has seen", "${state.observed.alertsSeen} alerts. Low hours ${low.hits} of ${low.tries}, raised ${raised.hits} of ${raised.tries}") },
        ))
        FamilyGroup("Please note", listOf { p -> FamilyRow(p, "A guide, never a warning", "Only the official air raid signal is a warning") })
    }
}
