package ua.olex.alerts.sources

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.StandDown
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.position

/**
 * Reads the Air Force's channel into threats. The posts are short lines such as "Реактивний БпЛА з Чернігівщини на Київщину у напрямку
 * Броварів": a type (an emoji and a word), the places they name, and a direction. It reads only what is written; a place the list does not know
 * is left out, and a post with no known place or oblast is not drawn. This is a reading of text, not a feed of positions.
 */
object ThreatParser {
    private val fromWords = setOf("з", "із", "від", "от", "из")
    private val skipWords = setOf("бпла", "бандероль", "ракета", "ракети", "україна", "росія", "рф")

    fun parse(posts: List<TgPost>, gazetteer: Gazetteer): List<Threat> = latest(posts.flatMap { post -> readAll(post, gazetteer) })

    /**
     * The channel's stand-downs: "Відбій загрози балістики", "Відбій загрози БпЛА на Сумщині". Each clears the reports of those kinds
     * published before it, in the oblasts it names (or everywhere when it names none). A stand-down with no kind named clears every kind.
     */
    fun standDowns(posts: List<TgPost>): List<StandDown> = posts.mapNotNull { post ->
        val lower = post.text.lowercase()
        if ("відбій" !in lower || Regex("збито|подавлено").containsMatchIn(lower)) return@mapNotNull null
        val types = buildSet {
            if (Regex("балістик|балістичн|іскандер|кинджал").containsMatchIn(lower)) add(ThreatType.BALLISTIC)
            if (Regex("ракет|крилат|калібр|х-\\d").containsMatchIn(lower)) { add(ThreatType.MISSILE); add(ThreatType.BALLISTIC) }
            if (Regex("бпла|шахед|дрон").containsMatchIn(lower)) { add(ThreatType.DRONE); add(ThreatType.JET_DRONE); add(ThreatType.RECON) }
            if (Regex("авіац|каб|бомб|літак").containsMatchIn(lower)) { add(ThreatType.AIRCRAFT); add(ThreatType.BOMB) }
        }.ifEmpty { ThreatType.entries.toSet() }
        StandDown(post.at, types, OblastText.regionsIn(post.text))
    }

    /**
     * One mark per target: the channel reports a group again as it moves ("на Житомирщину", then "повз Коростень"), and each post would
     * otherwise leave its own mark behind. An older line is dropped when a newer one of the same type names a place within [SAME_KM] of
     * where the older one ended.
     */
    internal fun latest(threats: List<Threat>): List<Threat> {
        val newestFirst = threats.sortedByDescending { it.at }
        val kept = ArrayList<Threat>()
        for (t in newestFirst) {
            val end = t.position()?.takeIf { it.lon != null && it.lat != null }
            val superseded = end != null && kept.any { k -> k.type == t.type && k.points.any { p ->
                p.lon != null && p.lat != null && Gazetteer.km(p.lon!!, p.lat!!, end.lon!!, end.lat!!) < SAME_KM } }
            if (!superseded) kept += t
        }
        return kept.sortedBy { it.at }
    }

    private const val SAME_KM = 35.0

    /** The first target a post reports; see [readAll]. */
    internal fun read(post: TgPost, gazetteer: Gazetteer): Threat? = readAll(post, gazetteer).firstOrNull()

