package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OblastMap
import ua.olex.family.EmptyState
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.PageScaffold
import ua.olex.family.rememberHaptics
import java.time.Duration

@Composable
private fun rememberOblasts(): OblastMap {
    val context = LocalContext.current
    return remember { OblastMap.parse(context.assets.open("oblasts.txt").bufferedReader().use { it.readText() }) }
}

/** Ukraine drawn from the bundled outlines, coloured by alert state; tap an oblast for its state in words. No map SDK, no tiles, no network. */
@Composable
internal fun MapScreen(state: AppState, bottomBar: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val map = rememberOblasts()
    val haptics = rememberHaptics()
    var selected by rememberSaveable { mutableStateOf(HOME_OBLAST) }
    val air = state.air
    val cs = MaterialTheme.colorScheme
    val colours = mapOf(
        AirAlertState.ACTIVE to cs.error, AirAlertState.PARTIAL to cs.tertiary,
        AirAlertState.NO_ALERT_REPORTED to cs.secondaryContainer, AirAlertState.UNKNOWN to cs.surfaceContainerHighest,
    )
    val line = cs.surface
    val home = cs.primary
    PageScaffold("Map", onBack = null, modifier = modifier, bottomBar = bottomBar) {
        if (air == null) {
            EmptyState(Glyph.MAP, "No alert data yet", if (state.schedule.settings?.hasToken == false) "Add your alerts.in.ua token in Settings to colour the map." else "The map fills in as soon as the first answer arrives.")
            return@PageScaffold
        }
        val under = air.states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys
        val summary = if (under.isEmpty()) "No oblast reports an alert" else "Alerts in ${under.mapNotNull(oblastNames::get).sorted().joinToString(", ")}"
        Canvas(Modifier.fillMaxWidth().aspectRatio(map.width.toFloat() / map.height).semantics { contentDescription = "Map of Ukraine. $summary" }
            .pointerInput(map) {
                detectTapGestures { tap ->
                    val k = map.width / size.width.toFloat()
                    map.at(tap.x * k, tap.y * k)?.let { selected = it.uid; haptics.tick() }
                }
            }) {
            val k = size.width / map.width
            for (o in map.outlines) {
                val path = Path().apply {
                    o.points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * k, y * k) else lineTo(x * k, y * k) }
                    close()
                }
                drawPath(path, colours.getValue(air.states[o.uid] ?: AirAlertState.UNKNOWN))
                drawPath(path, line, style = Stroke(width = 1.5f))
                if (o.uid == selected) drawPath(path, home, style = Stroke(width = 4f))
            }
        }
        Legend(colours)
        val chosen = air.states[selected] ?: AirAlertState.UNKNOWN
        val age = Duration.between(air.checkedAt, state.schedule.now)
        FamilyGroup("Selected", listOf { place ->
            FamilyRow(place, oblastNames[selected] ?: "Oblast", look(chosen).headline + ". Checked " + air.checkedAt.checkedAt(state.schedule.now) + if (age.toMinutes() > 20) " (${age.words()} ago)" else "", leading = { EntryIcon(look(chosen).glyph) })
        })
        if (under.isNotEmpty()) FamilyGroup("Oblasts with an alert", under.sortedBy { oblastNames[it] }.map { uid -> { place ->
            FamilyRow(place, oblastNames[uid] ?: uid, look(air.states[uid]).headline, leading = { EntryIcon(Glyph.WARNING) }, onClick = { selected = uid })
        } })
    }
}

@Composable
private fun Legend(colours: Map<AirAlertState, Color>) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(AirAlertState.ACTIVE to "Alert", AirAlertState.PARTIAL to "Partial", AirAlertState.NO_ALERT_REPORTED to "None reported", AirAlertState.UNKNOWN to "Unknown").forEach { (s, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(colours.getValue(s)))
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
