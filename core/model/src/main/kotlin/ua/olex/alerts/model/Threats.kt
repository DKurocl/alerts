package ua.olex.alerts.model

import java.time.Instant

enum class ThreatType(val label: String) { DRONE("Attack drone"), JET_DRONE("Jet drone"), MISSILE("Missile"), BOMB("Guided bomb"), AIRCRAFT("Aircraft"), RECON("Recon drone") }

/** A place a post names: a settlement with coordinates, or only an oblast ([uid]) when the post says "над Чернігівщиною". */
class ThreatPoint(val name: String, val lon: Double?, val lat: Double?, val uid: String?, val from: Boolean)

/** One line from the Air Force channel, read into a type and the places it names, in the order they were written. [text] is the post itself. */
class Threat(
    val id: String, val at: Instant, val type: ThreatType, val points: List<ThreatPoint>, val text: String,
    /** Where it is heading, in degrees clockwise from north, when the post says ("курс на захід" is 270); null when it does not. */
    val heading: Double? = null,
)

class Place(val name: String, val lon: Double, val lat: Double)

/**
 * Settlement names to coordinates, tolerant of Ukrainian grammar: a post says "на Решетилівку", the list says "Решетилівська". Names are
 * compared by their stems, and only as whole words that start with a capital.
 */
class Gazetteer(places: List<Place>) {
    private val byKey = HashMap<String, MutableList<Pair<String, Place>>>()

    init {
        for (p in places) {
            val root = root(p.name)
            if (root.length >= 3) byKey.getOrPut(root.take(3)) { mutableListOf() }.add(root to p)
        }
    }

    /** The place a word names, or null. Short names must match exactly, longer ones by a shared stem of at least five letters. */
    fun find(word: String): Place? {
        val stem = stem(word)
        if (stem.length < 4 && stem !in SHORT_OK || stem in STOP) return null
        var best: Place? = null; var bestScore = 0
        for ((root, place) in byKey[stem.take(3)].orEmpty()) {
            val common = stem.commonPrefixWith(root).length
            // The shorter stem must be contained whole (one letter may differ in long names): "Багачки" is not "Багачевська".
            val shorter = minOf(stem.length, root.length)
            val need = if (shorter >= 9) shorter - 1 else shorter
            if (common >= need && shorter >= 3 && common > bestScore) { best = place; bestScore = common }
        }
        return best
    }

    companion object {
        private val STOP = setOf("курс", "захід", "схід", "північ", "півден", "напрямк", "центр", "район", "обл", "україн", "росі", "півн", "півд",
            "велик", "нов", "стар", "мал", "верхн", "нижн", "красн", "біл", "остр", "острів")
        private val endings = listOf("ськ", "цьк", "зьк")
        /** Real towns with three-letter stems: Суми, Ромни... */
        private val SHORT_OK = setOf("сум", "ром", "бар", "ірп")

        private fun stem(word: String): String {
            var s = word.lowercase().replace('ʼ', '\'').replace('’', '\'').trim('.', ',', '!', '?', ';', ':', '(', ')', '"', '«', '»')
            for (round in 1..2) if (s.length > 3 && s.last() in "аеєиіїйоуьюя") s = s.dropLast(1)
            // Town names in -ів take -ов- in every other case: Чернігів, Черніговом, Харкові.
            return ov(s)
        }

        // Kyiv is Києва in every case but the plain one.
        private fun ov(s: String) = when { s.endsWith("ів") -> s.dropLast(2) + "ов"; s.endsWith("їв") -> s.dropLast(2) + "єв"; else -> s }

        /** The stem of a hromada or raion name: the adjective ("Решетилівська") reduced to its root. */
        private fun root(name: String): String {
            var s = name.lowercase().replace('ʼ', '\'').replace('’', '\'').substringBefore(' ')
            for (e in endings) { val i = s.lastIndexOf(e); if (i >= 3) return ov(s.substring(0, i)) }
            return stem(s)
        }
    }
}
