package ua.olex.alerts

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import ua.olex.family.EmptyState
import ua.olex.family.HeroCard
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
            EmptyState(Glyph.INSIGHTS, "Outlook unavailable", "Could not read the saved model.")
            return@PageScaffold
        }
        val low = state.observed.counts[RiskBand.LOW] ?: BandCount()
        val raised = state.observed.counts[RiskBand.RAISED] ?: BandCount()
        HeroCard(container = MaterialTheme.colorScheme.secondaryContainer) {
            Text("Historical patterns", style = MaterialTheme.typography.titleLarge)
            Text("These figures describe past alerts. Follow official air alert notifications.",
                style = MaterialTheme.typography.bodyLarge)
        }
        FamilyGroup("Historical sample", listOf(
            { p -> FamilyRow(p, "Low risk hours", "${oneIn(head.lowRate)} ended in an alert · ${head.lowMoments} moments checked") },
            { p -> FamilyRow(p, "Raised risk hours", "${oneIn(head.raisedRate)} ended in an alert · ${head.raisedMoments} moments checked") },
            { p -> FamilyRow(p, "Test period", "${model.holdoutDays} days before ${model.trainedThrough.format(longDate)}") },
        ))
        FamilyGroup("On this phone", listOf(
            { p -> FamilyRow(p, "Alerts recorded", state.observed.alertsSeen.toString()) },
            { p -> FamilyRow(p, "Low risk hours", observedHours(low)) },
            { p -> FamilyRow(p, "Raised risk hours", observedHours(raised)) },
        ))
    }
}

private fun observedHours(count: BandCount): String = if (count.tries == 0) "No observations yet"
    else "${count.hits} of ${count.tries} ended in an alert"