    /**
     * Every target one post reports, before [latest] folds the repeats together. The channel often puts several targets in one post, a
     * line each ("🏍 Реактивні БпЛА на Запоріжжя." then "🛵 БпЛА на Суми з півночі."): each line that names a type of target is a target
     * of its own, with the lines after it that name none ("курсом на Бровари"). Lines before the first type ("Київщина:") are context
     * for every target in the post. The first target keeps the post's id, the others add "#" and their place in the post.
     */
    internal fun readAll(post: TgPost, gazetteer: Gazetteer): List<Threat> {
        val lower = post.text.lowercase()
        // The morning summary of what was shot down, and a stand-down, describe the past: nothing to draw.
        if (Regex("збито|подавлено|противник атакував|відбій").containsMatchIn(lower)) return emptyList()
        val lines = post.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val starts = lines.indices.filter { typeOf(lines[it], lines[it].lowercase()) != null }
        if (starts.isEmpty()) return listOfNotNull(readText(post.id, post, post.text, typeOf(post.text, lower) ?: return emptyList(), gazetteer))
        val header = lines.subList(0, starts.first()).joinToString(" ")
        return starts.mapIndexedNotNull { n, from ->
            val until = starts.getOrNull(n + 1) ?: lines.size
            val body = lines.subList(from, until).joinToString("\n")
            val text = if (header.isEmpty()) body else "$header\n$body"
            readText(if (n == 0) post.id else post.id + "#" + n, post, text, typeOf(lines[from], lines[from].lowercase())!!, gazetteer, lines[from])
        }
    }

    private fun isOblast(word: String): Boolean {
        val w = word.lowercase()
        return OblastText.regionsIn("$word ").isNotEmpty() && (Regex("[щч]ин(а|и|і|у|ою)$").containsMatchIn(w) || w.contains("ськ") || w.contains("зьк") || w.contains("ск") ||
            w.contains("цьк") || listOf("волин", "закарпатт", "прикарпатт", "буковин").any { w.startsWith(it) })
    }

    /**
     * One target: [text] is its lines (with the post's header), [title] the line shown for it. [context] are oblasts the text does not name
     * but its source is about (a regional channel's own oblast), to choose between two places of one name.
     */
    internal fun readText(id: String, post: TgPost, text: String, type: ThreatType, gazetteer: Gazetteer, title: String = text.lineSequence().first().trim(), context: Set<String> = emptySet(),
        /** Villages, read only for a word right after "на", "повз", "біля" and the like, so a capitalised word is not taken for one. */
        villages: Gazetteer? = null): Threat? {
        // Words with the character before each, so "Обухів/Узин" (either of two) can be told from two places in a row.
        val found = Regex("[\\p{L}'ʼ’-]+").findAll(text).toList()
        val tokens = found.map { it.value }
        val slashed = found.map { m -> m.range.first >= 2 && text[m.range.first - 1] == '/' && text[m.range.first - 2].isLetter() }
        fun clean(raw: String) = raw.trim('.', ',', '!', '?', ';', ':', '(', ')', '"', '«', '»', '➡', '️', '-')
        // The oblasts the target's lines name anywhere, first: they decide which of two places with one name it means.
        val oblasts = tokens.map(::clean).filter { it.length >= 3 && it[0].isUpperCase() && isOblast(it) }.flatMap { OblastText.regionsIn("$it ") }.toSet().ifEmpty { context }
        val points = ArrayList<ThreatPoint>()
        var last: ua.olex.alerts.model.Place? = null
        var lastWasPlace = false
        var skip = -1
        tokens.forEachIndexed { i, raw ->
            if (i <= skip) return@forEachIndexed
            val word = clean(raw)
            if (word.length < 3 || !word[0].isUpperCase() || word.lowercase() in skipWords) { lastWasPlace = false; return@forEachIndexed }
            val oblast = isOblast(word)
            val role = roleOf(tokens, i, word, oblast)
            val from = role == PointRole.FROM
            if (oblast) { points += ThreatPoint(word, null, null, OblastText.regionsIn("$word ").first(), from, sideBefore(tokens, i), role); lastWasPlace = false }
            else {
                // A two-word name first: "Велику Олександрівку", "Кривого Рогу", "Кам'янця-Подільського".
                val parts = word.split('-').filter { it.isNotEmpty() }
                val next = tokens.getOrNull(i + 1)?.let(::clean)
                val pair = when {
                    parts.size == 2 -> gazetteer.findPair(parts[0], parts[1], oblasts, last)
                    next != null && next.length >= 3 && next[0].isUpperCase() && !slashed[i + 1] -> gazetteer.findPair(word, next, oblasts, last)?.also { skip = i + 1 }
                    else -> null
                }
                val afterPreposition = tokens.getOrNull(i - 1)?.lowercase()?.trim('.')?.let { it in fromWords || it in toWords || it in atWords } == true
                val town = pair ?: gazetteer.find(word, oblasts, last)
                // A village in the oblast the post is about beats a town elsewhere that only shares the stem: "район Хмільниці" on a
                // Chernihiv channel is the village Хмільниця, not Хмільник in Vinnytsia oblast.
                // The oblasts the post names and those its channel watches: "район Хмільниці на Пакуль на північ Київщини" on a Chernihiv channel.
                val around = oblasts + context
                val village = if (villages != null && afterPreposition && (town == null || (around.isNotEmpty() && town.uid !in around))) {
                    (if (next != null && next.length >= 3 && next[0].isUpperCase() && !slashed[i + 1]) villages.findPair(word, next, around, last, strict = true)?.also { if (town == null || it.uid in around) skip = i + 1 } else null)
                        ?: villages.find(word, around, last, strict = true)
                } else null
                val place = if (village != null && (town == null || village.uid in around)) village else town
                if (place == null) { lastWasPlace = false; return@forEachIndexed }
                val before = points.lastOrNull()
                val bLon = before?.lon; val bLat = before?.lat
                // "Обухів/Узин": one target, either of two towns; the middle of them, if they are near each other.
                if (before != null && bLon != null && bLat != null && slashed[i] && lastWasPlace && Gazetteer.km(bLon, bLat, place.lon, place.lat) < 60) {
                    points[points.lastIndex] = ThreatPoint(before.name + "/" + place.name, (bLon + place.lon) / 2, (bLat + place.lat) / 2, null, before.from, role = before.role, oblast = before.oblast)
                } else points += ThreatPoint(place.name, place.lon, place.lat, null, from, role = role, oblast = place.uid)
                last = place; lastWasPlace = true
            }
        }
        return if (points.isEmpty()) null else Threat(id, post.at, type, points.distinctBy { it.name }, title, headingOf(text.lowercase()))
    }

