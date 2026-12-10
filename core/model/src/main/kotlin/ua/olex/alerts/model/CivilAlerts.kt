package ua.olex.alerts.model

import java.time.Instant

/** What an alert is for, as alerts.in.ua names it. Only [AIR] sends people to shelter from the sky; the others are local dangers on the ground. */
enum class AlertKind(val api: String, val label: String) {
    AIR("air_raid", "Air raid"),
    SHELLING("artillery_shelling", "Shelling"),
    STREET_FIGHTING("urban_fights", "Street fighting"),
    CHEMICAL("chemical", "Chemical danger"),
    NUCLEAR("nuclear", "Radiation danger");

    companion object { fun of(api: String): AlertKind? = entries.firstOrNull { it.api == api } }
}

/**
 * Why an air alert is on, as alerts.in.ua lists the threats behind it. [targets] are the kinds of reported targets this cause can explain,
 * so a drone mark in an oblast whose alert is for drones is confirmed by two independent sources.
 */
enum class AlertCause(val api: String, val label: String, val targets: Set<ThreatType>) {
    DRONES("drones", "Attack drones", setOf(ThreatType.DRONE, ThreatType.JET_DRONE, ThreatType.RECON)),
    BALLISTIC("ballistic_missiles", "Ballistic missiles", setOf(ThreatType.BALLISTIC)),
    CRUISE("cruise_missiles", "Cruise missiles", setOf(ThreatType.MISSILE)),
    MISSILES("unspecified_missiles", "Missiles", setOf(ThreatType.MISSILE, ThreatType.BALLISTIC)),
    BOMBS("guided_aerial_bombs", "Guided bombs", setOf(ThreatType.BOMB)),
    TACTICAL_AVIATION("tactic_aircraft_activity", "Tactical aviation", setOf(ThreatType.AIRCRAFT, ThreatType.BOMB, ThreatType.MISSILE)),
    STRATEGIC_AVIATION("strategic_aircraft_activity", "Strategic aviation", setOf(ThreatType.MISSILE)),
    MIG31K("mig31k_departure", "MiG-31K airborne", setOf(ThreatType.BALLISTIC)),
    AIR_DEFENSE("air_defense", "Air defence at work", emptySet()),
    UNKNOWN("unknown", "Unspecified threat", emptySet());

    companion object { fun of(api: String): AlertCause = entries.firstOrNull { it.api == api } ?: UNKNOWN }
}

/** The level of a location in alerts.in.ua's list: an oblast (or Kyiv, Sevastopol), a raion or a hromada. */
enum class LocationKind { OBLAST, RAION, HROMADA }

/**
 * One alerts.in.ua location uid. [raion] is the raion's name as the map writes it ("Хмельницький район"), null for an oblast;
 * [lon] and [lat] are a hromada's centre when it is known.
 */
class AlertLocation(val uid: String, val kind: LocationKind, val oblastUid: String, val raion: String?, val name: String, val lon: Double?, val lat: Double?) {
    /** The map key of the area this location lies in: "<oblast uid>/<raion>" for a raion or hromada, the oblast uid for an oblast. */
    val mapKey: String get() = if (raion == null) oblastUid else "$oblastUid/$raion"
}

/** Every alerts.in.ua location uid (see scripts/make_regions.py), so an alert on a hromada lands on the right raion of the map. */
class AlertLocations(list: List<AlertLocation>) {
    private val byUid = list.associateBy { it.uid }
    operator fun get(uid: String): AlertLocation? = byUid[uid]
    val size: Int get() = byUid.size

    companion object {
        fun parse(text: String): AlertLocations = AlertLocations(text.lineSequence().filter { it.isNotBlank() }.map { line ->
            val f = line.split('|')
            require(f.size >= 7) { "Bad location line" }
            val kind = when (f[1]) { "O" -> LocationKind.OBLAST; "R" -> LocationKind.RAION; "H" -> LocationKind.HROMADA; else -> error("Bad location kind") }
            AlertLocation(f[0], kind, f[2], f[3].ifEmpty { null }, f[4], f[5].toDoubleOrNull(), f[6].toDoubleOrNull())
        }.toList())
    }
}

