package ua.olex.alerts

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import ua.olex.family.rowFeedback
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import ua.olex.family.RowPlace
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.MapOutline
import ua.olex.alerts.model.UkraineMap
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import java.time.Duration
import java.time.Instant

internal fun regionName(id: String): String? = oblastNames[id]?.let {
    if (id in setOf("29", "30", "31")) it else "$it oblast"
}

/** The dot that keys a row to the map: the area's fill inside its edge, so a light amber still shows on a light card. */
@Composable
internal fun LevelDot(fill: Color, edge: Color, level: ua.olex.alerts.model.AirAlertLevel? = null) {
    Box(Modifier.size(24.dp).semantics { if (level != null) stateDescription = levelWord(level) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(fill).border(1.dp, edge, CircleShape))
    }
}

/** An oblast under alert as a row says it: its name, how much of it and for how long. [key] is the area whose colour the dot takes. */
internal class OblastLine(val title: String, val summary: String, val key: String)

/** "Kehychivska hromada" from the name alerts.in.ua lists. */
internal fun hromadaName(name: String): String = ua.olex.alerts.model.Translit.latin(name) + " hromada"

/** Diagonal lines over [path], for an alert that is not an air raid (shelling, street fighting): never colour alone. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.hatch(path: Path, colour: Color, step: Float, width: Float) {
    val b = path.getBounds()
    clipPath(path) {
        var x = b.left - b.height
        while (x < b.right) { drawLine(colour, Offset(x, b.bottom), Offset(x + b.height, b.top), width); x += step }
    }
}

/** What a tap on the map selects: a raion ("<uid>/<name>") or an oblast without raions ("<uid>"). */

internal fun AirSnapshot.stateOf(key: String): AirAlertState {
    val uid = key.substringBefore('/')
    val oblast = states[uid] ?: AirAlertState.UNKNOWN
    // The feed calls an oblast ACTIVE only when all of it is under alert, so every raion of it is, whatever the raion list says.
    if ('/' !in key || oblast == AirAlertState.ACTIVE) return oblast
    return when (raionActive(key)) {
        true -> AirAlertState.ACTIVE
        false -> if (oblast == AirAlertState.UNKNOWN) oblast else AirAlertState.NO_ALERT_REPORTED
        null -> oblast
    }
}


/** Keep the level available to screen readers without repeating the colour in the row. */
internal fun levelWord(level: ua.olex.alerts.model.AirAlertLevel?): String = when (level) {
    ua.olex.alerts.model.AirAlertLevel.RED -> "Red level alert"
    ua.olex.alerts.model.AirAlertLevel.YELLOW -> "Yellow level alert"
    null -> "Alert"
}

/** "4 min ago": how old a report is, in a list row and in the card of a chosen target. */
internal fun shortAge(at: Instant, now: Instant): String = if (at > now) at.checkedAt(now) else Duration.between(at, now).words() + " ago"

/**
 * The owner's raion on top of the map, in the tone the Now card uses for the same state ([homeTone]): amber for yellow and for warnings
 * elsewhere in the oblast, green when calm, neutral when the reading is old or unknown. The symbol differs too, and the text.
 */
/** Both sizes of the home status use the same bounded press and action label. */
@Composable
internal fun Modifier.openHomeMap(onMap: () -> Unit): Modifier {
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return rowFeedback(press).clickable(interactionSource = press, indication = null,
        onClickLabel = "Show home on the map", onClick = onMap)
}

@Composable
internal fun HomeStatus(title: String, summary: String, glyph: Glyph, paper: Color, ink: Color, mark: Color, onMap: (() -> Unit)? = null, level: ua.olex.alerts.model.AirAlertLevel? = null) {
    // The symbol, status and colours change in the same frame, including when live data expires.
    Surface(color = paper, shape = RoundedCornerShape(ua.olex.family.UiTokens.rowOuterCorner), modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        if (level != null) stateDescription = levelWord(level)
    }) {
        val click = if (onMap == null) Modifier else Modifier.openHomeMap(onMap)
        Row(click.heightIn(min = ua.olex.family.UiTokens.rowMinHeight).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ua.olex.family.Symbol(glyph, color = mark)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium), color = ink)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = ink)
            }
            if (onMap != null) ua.olex.family.Symbol(Glyph.CHEVRON_RIGHT, color = ink)
        }
    }
}

