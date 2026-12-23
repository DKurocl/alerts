package ua.olex.alerts

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.PushMoment
import ua.olex.alerts.model.PushSpan
import ua.olex.alerts.model.outageZone
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.PageScaffold
import ua.olex.family.SwitchRow
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val testEnd = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

internal fun seconds(millis: Long): String = "%.1f s".format(Locale.ENGLISH, millis / 1000.0)

private fun pushes(count: Int) = if (count == 1) "1 push" else "$count pushes"

internal fun spanLine(span: PushSpan): String = if (span.pushes == 1) seconds(span.typical) + " · 1 push"
    else "Usually ${seconds(span.typical)}, slowest ${seconds(span.slowest)} · ${pushes(span.pushes)}"

/** How long the relay's pushes take to become a notice on this phone, and the test that measures it. */
@Composable
internal fun PushSpeedPage(speed: PushSpeed, state: AppState, actions: AppActions, onBack: () -> Unit) {
    val report = speed.report
    val running = state.schedule.now.toEpochMilli() < speed.until
    val allowed = state.schedule.access.notifications && state.schedule.settings?.mode?.let(PushTopic::wanted) == true
    PageScaffold("Push speed", onBack) {
        FamilyGroup("Speed test", listOf { p ->
            SwitchRow(p, "Send test pushes", when {
                running -> "Until ${testEnd.format(Instant.ofEpochMilli(speed.until).atZone(outageZone))} · ${report.testsArrived} arrived, ${report.testsMissed} missed"
                !state.schedule.access.notifications -> "Allow notifications first"
                !allowed -> "Choose Server push in Monitoring first"
                else -> "Silent, about 22 a day for 3 days"
            }, running, enabled = running || allowed, onChange = actions.onSpeedTest)
        })
        val spans = report.spans()
        if (spans.isNotEmpty()) FamilyGroup("From the server to a notice", buildList {
            for ((moment, title) in listOf(PushMoment.SCREEN_ON to "Screen on", PushMoment.SCREEN_OFF to "Screen off", PushMoment.ASLEEP to "Phone in deep sleep")) {
                spans[moment]?.let { span -> add { p -> FamilyRow(p, title, spanLine(span)) } }
            }
        })
        val lowered = report.traces.count { it.lowered }
        if (lowered > 0) FamilyGroup(null, listOf { p -> FamilyRow(p, "Lowered by Google", "${pushes(lowered)} arrived without high priority", leading = { EntryIcon(Glyph.INFO) }) })
        if (report.traces.isNotEmpty()) FamilyGroup(null, listOf { p ->
            FamilyRow(p, "Share the log", "${pushes(report.traces.size)} on this phone", leading = { EntryIcon(Glyph.SHARE) }, onClick = actions.onShareSpeed)
        })
        Text("Tests are never sent during an alert. Their notices say that they are tests.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    }
}
