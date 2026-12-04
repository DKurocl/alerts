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

    fun parse(posts: List<TgPost>, gazetteer: Gazetteer): List<Threat> = latest(posts.mapNotNull { post -> read(post, gazetteer) })

    /**
     * One mark per target: the channel reports a group again as it moves ("на Житомирщину", then "повз Коростень"), and each post would
     * otherwise leave its own mark behind. An older line is dropped when a newer one of the same type names a place within [SAME_KM] of
     * where the older one ended.
     */
    internal fun latest(threats: List<Threat>): List<Threat> {
        val newestFirst = threats.sortedByDescending { it.at }
        val kept = ArrayList<Threat>()
        for (t in newestFirst) {
            val end = t.points.last().takeIf { it.lon != null && it.lat != null }
            val superseded = end != null && kept.any { k -> k.type == t.type && k.points.any { p ->
                p.lon != null && p.lat != null && Gazetteer.km(p.lon!!, p.lat!!, end.lon!!, end.lat!!) < SAME_KM } }
            if (!superseded) kept += t
        }
        return kept.sortedBy { it.at }
    }

    private const val SAME_KM = 35.0

    /** One post read on its own, before [latest] folds the repeats together. */
    internal fun read(post: TgPost, gazetteer: Gazetteer): Threat? = post.let { post ->
        val lower = post.text.lowercase()
        val type = typeOf(post.text, lower) ?: return@let null
        val tokens = post.text.split(Regex("[^\\p{L}'ʼ’-]+")).filter { it.isNotEmpty() }
        fun clean(raw: String) = raw.trim('.', ',', '!', '?', ';', ':', '(', ')', '"', '«', '»', '➡', '️')
        fun isOblast(word: String): Boolean {
            val w = word.lowercase()
            return OblastText.regionsIn("$word ").isNotEmpty() && (w.endsWith("щини") || w.endsWith("щині") || w.endsWith("щину") || w.endsWith("щиною") || w.endsWith("щина") || w.contains("ськ"))
        }
        // The oblasts the post names anywhere, first: they decide which of two places with one name it means.
        val oblasts = tokens.map(::clean).filter { it.length >= 3 && it[0].isUpperCase() && isOblast(it) }.flatMap { OblastText.regionsIn("$it ") }.toSet()
        val points = ArrayList<ThreatPoint>()
        var last: ua.olex.alerts.model.Place? = null
        tokens.forEachIndexed { i, raw ->
            val word = clean(raw)
            if (word.length < 3 || !word[0].isUpperCase() || word.lowercase() in skipWords) return@forEachIndexed
            val from = i > 0 && tokens[i - 1].lowercase() in fromWords
            if (isOblast(word)) points += ThreatPoint(word, null, null, OblastText.regionsIn("$word ").first(), from)
            else gazetteer.find(word, oblasts, last)?.let { last = it; points += ThreatPoint(it.name, it.lon, it.lat, null, from) }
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
