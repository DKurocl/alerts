package ua.olex.alerts

import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.model.AirAlertState
import java.time.Instant

/** Only the local civil reading and the caller's clock affect these display decisions. */
internal fun AirSnapshot.requiresCacheLabel(now: Instant, mode: PollMode?, failed: Boolean): Boolean =
    failed || !isFresh(now, mode ?: PollMode.PUSH)

/** A local warning can cover less than a whole raion. An empty list, or rows from a
 * different oblast, cannot tell us which raion in this partial oblast is affected. */
internal fun AirSnapshot.hasUnspecifiedRaion(uid: String): Boolean {
    if (states[uid] != AirAlertState.PARTIAL) return false
    val prefix = "$uid/"
    return activeRaions.orEmpty().keys.none { it.startsWith(prefix) && it.length > prefix.length }
}

/** What a tap on the map selects: a raion ("<uid>/<name>") or an oblast without raions ("<uid>"). */
internal fun AirSnapshot.stateOf(key: String): AirAlertState {
    val uid = key.substringBefore('/')
    val oblast = states[uid] ?: AirAlertState.UNKNOWN
    // The feed calls an oblast ACTIVE only when all of it is under alert, so every raion of it is, whatever the raion list says.
    if ('/' !in key || oblast == AirAlertState.ACTIVE) return oblast
    return when (raionActive(key)) {
        true -> AirAlertState.ACTIVE
        false -> if (oblast == AirAlertState.UNKNOWN || hasUnspecifiedRaion(uid)) oblast else AirAlertState.NO_ALERT_REPORTED
        null -> oblast
    }
}

internal val AirSnapshot.oblastsReportingAlerts: Set<String>
    get() = states.filterValues { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }.keys +
        activeRaions.orEmpty().keys.map { it.substringBefore('/') }.filter { it in oblastNames }

/** A national all-clear requires a reading for every region. */
internal val AirSnapshot.hasFullCoverage: Boolean
    get() = oblastNames.keys.all { uid -> states.getOrDefault(uid, AirAlertState.UNKNOWN) != AirAlertState.UNKNOWN }
