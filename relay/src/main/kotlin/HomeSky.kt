package ua.olex.alerts.relay

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.MonitorChannel
import ua.olex.alerts.sources.SourceKind
import ua.olex.alerts.sources.TgPost
import java.time.Duration
import java.time.Instant

/**
 * "No targets seen near home": a home channel (a regional channel watching the home oblast, Khmelnytskyi LIVE) wrote that the sky over
 * the oblast is clear or that no drones are seen ([Level.CLEAR]), or only that a follow-up check is going on ([Level.CHECK], a weaker
 * sign), and nothing has threatened home since. It ends with a newer post about a threat on that channel, a target the relay places near
 * home, or after [MAX_AGE]. The phone shows it only while the home alert lasts and only when it began during that alert, so it never
 * stands in for the all-clear.
 *
 * Patterns checked against 2,879 posts of the channel from 2026-09-14 to 2026-12-21 with the district's official alerts: of 62 clear
 * posts during an alert, 44 were followed by the all-clear with no new threat (median 13 minutes, 75% within 21), and 18 (29%) by a new
 * threat, after 13 minutes on average and at most 52.
 */
internal class HomeSky(private val homeOblast: String = "3", private val home: Pair<Double, Double> = 49.4229 to 26.9871) {
    enum class Level { CLEAR, CHECK }

    private var since: Instant? = null
    private var level: Level? = null
    private var source: String? = null
    private var threatAt: Instant = Instant.EPOCH

    fun watches(channel: MonitorChannel) = channel.kind == SourceKind.REGIONAL && homeOblast in channel.oblasts

    /** The new posts of a channel. */
    fun posts(channel: MonitorChannel, posts: List<TgPost>) {
        if (!watches(channel)) return
        for (post in posts.sortedBy { it.at }) {
            val kind = classify(post.text) ?: continue
            if (kind == Kind.THREAT) { if (post.at > threatAt) threatAt = post.at; continue }
            val next = if (kind == Kind.CLEAR) Level.CLEAR else Level.CHECK
            val current = since
            // A follow-up check after a clear sky keeps the clear sky and its time; a clear sky after a check raises the level.
            if (current == null || threatAt >= current || (next == Level.CLEAR && level == Level.CHECK)) {
                if (post.at > (current?.takeIf { threatAt < it } ?: Instant.EPOCH)) { since = post.at; level = next; source = channel.name }
            }
        }
    }

    /** Since when, how sure and from which channel; null when no such post stands. */
    fun state(now: Instant, targets: List<FusedTarget>): Triple<Instant, Level, String>? {
        val at = since ?: return null
        val lvl = level ?: return null
        if (threatAt >= at || Duration.between(at, now) > MAX_AGE || at > now.plusSeconds(120)) return null
        val near = targets.any { t -> !t.region && t.updated > at && Gazetteer.km(t.lon, t.lat, home.second, home.first) <= NEAR_KM }
        return if (near) null else Triple(at, lvl, source ?: "")
    }

    enum class Kind { CLEAR, CHECK, THREAT }

    companion object {
        val MAX_AGE: Duration = Duration.ofHours(3)
        const val NEAR_KM = 60.0

        private val flags = setOf(RegexOption.IGNORE_CASE)
        private val clear = Regex("небо(?:\\s+над\\s+хмельниччиною)?\\s+чисте|на\\s+хмельниччині\\s+небо\\s+чисте|бпла\\s+не\\s+фіксу", flags)
        private val check = Regex("^\\W*(?:наразі\\s+)?триває\\s+дорозвідка\\W*(?:моніторингові\\s+групи)?\\W*$", flags)
        private val threat = Regex("шахед|бпла|дрон|ракет|балістик|(?<!\\p{L})каб(?!\\p{L})|загроза\\s+застосування|повітряна\\s+тривога", flags)
        private val notThreat = Regex(
            "не\\s+фіксу|немає\\s+бпла|небо.*чисте|дорозвідк|наслідк|пошкоджен|збит|мапа\\s+руху|перелетів\\s+на\\s+(тернопіл|рівнен|львів|житомир|вінни|чернів)",
            flags,
        )

        fun classify(text: String): Kind? = when {
            clear.containsMatchIn(text) -> Kind.CLEAR
            check.containsMatchIn(text.trim()) -> Kind.CHECK
            threat.containsMatchIn(text) && !notThreat.containsMatchIn(text) -> Kind.THREAT
            else -> null
        }
    }
}
