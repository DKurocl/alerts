package ua.olex.alerts.model

import java.time.Instant

/**
 * [minutes] is the longest a report stays on the map without a newer one: after that its place says nothing (a drone at 170 km/h is
 * a hundred kilometres away in 40 minutes, a ballistic missile has landed in four). [kmh] is how fast it moves, for the circle of where it
 * can be by now; 0 for what does not travel across the map (a bomb falls near where it is launched, aviation circles an area).
 */
enum class ThreatType(val label: String, val minutes: Long, val kmh: Int) {
    DRONE("Attack drone", 40, 170), JET_DRONE("Jet drone", 15, 450), MISSILE("Cruise missile", 12, 750), BALLISTIC("Ballistic missile", 4, 0),
    BOMB("Guided bomb", 10, 0), AIRCRAFT("Aircraft", 20, 0), RECON("Recon drone", 40, 120),
    FPV("FPV drone", 40, 0), UNCLASSIFIED("Unidentified", 10, 0)
}

/** How a post names a place: where the target is ("в районі", "над", "повз"), where it heads ("на", "у напрямку", "курсом на"), or where it came from ("з"). */
enum class PointRole { AT, TO, FROM }

/**
 * A place a post names: a settlement with coordinates, or only an oblast ([uid]) when the post says "над Чернігівщиною".
 * [side] is the part of the oblast the post names ("на півночі Чернігівщини" is 0, the south is 180), null for the oblast as a whole.
 */
class ThreatPoint(
    val name: String, val lon: Double?, val lat: Double?, val uid: String?, val from: Boolean, val side: Double? = null,
    val role: PointRole = if (from) PointRole.FROM else PointRole.AT,
    /** The oblast a settlement lies in, when the place list says; [uid] stays null for a settlement so it is not mistaken for an oblast. */
    val oblast: String? = null,
)

/**
 * One line from the Air Force channel, read into a type and the places it names, in the order they were written. [text] is the post itself.
 * A target from the relay's monitoring feed has no post: [relay] holds what the channels said of it together.
 */
class Threat(
    val id: String, val at: Instant, val type: ThreatType, val points: List<ThreatPoint>, val text: String,
    /** Where it is heading, in degrees clockwise from north, when the post says ("курс на захід" is 270); null when it does not. */
    val heading: Double? = null,
    val relay: RelayReport? = null,
)

/**
 * What the relay knows of a target from the monitoring channels: how many fly together ([count], null when no channel said), which
 * channels reported it in their own words in the last quarter of an hour, how sure that makes it, when it was first reported, whether
 * the kind is only a guess, and where it was reported before ([trail], lon and lat, oldest first).
 */
class RelayReport(
    val count: Int?, val sources: List<String>, val confidence: Confidence, val official: Boolean,
    val firstSeen: Instant, val kindGuessed: Boolean, val trail: List<Pair<Double, Double>> = emptyList(),
    val advisory: Boolean = false,
    /** Where the relay estimates it is by now (lon, lat), from its last place, its way and its speed; null when its way is unknown. */
    val estimate: Pair<Double, Double>? = null,
    /** True for a target the relay followed across several sources (targets.json version 3), not a single publication. */
    val fused: Boolean = false,
    /** Where it heads (lon, lat) when a report named a place ahead of it. */
    val toward: Pair<Double, Double>? = null,
)

/**
 * A settlement, with the alerts.in.ua uid of the oblast it lies in when known. [town] is a town or village by its own name ("Шепетівка",
 * "Велика Олександрівка"); otherwise the name is a raion's or hromada's ("Шепетівська"), an adjective standing for its centre.
 */
class Place(val name: String, val lon: Double, val lat: Double, val uid: String? = null, val town: Boolean = false) {
    companion object {
        /** One line of assets/places.txt: "lon|lat|name|oblast uid", and "|T" for a town by its own name. */
        fun parse(line: String): Place {
            val f = line.split('|')
            return Place(f[2], f[0].toDouble(), f[1].toDouble(), f.getOrNull(3)?.ifEmpty { null }, f.getOrNull(4) == "T")
        }
    }
}

/**
 * Settlement names to coordinates, tolerant of Ukrainian grammar: a post says "на Решетилівку", the list says "Решетилівська" and
 * "Решетилівка". Names are compared by their stems, and only as whole words that start with a capital. A town by its own name beats the
 * hromada named after it, and two-word names ("Велику Олександрівку", "Кривого Рогу") are read as one, see [findPair].
 */
class Gazetteer(places: List<Place>) {
    private val byKey = HashMap<String, MutableList<Pair<String, Place>>>()
    /** Two-word town names by the stems of their words: "Кривий Ріг" is ("крив", "рог"). */
    private val pairs = ArrayList<Triple<String, String, Place>>()
    /** The middle of each oblast's settlements, to tell a near place from one at the other end of the country. */
    private val centres: Map<String, Pair<Double, Double>> = places.filter { it.uid != null }.groupBy { it.uid!! }
        .mapValues { (_, list) -> list.sumOf { it.lon } / list.size to list.sumOf { it.lat } / list.size }

