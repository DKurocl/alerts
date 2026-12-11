package ua.olex.alerts

import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.model.AirAlertState

/**
 * The state that matters here: ACTIVE when the owner's raion (or the whole oblast) is under alert, PARTIAL when only other raions of
 * the oblast are, calm otherwise. A reading without raion detail falls back to the oblast state, and a partial oblast then counts as
 * ACTIVE, because it cannot be ruled out that it is the owner's raion.
 */
internal fun AirSnapshot.home(raion: String, nearbyFull: Boolean = false): AirAlertState {
    val oblast = states[HOME_OBLAST] ?: return AirAlertState.UNKNOWN
    if (oblast == AirAlertState.UNKNOWN) return oblast
    val mine = raionActive("$HOME_OBLAST/$raion") ?: return if (oblast == AirAlertState.PARTIAL) AirAlertState.ACTIVE else oblast
    return when {
        mine || oblast == AirAlertState.ACTIVE -> AirAlertState.ACTIVE
        oblast == AirAlertState.PARTIAL -> if (nearbyFull) AirAlertState.ACTIVE else AirAlertState.PARTIAL
        else -> oblast
    }
}

/** The raions of the home oblast that are under alert, by name ("Шепетівський район"), in the feed's order. */
internal fun AirSnapshot.homeRaions(): List<String> =
    activeRaions.orEmpty().keys.filter { it.startsWith("$HOME_OBLAST/") }.map { it.removePrefix("$HOME_OBLAST/") }.sorted()

/** "Shepetivskyi raion" style short name for words: the feed's name without the word raion. */
internal fun String.raionShort(): String = ua.olex.alerts.model.Translit.latin(removeSuffix(" район"))

internal val AppState.home: AirAlertState?
    get() = air?.home(schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION, schedule.settings?.nearbyFull == true)

/** The home status in words, aware of the owner's raion; null before any reading. */
internal fun AppState.homeLook(): AlertLook? {
    val air = air ?: return null
    val raion = schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    return when (val state = air.home(raion, schedule.settings?.nearbyFull == true)) {
        // A yellow level here says so on the row itself: the owner saw the row red while the map coloured the raion amber.
        AirAlertState.ACTIVE -> AlertLook(homeHeadline(air, raion), when {
            air.states[HOME_OBLAST] == AirAlertState.ACTIVE -> "In the whole oblast"
            air.activeRaions == null -> "Some districts of the oblast"
            air.raionActive("$HOME_OBLAST/$raion") == false -> "In ${air.homeRaions().joinToString(", ") { it.raionShort() }}"
            else -> "In your raion, ${raion.raionShort()}"
        }, ua.olex.family.Glyph.WARNING)
        AirAlertState.PARTIAL -> AlertLook("Alert nearby", "In ${air.homeRaions().joinToString(", ") { it.raionShort() }}. Not in your raion",
            ua.olex.family.Glyph.RADAR)
        else -> look(state)
    }
}

/** "Air alert", or "Air alert · Yellow level" when the feed gives the owner's raion (or the oblast) the yellow level. */
internal fun homeHeadline(air: AirSnapshot, raion: String): String {
    val level = air.levelOf("$HOME_OBLAST/$raion") ?: air.levelOf(HOME_OBLAST)
    return if (level == ua.olex.alerts.model.AirAlertLevel.YELLOW) "Air alert · Yellow level" else "Air alert"
}

/** When the owner's raion went under alert, if the feed said so. */
internal fun AppState.raionSince(): java.time.Instant? =
    air?.activeRaions?.get("$HOME_OBLAST/${schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION}")

/**
 * The home status tone, the same on Now and Map: red only while the alert is the owner's, amber while it is elsewhere in the oblast, green
 * when calm; null (the neutral tone) when the reading is old or unknown. The family's fixed tones, not the wallpaper's: the dynamic third
 * tone came out the same pink as the alert (OKLab difference 2.3), and a wallpaper may hand it any hue. Amber is "partial" in the family.
 */
@androidx.compose.runtime.Composable
internal fun homeTone(state: AirAlertState?, stale: Boolean): ua.olex.family.StatusColors? = when {
    stale || state == null || state == AirAlertState.UNKNOWN -> null
    state == AirAlertState.ACTIVE -> ua.olex.family.Status.bad()
    state == AirAlertState.PARTIAL -> ua.olex.family.Status.warn()
    else -> ua.olex.family.Status.good()
}

/** The grid as it matters here, from Ukrenergo's latest posts; CALM when there is nothing to say. */
internal fun AppState.grid(): ua.olex.alerts.model.GridStatus {
    val today = schedule.now.atZone(ua.olex.alerts.model.outageZone).toLocalDate()
    return ua.olex.alerts.model.GridAssessment.assess(gridEvents, schedule.now, today, HOME_OBLAST) { oblastNames[it] ?: it }
}
