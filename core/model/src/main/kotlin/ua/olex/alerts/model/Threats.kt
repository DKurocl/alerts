package ua.olex.alerts.model

import java.time.Instant

/** [minutes] is how long a report stays on the map: a bomb falls within minutes, a drone flies for an hour. */
enum class ThreatType(val label: String, val minutes: Long) {
    DRONE("Attack drone", 60), JET_DRONE("Jet drone", 45), MISSILE("Missile", 30), BOMB("Guided bomb", 20), AIRCRAFT("Aircraft", 30), RECON("Recon drone", 45)
}

/**
 * A place a post names: a settlement with coordinates, or only an oblast ([uid]) when the post says "над Чернігівщиною".
 * [side] is the part of the oblast the post names ("на півночі Чернігівщини" is 0, the south is 180), null for the oblast as a whole.
 */
class ThreatPoint(val name: String, val lon: Double?, val lat: Double?, val uid: String?, val from: Boolean, val side: Double? = null)

/** One line from the Air Force channel, read into a type and the places it names, in the order they were written. [text] is the post itself. */
class Threat(
    val id: String, val at: Instant, val type: ThreatType, val points: List<ThreatPoint>, val text: String,
    /** Where it is heading, in degrees clockwise from north, when the post says ("курс на захід" is 270); null when it does not. */
    val heading: Double? = null,
)

/** A settlement, with the alerts.in.ua uid of the oblast it lies in when known. */
class Place(val name: String, val lon: Double, val lat: Double, val uid: String? = null)

/**
 * Settlement names to coordinates, tolerant of Ukrainian grammar: a post says "на Решетилівку", the list says "Решетилівська". Names are
 * compared by their stems, and only as whole words that start with a capital.
 */
class Gazetteer(places: List<Place>) {
    private val byKey = HashMap<String, MutableList<Pair<String, Place>>>()
    /** The middle of each oblast's settlements, to tell a near place from one at the other end of the country. */
    private val centres: Map<String, Pair<Double, Double>> = places.filter { it.uid != null }.groupBy { it.uid!! }
        .mapValues { (_, list) -> list.sumOf { it.lon } / list.size to list.sumOf { it.lat } / list.size }

    init {
        for (p in places) {
            val root = root(p.name)
            if (root.length >= 3) byKey.getOrPut(root.take(3)) { mutableListOf() }.add(root to p)
        }
    }

    /**
     * The place a word names, or null. Short names must match exactly, longer ones by a shared stem of at least five letters.
     *
     * Names repeat across the country (a Березанська hromada in Kyiv oblast and one in Mykolaiv oblast), so the post's own context
     * decides: a place in an oblast the post names ([oblasts]) wins, then the one nearest the place named before it ([near]). A place
     * that is in none of the named oblasts and far from all of them is a wrong reading, not a target, and is left out.
     */
    fun find(word: String, oblasts: Set<String> = emptySet(), near: Place? = null): Place? {
        val stem = stem(word)
        if (stem.length < 4 && stem !in SHORT_OK || stem in STOP) return null
        var matches = ArrayList<Place>(); var bestScore = 0
        for ((root, place) in byKey[stem.take(3)].orEmpty()) {
            val common = stem.commonPrefixWith(root).length
            // The shorter stem must be contained whole (one letter may differ in long names): "Багачки" is not "Багачевська".
            val shorter = minOf(stem.length, root.length)
            val need = if (shorter >= 9) shorter - 1 else shorter
            if (common >= need && shorter >= 3 && common >= bestScore) {
                if (common > bestScore) { matches = ArrayList(); bestScore = common }
                matches += place
            }
        }
        if (matches.isEmpty()) return null
        val named = oblasts.mapNotNull { centres[it] }
        val pick = matches.firstOrNull { it.uid != null && it.uid in oblasts }
            ?: near?.let { n -> matches.minBy { km(it.lon, it.lat, n.lon, n.lat) } }
            ?: named.takeIf { it.isNotEmpty() }?.let { c -> matches.minBy { p -> c.minOf { km(p.lon, p.lat, it.first, it.second) } } }
            ?: matches.first()
        if (named.isNotEmpty() && pick.uid !in oblasts && named.minOf { km(pick.lon, pick.lat, it.first, it.second) } > FAR_KM) return null
        return pick
    }

    companion object {
        /** Further than this from the middle of every oblast a post names, a place is not what the post meant. */
        const val FAR_KM = 220.0

        /** Distance on the ground, close enough for a country the size of Ukraine. */
        fun km(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
            val x = Math.toRadians(lon2 - lon1) * Math.cos(Math.toRadians((lat1 + lat2) / 2)); val y = Math.toRadians(lat2 - lat1)
            return 6371.0 * Math.sqrt(x * x + y * y)
        }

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