    init {
        for (p in places) {
            val words = p.name.split(' ', '-').filter { it.isNotEmpty() }
            if (p.town && words.size == 2) { pairs += Triple(stem(words[0]), loose(stem(words[1])), p); continue }
            if (p.town && words.size > 2) continue
            val root = if (p.town) stem(p.name) else root(p.name)
            if (root.length >= 3) byKey.getOrPut(root.take(3)) { mutableListOf() }.add(root to p)
        }
    }

    /** The middle of an oblast's settlements as (lon, lat), for a report that names only the oblast. */
    fun centreOf(uid: String): Pair<Double, Double>? = centres[uid]

    /**
     * The place a word names, or null. Short names must match exactly, longer ones by a shared stem of at least five letters.
     *
     * Names repeat across the country (a Березанська hromada in Kyiv oblast and one in Mykolaiv oblast), so the post's own context
     * decides: a place in an oblast the post names ([oblasts]) wins, then the one nearest the place named before it ([near]). A place
     * that is in none of the named oblasts and far from all of them is a wrong reading, not a target, and is left out.
     */
    fun find(word: String, oblasts: Set<String> = emptySet(), near: Place? = null, strict: Boolean = false): Place? {
        val stem = stem(word)
        if (stem.length < 4 && stem !in SHORT_OK || stem in STOP) return null
        var matches = ArrayList<Place>(); var best = -1
        for ((root, place) in byKey[stem.take(3)].orEmpty()) {
            val common = stem.commonPrefixWith(root).length
            val shorter = minOf(stem.length, root.length)
            // A town's name only changes its ending ("Шепетівка", "Шепетівку", "Шепетівці"), so it may differ in one last letter and be
            // at most two longer or shorter: "Олександрію" is not "Олександрівка". A hromada's adjective is matched by its whole stem
            // (one letter may differ in long names): "Багачки" is not "Багачевська".
            // A town that differs in its last letter must be about as long: "Хоробичі" is not "Хорол". A hromada's adjective needs a stem of
            // four letters at least: "Гірманку" is not "Гірська".
            val diff = Math.abs(stem.length - root.length)
            val ok = if (place.town) (common >= shorter && diff <= 2) || (shorter >= 5 && common == shorter - 1 && diff <= 1)
                else common >= (if (shorter >= 9) shorter - 1 else shorter) && (shorter >= 4 || root in SHORT_OK) && !derived.containsMatchIn(stem.drop(common))
            if (!ok || shorter < 3) continue
            // The longer shared stem wins, then a town over a hromada, then the name closest in length to the word.
            val score = common * 100 + (if (place.town) 50 else 0) - Math.abs(stem.length - root.length)
            if (score > best) { matches = ArrayList(); best = score }
            if (score == best) matches += place
        }
        return choose(matches, oblasts, near, strict)
    }

    /**
     * A two-word town the words [first] and [second] name together: "Велику Олександрівку", "Кривого Рогу", "Кам'янця-Подільського".
     * The first word must share its stem (four letters will do: "Кривого" is "Кривий"), the second its whole stem but for an "і" that
     * becomes "о" ("Ріг", "Рогу").
     */
    fun findPair(first: String, second: String, oblasts: Set<String> = emptySet(), near: Place? = null, strict: Boolean = false): Place? {
        val a = stem(first); val b = loose(stem(second))
        if (a.length < 3 || b.length < 3) return null
        val matches = pairs.filter { (x, y, _) ->
            val head = a.commonPrefixWith(x).length >= minOf(4, a.length, x.length)
            val shorter = minOf(b.length, y.length)
            head && b.commonPrefixWith(y).length >= (if (shorter >= 6) shorter - 1 else shorter) && Math.abs(b.length - y.length) <= 2
        }.map { it.third }
        return choose(matches, oblasts, near, strict)
    }

