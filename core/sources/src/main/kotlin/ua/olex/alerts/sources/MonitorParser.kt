package ua.olex.alerts.sources

import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatType
import java.time.Duration
import java.time.Instant

/**
 * How much a channel's word counts. The Air Force first; the two intelligence channels and the observers in their own oblasts next; a
 * national aggregator mostly repeats others, so alone it is a hint and only adds weight to what someone else reports.
 */
enum class SourceKind(val weight: Double) { OFFICIAL(3.0), INTEL(2.0), REGIONAL(2.0), AGGREGATOR(0.5), PROVIDER(2.0) }

/** A public channel read for targets: its [kind] and the oblasts it watches ([oblasts] empty: the whole country). */
data class MonitorChannel(val name: String, val kind: SourceKind, val oblasts: Set<String> = emptySet())

/**
 * One target as one channel reported it in one line: [threat] holds the places, the heading and the line itself; [type] is null when
 * neither the line nor the channel's last few minutes said what flies ("Курсом на Зелений"). [count] is how many the line says ("2х",
 * "6 реактивних"), null when it does not. [fingerprint] is the line reduced to its letters, so a copy posted by another channel is known as
 * a copy and not counted as a second source.
 */
class Report(
    val channel: MonitorChannel, val threat: Threat, val type: ThreatType?, val count: Int?, val fingerprint: String,
    /** A provider's own track id ("neptun:trk_1a2b"): its later reports follow the same target whatever the distance. */
    val key: String? = null,
    /** The speed the provider measured, km/h, for where the target can be by now. */
    val speedKmh: Double? = null,
) {
    val at: Instant get() = threat.at
}

/**
 * Reads the posts of monitoring channels into [Report]s. They write as people talk: "2х Царичанка курс Верхник", "Реактив від Новокиївки
 * на Томаківку", "Чернігівщина: 5 реактивних на Славутич", lists of every target an oblast has ("Обстановка станом на 02:35"), slang
 * ("турба", "мопед", "Герань-5"), sometimes in Russian. Each line, or each part of a line after a comma that names a target of its own, is
 * one report; a line before the targets that names an oblast ("Чернігівщина:") places the lines under it. The places themselves are read as
 * the Air Force's posts are ([ThreatParser.readText]).
 */
object MonitorParser {
    /** A line that says something other than where a target is: alert status, the all-clear, a result, a request for money, a link. */
    private val notTarget = Regex(
        "відбій|тривог|загроза балістик|загроза застосування|збит|знищен|наслідк|вибух|уламк|чисто|без змін|дорозвідк|підтрима|донат|💳|підпис|" +
            "надіслати|зворотн|станом на|обстановка|ймовірно ппо|працює ппо|ланцет|(?<!\\p{L})фпв|fpv|артилер|обстріл|снаряд|ворог завдав|прямуйте|укритт|" +
            "рівень|ппо на позиц|https?://",
        RegexOption.IGNORE_CASE,
    )

    /** The colour a city channel gives its alert after the target: not part of the target's line. */
    private val status = Regex("^(червоний|жовтий|зелений)|🟥|🟨|🟩")

    /** Words that put a place on a target's path: without one, a town in a line is news about the town, not a target. */
    private val movement = Regex("(?<!\\p{L})(на|курс|курсом|повз|через|напрям\\p{L}*|бік|сторону|від|от|з|із|над|районі|в район|у район|р-ні|біля|поблизу|околиц\\p{L}*|до|в бік|завертає|довертає|повертає|кружляє)(?!\\p{L})", RegexOption.IGNORE_CASE)

    private val numbers = mapOf("один" to 1, "одна" to 1, "одне" to 1, "два" to 2, "дві" to 2, "двоє" to 2, "три" to 3, "троє" to 3, "чотири" to 4, "п'ять" to 5, "пʼять" to 5)

    private val quantity = Regex(
        """(?<![\p{L}\d:./\-\u2013])(\d{1,2}|${numbers.keys.joinToString("|")})(?!\d)(?:\s*([хx×])(?![\p{L}\d-])|(?=\s))"""
    )

    /** Accept a multiplier or the quantity immediately before a kind. A clock, date or model number is not a count. */
    internal fun countOf(line: String): Int? {
        val lower = line.lowercase()
        for (m in quantity.findAll(lower)) {
            val token = m.groupValues[1]
            val number = numbers[token] ?: token.toIntOrNull() ?: continue
            if (number !in 1..60) continue
            if (m.groupValues[2].isNotEmpty()) return number
            val noun = lower.substring(m.range.last + 1).trimStart().takeWhile { !it.isWhitespace() }
            if (noun.isNotEmpty() && ThreatParser.typeOf(noun, noun) != null) return number
        }
        return null
    }