    private val atWords = setOf("р-ні", "районі", "район", "над", "біля", "поблизу", "повз", "через", "околицях", "околиці", "межах", "в", "у", "під", "районе", "возле", "около", "вблизи", "мимо")
    private val toWords = setOf("напрямку", "напрямок", "бік", "сторону", "до", "на", "курс", "курсом", "направлении", "направление")
    private val fillerWords = setOf("м", "міста", "місто", "смт", "с", "села", "селища", "н", "п", "району", "громади", "області", "обл", "бік", "тот")

    /**
     * Whether the post says the target is at a place, heads to it or comes from it, by the words just before the name: "в р-ні Нивок",
     * "над Черніговом", "повз Конотоп" are where it is; "на Суми", "у напрямку Броварів", "курсом на Березанку" are where it goes;
     * "з Чернігівщини" is where it came from. "На Полтавщині" (the locative) is where it is, "на Київщину" where it goes.
     * "На заході від Чернігова" names a side of a town, not where the target came from.
     */
    internal fun roleOf(tokens: List<String>, at: Int, word: String, oblast: Boolean): PointRole {
        var j = at - 1
        while (j >= 0 && tokens[j].lowercase().trim('.') in fillerWords && tokens[j].lowercase() != "бік") j--
        val prev = tokens.getOrNull(j)?.lowercase() ?: return PointRole.AT
        if (prev in fromWords) {
            val sided = (maxOf(0, j - 3) until j).any { tokens[it].lowercase() in sideNouns }
            return if (prev == "від" && sided) PointRole.AT else PointRole.FROM
        }
        if (prev == "на") {
            val w = word.lowercase()
            // The locative of an oblast or of a town: "на Полтавщині", "на Сумщині", "на Харківщині".
            return if (oblast && Regex("(щині|чині|ській|зькій|цькій)$").containsMatchIn(w)) PointRole.AT else PointRole.TO
        }
        if (prev in toWords) return PointRole.TO
        if (prev in atWords) return PointRole.AT
        return PointRole.AT
    }