    /**
     * [strict], for a list of villages where one name is often a dozen places: with nothing in the post to choose by (no oblast, no place
     * before it), a name that is not unique is not read at all, and a place must lie in a named oblast or near the place named before it.
     */
    private fun choose(matches: List<Place>, oblasts: Set<String>, near: Place?, strict: Boolean = false): Place? {
        if (matches.isEmpty()) return null
        if (strict) {
            // One village may be listed twice, under its Ukrainian and its Russian name: one place, not two to choose between.
            val unique = matches.distinctBy { Math.round(it.lon * 50) to Math.round(it.lat * 50) }
            if (unique.size < matches.size) return choose(unique, oblasts, near, strict)
            val inside = matches.filter { it.uid != null && it.uid in oblasts }
            val close = near?.let { n -> matches.filter { km(it.lon, it.lat, n.lon, n.lat) <= NEAR_KM } }.orEmpty()
            return when {
                inside.size == 1 -> inside.first()
                inside.size > 1 -> near?.let { n -> inside.minBy { km(it.lon, it.lat, n.lon, n.lat) } }
                close.isNotEmpty() -> close.minBy { km(it.lon, it.lat, near!!.lon, near.lat) }
                oblasts.isEmpty() && near == null && matches.size == 1 -> matches.first()
                else -> null
            }
        }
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
        /** A village is taken for the place named before it in a post when it lies this close to it. */
        const val NEAR_KM = 80.0

        /** Distance on the ground, close enough for a country the size of Ukraine. */
        fun km(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
            val x = Math.toRadians(lon2 - lon1) * Math.cos(Math.toRadians((lat1 + lat2) / 2)); val y = Math.toRadians(lat2 - lat1)
            return 6371.0 * Math.sqrt(x * x + y * y)
        }

        private val STOP = setOf("курс", "захід", "схід", "північ", "півден", "напрямк", "центр", "район", "обл", "україн", "росі", "півн", "півд",
            "велик", "нов", "стар", "мал", "верхн", "нижн", "красн", "біл", "остр", "острів",
            // "Ворог пішов на штурм" (the enemy) opens many posts and differs from Ворохта in one letter.
            "ворог")
        private val endings = listOf("ськ", "цьк", "зьк")
        /** Real towns with three-letter stems: Суми, Ромни... */
        private val SHORT_OK = setOf("сум", "ром", "бар", "ірп")

        /**
         * A word made from a town's name that names people or a company, not the place: "Хмельничанка" (a woman from Khmelnytskyi, in a
         * news post), "Сумчанам", "Нікопольчани", "Запоріжжяобленерго". A hromada's root followed by one of these is not that hromada.
         */
        private val derived = Regex("^.{0,3}(чан|обленерг)")

        private fun stem(word: String): String {
            var s = word.lowercase().replace('ʼ', '\'').replace('’', '\'').trim('.', ',', '!', '?', ';', ':', '(', ')', '"', '«', '»')
            for (round in 1..2) if (s.length > 3 && s.last() in "аеєиіїйоуьюя") s = s.dropLast(1)
            // Town names in -ів take -ов- in every other case: Чернігів, Черніговом, Харкові.
            return ov(s)
        }

        // Kyiv is Києва in every case but the plain one.
        private fun ov(s: String) = when { s.endsWith("ів") -> s.dropLast(2) + "ов"; s.endsWith("їв") -> s.dropLast(2) + "єв"; else -> s }

        /** "Ріг" and "Рогу": the "і" of a closed last syllable is an "о" in the other cases. */
        private fun loose(s: String) = s.replace('і', 'о')

        /** The stem of a hromada or raion name: the adjective ("Решетилівська") reduced to its root. */
        private fun root(name: String): String {
            var s = name.lowercase().replace('ʼ', '\'').replace('’', '\'').substringBefore(' ')
            for (e in endings) { val i = s.lastIndexOf(e); if (i >= 3) return ov(s.substring(0, i)) }
            return stem(s)
        }
    }
}

/** The channel's "відбій" for some kinds of targets, in the oblasts it names ([oblasts] empty: the whole country). */
class StandDown(val at: Instant, val types: Set<ThreatType>, val oblasts: Set<String>)

/**
 * Where the post puts the target now. A settlement it is at ("в районі Нивок") wins; else the settlement it heads to ("на Суми", the
 * target is approaching it); else an oblast it is in, then an oblast it heads to; a place it came from only when nothing else is named.
 */
fun Threat.position(): ThreatPoint? {
    fun settlement(p: ThreatPoint) = p.lon != null && p.lat != null
    return points.lastOrNull { it.role == PointRole.AT && settlement(it) }
        ?: points.lastOrNull { it.role == PointRole.TO && settlement(it) }
        ?: points.lastOrNull { it.role == PointRole.AT }
        ?: points.lastOrNull { it.role == PointRole.TO }
        ?: points.lastOrNull()
}

/** True when the post names only where the target heads, not where it is: the mark sits short of that place. */
fun Threat.approaching(): Boolean = position()?.role == PointRole.TO

/** Where the target is heading when the post names both where it is and where it goes ("в районі Багачки у напрямку Миргорода"). */
fun Threat.destination(): ThreatPoint? {
    val at = position() ?: return null
    if (at.role != PointRole.AT) return null
    return points.drop(points.indexOf(at) + 1).firstOrNull { it.role == PointRole.TO && it.lon != null }
}

/** Where it came from, for the direction of a target that is only approaching a place. */
fun Threat.origin(): ThreatPoint? = points.firstOrNull { it.role == PointRole.FROM }
