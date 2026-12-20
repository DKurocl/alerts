package ua.olex.alerts

import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AirAlertState

/** Treat a partial alert as local when the feed has no district data. */
internal fun AirSnapshot.home(raion: String, nearbyFull: Boolean = false): AirAlertState {
    val oblast = states[HOME_OBLAST] ?: AirAlertState.UNKNOWN
    if (oblast == AirAlertState.UNKNOWN) {
        return if (raionActive("$HOME_OBLAST/$raion") == true) AirAlertState.ACTIVE else oblast
    }
    val mine = raionActive("$HOME_OBLAST/$raion") ?: return if (oblast == AirAlertState.PARTIAL) AirAlertState.ACTIVE else oblast
    return when {
        mine || oblast == AirAlertState.ACTIVE -> AirAlertState.ACTIVE
        oblast == AirAlertState.PARTIAL -> if (nearbyFull) AirAlertState.ACTIVE else AirAlertState.PARTIAL
        else -> oblast
    }
}

internal fun AirSnapshot.homeRaions(): List<String> =
    activeRaions.orEmpty().keys.filter { it.startsWith("$HOME_OBLAST/") }.map { it.removePrefix("$HOME_OBLAST/") }.sorted()

internal fun String.raionShort(): String = ua.olex.alerts.model.Translit.latin(removeSuffix(" район"))

internal val AppState.home: AirAlertState?
    get() = air?.home(schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION, schedule.settings?.nearbyFull == true)

internal fun AppState.homeLook(): AlertLook? {
    val air = air ?: return null
    val raion = schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION
    if (air.hasUnspecifiedRaion(HOME_OBLAST)) {
        return AlertLook("Alert in the oblast", "District unknown", ua.olex.family.Glyph.WARNING)
    }
    return when (val state = air.home(raion, schedule.settings?.nearbyFull == true)) {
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

internal fun homeHeadline(air: AirSnapshot, raion: String): String {
    return if (air.isYellowAtHome(raion)) "Air alert · Yellow level" else "Air alert"
}

internal fun AirSnapshot.isYellowAtHome(raion: String) =
    levelOf("$HOME_OBLAST/$raion") == ua.olex.alerts.model.AirAlertLevel.YELLOW

internal val SourceStatus.civilReadFailed: Boolean
    get() = this == SourceStatus.UNAVAILABLE || this == SourceStatus.UNAUTHORIZED || this == SourceStatus.RATE_LIMITED

internal val AppState.hasCachedAir: Boolean
    get() = air?.requiresCacheLabel(schedule.now, schedule.settings?.mode, airStatus.civilReadFailed) == true

internal fun AppState.raionSince(): java.time.Instant? =
    air?.activeRaions?.get("$HOME_OBLAST/${schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION}")

/** Local yellow keeps the warning symbol. Nearby warnings use the radar symbol. */
@androidx.compose.runtime.Composable
internal fun AppState.homeTone(state: AirAlertState?): ua.olex.family.StatusColors? = when {
    hasCachedAir || state == null || state == AirAlertState.UNKNOWN -> null
    state == AirAlertState.ACTIVE && air?.isYellowAtHome(schedule.settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION) == true ->
        ua.olex.family.Status.warn()
    state == AirAlertState.ACTIVE -> ua.olex.family.Status.bad()
    state == AirAlertState.PARTIAL -> ua.olex.family.Status.warn()
    else -> ua.olex.family.Status.good()
}
