package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import ua.olex.family.Glyph
import ua.olex.family.Symbol

// A range is part of the row's spoken text. A content description can mask the subject
// and room when the row merges its children into a single accessibility action.
private fun Modifier.spokenRange(range: String) = clearAndSetSemantics { text = AnnotatedString(range) }

private val unitGap = Regex("""(?<=\d) (?=(?:min|h|d)\b)""")

/** Keep the short form when it fits. On narrower cards, break between facts and keep units beside their numbers. */
@Composable
internal fun TimingSummary(summary: String, ink: Color) {
    val style = MaterialTheme.typography.bodyLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fits = measurer.measure(summary, style, softWrap = false).size.width <= constraints.maxWidth
        val label = if (fits) summary else summary.replace(" · ", "\n").replace(unitGap, "\u00a0")
        Text(label, style = style, color = ink)
    }
}

/** Both schedule cards have the full width. Keep room for the arrow and a gap on each side. */
@Composable
internal fun ScheduleRange(start: String, end: String, ink: Color) {
    val type = MaterialTheme.typography
    val clock = type.displaySmall.copy(fontFeatureSettings = "tnum")
    val compact = type.titleLarge.copy(fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val arrowAndGaps = with(LocalDensity.current) { 56.dp.roundToPx() }
    val range = "$start to $end"
    BoxWithConstraints(Modifier.fillMaxWidth().spokenRange(range)) {
        val width = measurer.measure(start, clock).size.width + measurer.measure(end, clock).size.width
        if (constraints.maxWidth >= width + arrowAndGaps) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(start, style = clock, color = ink)
                Symbol(Glyph.ARROW_FORWARD, color = ink)
                Text(end, style = clock, color = ink)
            }
        } else {
            val fits = measurer.measure(range, compact).size.width <= constraints.maxWidth
            Text(if (fits) range else "$start\nto $end", style = compact, color = ink)
        }
    }
}

/** List rows pair the start with a quieter end. Only the first event in Now gets extra emphasis. */
@Composable
internal fun AgendaTime(start: String, end: String, prominent: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.widthIn(min = 64.dp * LocalDensity.current.fontScale).spokenRange("$start to $end")) {
        Text(start, style = (if (prominent) type.titleLarge else type.titleMedium).copy(fontFeatureSettings = "tnum"),
            color = if (prominent) scheme.primary else scheme.onSurface, maxLines = 1, softWrap = false)
        Text(end, style = type.bodyMedium.copy(fontFeatureSettings = "tnum"), color = scheme.onSurfaceVariant,
            maxLines = 1, softWrap = false)
    }
}

/** Keep the reading order of times and subjects consistent across all agendas. */
@Composable
internal fun stackedAgenda(): Boolean {
    val density = LocalDensity.current
    return density.fontScale > 1.3f ||
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width < 380 * density.density
}