    /** "Чернігівщина:", "Дніпропетровщина:" alone on a line, or at the head of one: the oblast the lines under it are in. */
    private fun headerOf(line: String): Pair<Set<String>, String>? {
        val colon = line.indexOf(':')
        if (colon < 0) return null
        val head = line.substring(0, colon)
        if (head.length > 40) return null
        val regions = OblastText.regionsIn(head.lowercase() + " ")
        return if (regions.isEmpty()) null else regions to line.substring(colon + 1).trim()
    }

    /**
     * Leading emoji, bullets and dashes off a line: "Ⓜ️⚔️Зпрж: ...", "- 2х реактивні на Олешню", "⚠️2 Герань-5 на Мізоч". An arrow is a
     * direction: "→Народичі/Овруч (2х)" heads there.
     */
    private fun tidy(line: String): String = line.replace(Regex("\\s*(→|➡️|➡|->|=>)\\s*"), " на ").trimStart { !it.isLetterOrDigit() }.trim()

    /**
     * Every report in one post. [recentType] is what the channel last said was flying, within the last minutes, for the lines that do not
     * say ("На Кічкас" right after "Реактив на Хортицький").
     */
    fun read(post: TgPost, channel: MonitorChannel, gazetteer: Gazetteer, recentType: ThreatType? = null, villages: Gazetteer? = null): List<Report> {
        val reports = ArrayList<Report>()
        var context = emptySet<String>()
        var lastType = recentType
        val original = post.text.lines().filter { tidy(it).isNotEmpty() }
        val lines = original.map(::tidy)
        for ((n, raw) in lines.withIndex()) {
            var line = raw
            // "✈️Житомирщина:" names the kind for the lines under it.
            headerOf(line)?.let { (regions, rest) -> context = regions; line = rest; ThreatParser.typeOf(original[n], original[n].lowercase())?.let { lastType = it } }
            if (line.isEmpty()) continue
            // "2 реактивних на Лихівку, реактивний на Томаківку": a part after a comma or a full stop is a target of its own when it says
            // what flies or how many; otherwise it goes on describing the same one ("повз Василівку, далі на Дніпрорудне").
            val parts = ArrayList<String>()
            for (piece in line.split(Regex("(?<=[,;.!])\\s+"))) {
                val p = piece.trim().trimEnd(',', ';', '.', '!')
                // "Дніпро: повз аеропорт на північ. Червоний 🟥.": the status after the target goes, the target stays.
                if (p.isEmpty() || notTarget.containsMatchIn(p.lowercase()) || status.containsMatchIn(p.lowercase())) continue
                if (parts.isNotEmpty() && ThreatParser.typeOf(p, p.lowercase()) == null && countOf(p) == null) parts[parts.lastIndex] = parts.last() + " " + p
                else parts += p
            }
            for ((k, part) in parts.withIndex()) {
                val lower = part.lowercase()
                // Under an oblast's name a bare place is a target there ("Житомирщина:" then "- Коростень"), as the lists of the
                // aggregators write it; elsewhere a line needs a word of movement.
                val listed = context.isNotEmpty() && part.split(' ').size <= 3
                if (notTarget.containsMatchIn(lower) || !(listed || movement.containsMatchIn(lower))) continue
                val type = ThreatParser.typeOf(part, lower)
                val count = countOf(part)
                val id = post.id + "#" + n + "." + k
                val threat = ThreatParser.readText(id, post, part, type ?: lastType ?: ThreatType.DRONE, gazetteer, part,
                    context = context.ifEmpty { channel.oblasts }, villages = villages) ?: continue
                if (type != null) lastType = type
                reports += Report(channel, threat, type ?: lastType, count, lower.filter { it.isLetterOrDigit() })
            }
        }
        return reports
    }

    /**
     * Every report of a channel's posts, oldest first, each line with no kind of its own taking the kind the channel last named within
     * [CARRY] (a city channel names the kind once and then only the turns: "Реактив на Хортицький", "На Кічкас", "Знову на Ліве").
     */
    fun readAll(posts: List<TgPost>, channel: MonitorChannel, gazetteer: Gazetteer, villages: Gazetteer? = null): List<Report> {
        var type: ThreatType? = null; var typedAt = Instant.MIN
        val out = ArrayList<Report>()
        for (post in posts.sortedBy { it.at }) {
            val carry = type?.takeIf { Duration.between(typedAt, post.at) <= CARRY }
            val found = read(post, channel, gazetteer, carry, villages)
            // The kind the post names last, even in a line whose place is not on the map ("Реактив на Хортицький"): the lines after it are about it.
            post.text.lines().filterNot { notTarget.containsMatchIn(it.lowercase()) }.mapNotNull { ThreatParser.typeOf(it, it.lowercase()) }.lastOrNull()
                ?.let { type = it; typedAt = post.at }
            out += found
        }
        return out
    }

    private val CARRY: Duration = Duration.ofMinutes(20)
}