/** Keep the publication time and its source together. Only the name opens the provider. */
@Composable
internal fun ReportSourceLine(
    time: String, onOpenSource: (String) -> Unit, modifier: Modifier = Modifier, mapped: Long? = null,
) {
    val credit = androidx.compose.ui.text.buildAnnotatedString {
        if (mapped != null) append("$mapped on map · ")
        append("$time · ")
        appendNeptunLink(onOpenSource)
    }
    Text(credit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

internal fun androidx.compose.ui.text.AnnotatedString.Builder.appendNeptunLink(onOpenSource: (String) -> Unit) {
    val style = androidx.compose.ui.text.SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
    withLink(androidx.compose.ui.text.LinkAnnotation.Url(NEPTUN_URL, androidx.compose.ui.text.TextLinkStyles(style)) {
        onOpenSource(NEPTUN_URL)
    }) { append("Neptun") }
}

/** Visible credit required by https://neptun.in.ua/api-terms. The touch target is larger than the text. */
@Composable
internal fun NeptunCredit(onOpenSource: (String) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.clip(androidx.compose.foundation.shape.CircleShape)
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open NEPTUN") { onOpenSource(NEPTUN_URL) }
        .heightIn(min = 48.dp).widthIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Text("Neptun", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** Use the same text inset and row metrics as Home. Only expandable summaries react to taps. */
@Composable
internal fun ChosenCard(
    title: String, summary: String, details: String?, leading: @Composable () -> Unit, reserveTitleLine: Boolean = false,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val expanded = open && details != null
    val toggle: (() -> Unit)? = if (details != null) ({ open = !open }) else null
    Column(verticalArrangement = Arrangement.spacedBy(ua.olex.family.UiTokens.rowGap)) {
        FamilyRow(RowPlace(true, !expanded), title, summary, highlighted = true, leading = leading,
            // Reserve three lines so that a two-line title does not move the controls.
            modifier = Modifier.heightIn(min = if (reserveTitleLine) 90.dp else 72.dp).semantics(mergeDescendants = true) {
                if (details != null) stateDescription = if (expanded) "Expanded" else "Collapsed"
            },
            trailing = if (details == null) null else ({
                ua.olex.family.DisclosureArrow(expanded)
            }), onClick = toggle)
        ua.olex.family.FamilyDisclosure(expanded) {
            if (details != null) {
                Surface(color = ua.olex.family.Surfaces.card,
                    shape = RoundedCornerShape(ua.olex.family.UiTokens.innerCorner, ua.olex.family.UiTokens.innerCorner,
                        ua.olex.family.UiTokens.rowOuterCorner, ua.olex.family.UiTokens.rowOuterCorner)) {
                    Text(details, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MapButton(glyph: Glyph, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val haptics = ua.olex.family.rememberHaptics()
    androidx.compose.material3.FilledTonalIconButton(
        onClick = { haptics.tick(); onClick() },
        shapes = androidx.compose.material3.IconButtonDefaults.shapes(),
        colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = modifier.size(48.dp).semantics { contentDescription = description },
    ) { ua.olex.family.Symbol(glyph) }
}

@Composable
internal fun PlaceNamesToggle(enabled: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val haptics = ua.olex.family.rememberHaptics()
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.FilledTonalIconToggleButton(
        checked = enabled,
        onCheckedChange = { haptics.toggle(it); onChange(it) },
        modifier = modifier.size(48.dp).semantics { contentDescription = "Place names" },
        colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconToggleButtonColors(
            containerColor = cs.surface.copy(alpha = 0.96f), contentColor = cs.onSurface,
            checkedContainerColor = cs.primaryContainer, checkedContentColor = cs.onPrimaryContainer),
    ) { ua.olex.family.Symbol(Glyph.TEXT_FIELDS) }
}

internal const val ALERTS_IN_UA_MAP = "https://alerts.in.ua"
internal const val REGIONAL_MAP = "https://vadimklimenko.com/map/"

internal val AirSnapshot.mapAttribution: String?
    get() = if (provider == ua.olex.alerts.data.CivilProvider.ALERTS_IN_UA ||
        (provider == null && activeRaions == null)) ALERTS_IN_UA_MAP else null

internal val AirSnapshot.hasApiCredit: Boolean
    get() = provider == ua.olex.alerts.data.CivilProvider.BOTH || mapAttribution != null

internal val AirSnapshot.oblastsReportingAlerts: Set<String>
    get() = states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys +
        activeRaions.orEmpty().keys.map { it.substringBefore('/') }.filter { it in oblastNames }

/** A national all-clear requires a reading for every region. */
internal val AirSnapshot.hasFullCoverage: Boolean
    get() = oblastNames.keys.all { uid -> states.getOrDefault(uid, AirAlertState.UNKNOWN) != AirAlertState.UNKNOWN }

/** The picture for sharing: the map as it is now. */
/** [alertsInUa]: alerts.in.ua's list was read with the map, so its alerts may be on it and its volunteers are credited (their terms, 7.1). */
internal fun mapCard(map: UkraineMap, air: AirSnapshot, now: Instant, alertsInUa: Boolean = false, cached: Boolean = false): ShareCard.Map {
    val fills = buildList {
        fun shape(o: ua.olex.alerts.model.MapOutline, state: AirAlertState, raion: Boolean) =
            ShareCard.Map.Shape(o.xs, o.ys, state, raion, air.levelOf(o.key))
        map.oblasts.forEach { o -> add(shape(o, if (air.activeRaions == null || map.raions.none { it.uid == o.uid }) air.stateOf(o.key) else AirAlertState.NO_ALERT_REPORTED, false)) }
        if (air.activeRaions != null) map.raions.forEach { o -> add(shape(o, air.stateOf(o.key), true)) }
    }
    // Count the civil alert states represented in this reading.
    val under = air.oblastsReportingAlerts
    val checked = air.checkedAt.atZone(ua.olex.alerts.model.outageZone)
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))
    val count = under.size
    val provider = air.mapAttribution ?: ("Public regional feed" + if (alertsInUa || air.hasApiCredit) " and alerts.in.ua" else "")
    val isCached = cached || Duration.between(air.checkedAt, now) !in Duration.ofMinutes(-2)..Duration.ofMinutes(4)
    val age = if (isCached) "Cached" else "Checked"
    val summary = when {
        count == 0 && !air.hasFullCoverage -> "Incomplete alert data"
        count == 0 && isCached -> "No alerts at last check"
        count == 0 -> "No alerts reported"
        isCached -> "$count ${if (count == 1) "region" else "regions"} at last check"
        count == 1 -> "1 region under alert"
        else -> "$count regions under alert"
    }
    // A key for every colour the picture uses, so whoever gets it can read it without the app.
    val shown = fills.filter { it.state == AirAlertState.ACTIVE || it.state == AirAlertState.PARTIAL }
    val legend = buildList {
        val red = shown.filter { it.level != ua.olex.alerts.model.AirAlertLevel.YELLOW }
        if (red.isNotEmpty()) add(ShareCard.Map.Key(if (red.all { it.level == ua.olex.alerts.model.AirAlertLevel.RED }) "Red level" else "Red level or level unspecified", ua.olex.alerts.model.AirAlertLevel.RED))
        if (shown.any { it.level == ua.olex.alerts.model.AirAlertLevel.YELLOW }) add(ShareCard.Map.Key("Yellow level", ua.olex.alerts.model.AirAlertLevel.YELLOW))
        if (shown.any { it.state == AirAlertState.PARTIAL }) add(ShareCard.Map.Key("Part of an oblast", null, partial = true))
        if (fills.any { it.state == AirAlertState.NO_ALERT_REPORTED }) add(ShareCard.Map.Key("No alert reported", null, calm = true))
        if (fills.any { it.state == AirAlertState.UNKNOWN }) add(ShareCard.Map.Key("No data", null, unknown = true))
    }
    return ShareCard.Map("Air alerts in Ukraine", "$summary\n$age $checked (Kyiv time) · $provider",
        map.width, map.height, fills, legend)
}