    private val sideNouns = mapOf("півночі" to 0.0, "північ" to 0.0, "сході" to 90.0, "схід" to 90.0, "півдні" to 180.0, "південь" to 180.0, "півдня" to 180.0, "заході" to 270.0, "захід" to 270.0,
        "північному сході" to 45.0, "північному заході" to 315.0, "південному сході" to 135.0, "південному заході" to 225.0)

    /** The part of an oblast the post names just before it: "на півночі Чернігівщини", "на схід Харківщини". Null for the oblast as a whole. */
    private fun sideBefore(tokens: List<String>, at: Int): Double? {
        val one = tokens.getOrNull(at - 1)?.lowercase() ?: return null
        val two = tokens.getOrNull(at - 2)?.lowercase()?.let { "$it $one" }
        return (if (two != null) sideNouns[two] else null) ?: sideNouns[one]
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
        // "курс західний", "курс південно західний" (the adjective after the word)
        val spaced = lower.replace("-", " ")
        Regex("курс\\s+(північно східн|північно західн|південно східн|південно західн|північн|східн|південн|західн)").find(spaced)?.let { m ->
            listOf("північно східн" to 45.0, "північно західн" to 315.0, "південно східн" to 135.0, "південно західн" to 225.0, "північн" to 0.0, "східн" to 90.0, "південн" to 180.0, "західн" to 270.0)
                .first { it.first == m.groupValues[1] }.second.let { return it }
        }
        val from = mapOf("півночі" to 180.0, "сходу" to 270.0, "півдня" to 0.0, "заходу" to 90.0)
        Regex("(?<!\\p{L})(?:з|зі|із)\\s+(півночі|сходу|півдня|заходу)").find(lower)?.let { return from.getValue(it.groupValues[1]) }
        return null
    }

    internal fun typeOf(text: String, lower: String): ThreatType? = when {
        // "КАБ", "КАБи", "керованих авіаційних бомб": a bomb, even when the post starts with a rocket emoji.
        lower.split(Regex("[^\\p{L}]+")).any { it.startsWith("каб") && it.length <= 5 } || "бомб" in lower -> ThreatType.BOMB
        // Ballistics: minutes from launch to impact, so a report names a direction or an oblast, never a place to watch.
        Regex("балістик|балістичн|баллист|іскандер|искандер|кинджал|кинжал|kn-23|кн-23").containsMatchIn(lower) -> ThreatType.BALLISTIC
        // Monitoring channels name the jet drone in slang: "реактив", "РБпЛА", "Герань-5", "турба". It comes before the rocket emoji, which
        // some channels put in front of every post.
        "🏍" in text || Regex("реактив|рбпла|герань[- ]?5|(?<!\\p{L})турб").containsMatchIn(lower) -> ThreatType.JET_DRONE
        "🚀" in text || Regex("ракет|бандероль|калібр|х-\\d|циркон|швидкісн").containsMatchIn(lower) -> ThreatType.MISSILE
        "розвідувальн" in lower -> ThreatType.RECON
        // Aviation by its words only. The plane emoji alone marks drones in most channels that use it: on four recorded nights
        // (2026-12-19 to 23) 1 148 posts had it with no word of aviation ("✈️Житомирщина: →Довбиш", "1 реактивний БПЛА на Валки✈️"),
        // 72 with one, and the map drew 185 drone routes as aircraft.
        Regex("літак|самолет|авіаці|авиаци|ту-\\d|міг-\\d|миг-\\d|су-\\d").containsMatchIn(lower) -> ThreatType.AIRCRAFT
        "🛵" in text || "✈" in text || Regex("бпла|шахед|герань|гербер|мопед|беспилот|безпілот|(?<!\\p{L})дрон").containsMatchIn(lower) -> ThreatType.DRONE
        else -> null
    }
}
