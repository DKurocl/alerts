package ua.olex.alerts.sources

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType

/**
 * Reads the Air Force's channel into threats. The posts are short lines such as "Реактивний БпЛА з Чернігівщини на Київщину у напрямку
 * Броварів": a type (an emoji and a word), the places they name, and a direction. It reads only what is written; a place the list does not know
 * is left out, and a post with no known place or oblast is not drawn. This is a reading of text, not a feed of positions.
 */
object ThreatParser {
    private val fromWords = setOf("з", "із", "від")
    private val skipWords = setOf("бпла", "бандероль", "ракета", "ракети", "україна", "росія", "рф")

    fun parse(posts: List<TgPost>, gazetteer: Gazetteer): List<Threat> = posts.mapNotNull { post ->
        val lower = post.text.lowercase()
        val type = typeOf(post.text, lower) ?: return@mapNotNull null
        val tokens = post.text.split(Regex("[^\\p{L}'ʼ’-]+")).filter { it.isNotEmpty() }
        val points = ArrayList<ThreatPoint>()
        tokens.forEachIndexed { i, raw ->
            val word = raw.trim('.', ',', '!', '?', ';', ':', '(', ')', '"', '«', '»', '➡', '️')
            if (word.length < 3 || !word[0].isUpperCase() || i == 0 && word.lowercase() in skipWords || word.lowercase() in skipWords) return@forEachIndexed
            val from = i > 0 && tokens[i - 1].lowercase() in fromWords
            val regions = OblastText.regionsIn(word + " ")
            if (regions.isNotEmpty() && (word.lowercase().endsWith("щини") || word.lowercase().endsWith("щині") || word.lowercase().endsWith("щину") || word.lowercase().endsWith("щиною") || word.lowercase().endsWith("щина") || word.lowercase().contains("ськ"))) {
                points += ThreatPoint(word, null, null, regions.first(), from)
            } else gazetteer.find(word)?.let { points += ThreatPoint(it.name, it.lon, it.lat, null, from) }
        }
        if (points.isEmpty()) null else Threat(post.id, post.at, type, points.distinctBy { it.name }, post.text.lineSequence().first().trim(), headingOf(lower))
    }

    /** "західним курсом", "курс на південь", "з півночі" (coming from the north, so heading south). Null when no direction is given. */
    private val directions = listOf(
        "північно-східн" to 45.0, "північно-західн" to 315.0, "південно-східн" to 135.0, "південно-західн" to 225.0,
        "північн" to 0.0, "східн" to 90.0, "південн" to 180.0, "західн" to 270.0,
    )
    private val nouns = listOf("північний схід" to 45.0, "північний захід" to 315.0, "південний схід" to 135.0, "південний захід" to 225.0, "північ" to 0.0, "схід" to 90.0, "південь" to 180.0, "захід" to 270.0)

    internal fun headingOf(lower: String): Double? {
        directions.firstOrNull { (stem, _) -> Regex("${stem}\\w*\\s+курс").containsMatchIn(lower) }?.let { return it.second }
        nouns.firstOrNull { (noun, _) -> Regex("курс\\s+на\\s+$noun").containsMatchIn(lower) }?.let { return it.second }
        val from = mapOf("півночі" to 180.0, "сходу" to 270.0, "півдня" to 0.0, "заходу" to 90.0)
        Regex("(?:з|зі|із)\\s+(півночі|сходу|півдня|заходу)").find(lower)?.let { return from.getValue(it.groupValues[1]) }
        return null
    }

    private fun typeOf(text: String, lower: String): ThreatType? = when {
        "🚀" in text || Regex("ракет|бандероль|калібр|х-\\d|іскандер|кинджал|циркон").containsMatchIn(lower) -> ThreatType.MISSILE
        "каб" in lower.split(Regex("[\\s,.]+")) || "керован" in lower && "бомб" in lower -> ThreatType.BOMB
        "🏍" in text || "реактивн" in lower -> ThreatType.JET_DRONE
        "розвідувальн" in lower -> ThreatType.RECON
        "✈" in text || Regex("літак|ту-\\d|міг-\\d|су-\\d").containsMatchIn(lower) -> ThreatType.AIRCRAFT
        "🛵" in text || "бпла" in lower || "шахед" in lower -> ThreatType.DRONE
        else -> null
    }
}