/** A threat behind an alert and since when alerts.in.ua lists it. */
data class CauseSince(val cause: AlertCause, val since: Instant)

/** One active alert from alerts.in.ua: what it is for, where, since when, how loud, and the threats behind it. */
data class CivilAlert(
    val id: String, val kind: AlertKind, val locationUid: String, val locationKind: LocationKind?, val oblastUid: String?,
    val startedAt: Instant, val level: AirAlertLevel?, val causes: List<CauseSince>, val notes: String?,
)

/** A hromada under alert, placed: its raion's map key, its name and centre (when known), what the alert is for and since when. */
data class HromadaAlert(
    val uid: String, val raionKey: String, val name: String, val lon: Double?, val lat: Double?,
    val kinds: Set<AlertKind>, val level: AirAlertLevel?, val since: Instant,
)

/**
 * What alerts.in.ua adds to the public map: alerts on single hromadas, alerts that are not air raids, and the threats behind each.
 * Keys are the map's: an oblast uid or "<oblast uid>/<raion>".
 */
data class AlertDetail(
    val checkedAt: Instant,
    /** Alerts on single hromadas, placed on the map. */
    val hromadas: List<HromadaAlert>,
    /** Alerts that are not air raids, on whole oblasts or raions: shelling near the front, street fighting. */
    val groundKinds: Map<String, Set<AlertKind>>,
    /** The threats behind the air alerts, by oblast uid: every cause any air alert in that oblast lists. */
    val causes: Map<String, Set<AlertCause>>,
    /** The same by raion key, for a raion's own card. */
    val raionCauses: Map<String, Set<AlertCause>>,
) {
    /** The causes of the air alerts that cover [key] (a raion key or an oblast uid): the raion's own, else its oblast's. */
    fun causesOf(key: String): Set<AlertCause> = raionCauses[key] ?: causes[key.substringBefore('/')].orEmpty()

    companion object {
        /** Places each alert on the map through [locations]; an alert on a uid the list does not know is left out, not guessed. */
        fun of(alerts: List<CivilAlert>, locations: AlertLocations, checkedAt: Instant): AlertDetail {
            val hromadas = LinkedHashMap<String, HromadaAlert>()
            val ground = HashMap<String, MutableSet<AlertKind>>()
            val causes = HashMap<String, MutableSet<AlertCause>>()
            val raionCauses = HashMap<String, MutableSet<AlertCause>>()
            for (a in alerts) {
                val place = locations[a.locationUid] ?: continue
                if (a.kind == AlertKind.AIR && a.causes.isNotEmpty()) {
                    causes.getOrPut(place.oblastUid) { mutableSetOf() } += a.causes.map { it.cause }
                    if (place.raion != null) raionCauses.getOrPut(place.mapKey) { mutableSetOf() } += a.causes.map { it.cause }
                }
                when (place.kind) {
                    LocationKind.HROMADA -> {
                        val known = hromadas[place.uid]
                        hromadas[place.uid] = HromadaAlert(place.uid, place.mapKey, place.name, place.lon, place.lat,
                            (known?.kinds.orEmpty() + a.kind), louder(known?.level, a.level), minOf(known?.since ?: a.startedAt, a.startedAt))
                    }
                    else -> if (a.kind != AlertKind.AIR) ground.getOrPut(place.mapKey) { mutableSetOf() } += a.kind
                }
            }
            return AlertDetail(checkedAt, hromadas.values.toList(), ground, causes, raionCauses)
        }

        private fun louder(a: AirAlertLevel?, b: AirAlertLevel?): AirAlertLevel? = if (a == AirAlertLevel.RED || b == AirAlertLevel.RED) AirAlertLevel.RED else a ?: b
    }
}
