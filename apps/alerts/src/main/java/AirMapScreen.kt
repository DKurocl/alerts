package ua.olex.alerts

import android.content.res.AssetManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.outageZone
import ua.olex.family.ChoicePage
import ua.olex.family.FamilyRow
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.Surfaces
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAP_WIDTH = 1000f

internal data class AirMap(val height: Float, val regions: List<MapRegion>)

internal data class MapRegion(val uid: String, val name: String, val rings: List<List<Offset>>) {
    fun contains(point: Offset): Boolean {
        var inside = false
        for (ring in rings) {
            var previous = ring.last()
            for (vertex in ring) {
                if ((vertex.y > point.y) != (previous.y > point.y) &&
                    point.x < (previous.x - vertex.x) * (point.y - vertex.y) /
                        (previous.y - vertex.y) + vertex.x
                ) {
                    inside = !inside
                }
                previous = vertex
            }
        }
        return inside
    }
}

internal fun AssetManager.readAirMap(): AirMap {
    val data = open("ukraine-oblasts.json").bufferedReader().use { JSONObject(it.readText()) }
    val regions = data.getJSONArray("regions")
    require(regions.length() == 27)
    val result = List(regions.length()) { index ->
        val entry = regions.getJSONArray(index)
        val outlines = entry.getJSONArray(2)
        MapRegion(entry.getString(0), entry.getString(1), List(outlines.length()) { outline ->
            val coordinates = outlines.getJSONArray(outline)
            List(coordinates.length() / 2) { vertex ->
                Offset(coordinates.getInt(vertex * 2).toFloat(), coordinates.getInt(vertex * 2 + 1).toFloat())
            }
        })
    }
    require(result.map(MapRegion::uid).toSet().size == 27)
    return AirMap(data.getInt("height").toFloat(), result)
}

@Composable
internal fun AirMapScreen(
    state: AirScreenState,
    onBack: (() -> Unit)?,
    bottomBar: @Composable () -> Unit = {},
    initialPicker: Boolean = false,
) {
    val assets = LocalContext.current.assets
    val map = remember(assets) { assets.readAirMap() }
    var selected by rememberSaveable { mutableStateOf(AlertPolling.KH_MELNYTSKA_UID) }
    var chooseRegion by rememberSaveable { mutableStateOf(initialPicker) }
    val selectedRegion = map.regions.first { it.uid == selected }
    if (chooseRegion) {
        ChoicePage("Choose region", map.regions.map(MapRegion::name),
            map.regions.indexOf(selectedRegion), onDismiss = { chooseRegion = false },
            onSelect = { selected = map.regions[it].uid })
        return
    }
    val statuses = map.regions.associate { it.uid to currentAirStatus(state, it.uid) }
    PageScaffold("Air alert map", onBack, bottomBar = bottomBar) {
        MapSurface(map, selected, statuses, onRegion = { selected = it })
        Text("Active, partial and unknown regions use distinct tones. Tap the map or choose a region.",
            Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        val status = statuses[selected]
        val report = when (status) {
            AirAlertState.ACTIVE -> "Air alert reported"
            AirAlertState.PARTIAL -> "Partial air alert reported"
            AirAlertState.NO_ALERT_REPORTED -> "No air alert reported"
            else -> "Current status unavailable"
        }
        FamilyRow(RowPlace.Alone, selectedRegion.name, report,
            danger = status == AirAlertState.ACTIVE || status == AirAlertState.PARTIAL)
        FamilyRow(RowPlace.Alone, "Choose region", selectedRegion.name, onClick = { chooseRegion = true })
        val checked = state.snapshot?.takeIf { status != null }?.checkedAt?.atZone(outageZone)?.format(mapTime)
        Text(if (checked == null) "alerts.in.ua" else "alerts.in.ua, checked $checked",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Map data © OpenStreetMap contributors, via geoBoundaries (ODbL).",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MapSurface(
    map: AirMap,
    selected: String,
    statuses: Map<String, AirAlertState?>,
    onRegion: (String) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val shapes = remember(map) {
        map.regions.associate { region ->
            region.uid to Path().apply {
                fillType = PathFillType.EvenOdd
                for (ring in region.rings) {
                    moveTo(ring.first().x, ring.first().y)
                    ring.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
            }
        }
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Surfaces.card) {
        Canvas(Modifier.padding(12.dp).fillMaxWidth().aspectRatio(MAP_WIDTH / map.height)
            .pointerInput(map) {
                detectTapGestures { position ->
                    val point = position * (MAP_WIDTH / size.width)
                    map.regions.firstOrNull { it.contains(point) }?.let { onRegion(it.uid) }
                }
            }) {
            scale(size.width / MAP_WIDTH, Offset.Zero) {
                for (region in map.regions) {
                    val fill = when (statuses[region.uid]) {
                        AirAlertState.ACTIVE -> palette.error
                        AirAlertState.PARTIAL -> palette.tertiary
                        AirAlertState.NO_ALERT_REPORTED -> palette.secondaryContainer
                        else -> palette.surfaceContainerHigh
                    }
                    drawPath(shapes.getValue(region.uid), fill)
                    drawPath(shapes.getValue(region.uid), palette.outlineVariant, style = Stroke(2f))
                }
                drawPath(shapes.getValue(selected), palette.primary, style = Stroke(6f))
            }
        }
    }
}

private val mapTime = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
