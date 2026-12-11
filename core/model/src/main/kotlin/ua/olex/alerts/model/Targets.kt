package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

/** Whether the alert map has the place of a report under an air alert now. */
enum class Cover { ALERT, CLEAR, UNKNOWN }

/**
 * How far a mark can be trusted. [CONFIRMED]: the area is under an air alert and alerts.in.ua lists a threat of this kind behind it, two
 * independent sources. [LIKELY]: the area is under an air alert, nothing says what for. [UNVERIFIED]: a fresh report the alert map does not
 * back yet (or cannot, without alert data); drawn faint, and gone within minutes unless an alert comes.
 */
enum class Confidence { CONFIRMED, LIKELY, UNVERIFIED }

/** One target the map draws: where the post puts it, where it heads, how old the report is, how sure we are and how far it may be by now. */
class TargetMark(
    val threat: Threat,
    val at: ThreatPoint,
    /** True when the post named only where it heads: the mark is drawn short of that place, pointing at it. */
    val approaching: Boolean,
    val destination: ThreatPoint?,
    val origin: ThreatPoint?,
    val age: Duration,
    val confidence: Confidence,
    /** The causes alerts.in.ua lists for the alert over the mark, when it has any. */
    val causes: Set<AlertCause>,
    /** How far it can have moved since the report, for the circle around a moving mark; 0 for what does not travel. */
    val radiusKm: Double,
    /** 1 for a fresh report, down to 0.45 at the end of its life. */
    val fade: Float,
)

/**
 * Which reports of the Air Force channel the map shows, and how. A report stays only while it can still say where a target is:
 * - never longer than its kind lives ([ThreatType.minutes]);
 * - never after a stand-down of its kind for its oblast;
 * - never once the alert over its place has ended: a target over a calm oblast is a stale report, not a target.
 *   A report the alert map does not back is kept for [GRACE] only, because a fresh report can come a moment before the alert does.
 */
object TargetRules {
    val GRACE: Duration = Duration.ofMinutes(3)
    /** Without any alert data the map cannot check a report, so it keeps it only briefly. */
    private val UNCHECKED: Duration = Duration.ofMinutes(10)
    private const val MAX_RADIUS_KM = 120.0

    fun marks(
        threats: List<Threat>, now: Instant, standDowns: List<StandDown>,
        cover: (ThreatPoint) -> Cover,
        /** The causes of the air alerts in an oblast (by uid), or null when alerts.in.ua has not been read. */
        causes: (String) -> Set<AlertCause>?,
    ): List<TargetMark> = threats.mapNotNull { t ->
        val at = t.position() ?: return@mapNotNull null
        val age = Duration.between(t.at, now)
        val life = Duration.ofMinutes(t.type.minutes)
        if (age < Duration.ofMinutes(-2) || age > life) return@mapNotNull null
        val oblast = at.oblast ?: at.uid
        if (standDowns.any { s -> s.at > t.at && t.type in s.types && (s.oblasts.isEmpty() || oblast == null || oblast in s.oblasts) }) return@mapNotNull null
        val destination = t.destination()
        val origin = t.origin()
        // A target heading into an oblast that is already under alert, or still in one that is, is backed by the alert map.
        val covers = listOfNotNull(at, destination).map(cover)
        val state = when {
            Cover.ALERT in covers -> Cover.ALERT
            covers.all { it == Cover.UNKNOWN } -> Cover.UNKNOWN
            else -> Cover.CLEAR
        }
        val listed = oblast?.let(causes)
        val fused = t.relay?.confidence
        val confidence = when (state) {
            // The monitoring feed's own measure under an alert: the Air Force or several channels, one good channel, a hint.
            Cover.ALERT -> fused ?: if (listed != null && listed.any { t.type in it.targets }) Confidence.CONFIRMED else Confidence.LIKELY
            Cover.CLEAR -> if (age <= GRACE) Confidence.UNVERIFIED else return@mapNotNull null
            Cover.UNKNOWN -> if (age <= UNCHECKED) Confidence.UNVERIFIED else return@mapNotNull null
        }
        val hours = age.toMillis().coerceAtLeast(0) / 3_600_000.0
        val fraction = (age.toMillis().coerceAtLeast(0).toFloat() / life.toMillis()).coerceIn(0f, 1f)
        TargetMark(t, at, t.approaching(), destination, origin, age, confidence, listed.orEmpty(),
            (t.type.kmh * hours).coerceAtMost(MAX_RADIUS_KM), 1f - 0.55f * fraction)
    }
}
