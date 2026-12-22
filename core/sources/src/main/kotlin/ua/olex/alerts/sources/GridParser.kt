package ua.olex.alerts.sources

import ua.olex.alerts.model.GridEvent
import ua.olex.alerts.model.GridKind
import java.time.LocalDate
import java.time.ZoneId

/** Reads Ukrenergo's posts into findings: one per paragraph and kind, so a single status post can carry several. */
object GridParser {
    private val zone = ZoneId.of("Europe/Kyiv")
    private val queues = Regex("""від\s*([\d.,]+)\s*до\s*([\d.,]+)\s*черг""")
    private val months = listOf("січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня")

    fun parse(posts: List<TgPost>): List<GridEvent> = posts.flatMap { post ->
        val local = post.at.atZone(zone).toLocalDate()
        val whole = post.text.lowercase()
        val schedules = if (("графіки погодинних відключень" in whole || "гпв" in whole) && ("діятимуть" in whole || "застосов" in whole || "діють" in whole) && queues.containsMatchIn(whole)) {
            // The date, the kind of schedule and the number of queues sit in different lines of one announcement, so it is read as a whole.
            val m = queues.find(whole)!!
            listOf(GridEvent(post.id + "/s", post.at, GridKind.SCHEDULES, OblastText.regionsIn(post.text), m.groupValues[1].replace(',', '.').toDoubleOrNull(),
                m.groupValues[2].replace(',', '.').toDoubleOrNull(), dateOf(whole, local), post.text.lineSequence().first().trim().trimStart('❗', '️', ' ', '‼').take(160)))
        } else emptyList()
        schedules + post.text.split(Regex("\n\\s*\n")).flatMap { paragraph ->
            val lower = paragraph.lowercase()
            val regions = OblastText.regionsIn(paragraph)
            val headline = paragraph.lineSequence().first().trim().trimStart('❗', '️', ' ', '‼').take(160)
            buildList {
                if ("аварійн" in lower && "відключен" in lower && "не діють" !in lower.substringBefore("аварійн")) {
                    add(GridEvent(post.id + "/e", post.at, GridKind.EMERGENCY, regions, null, null, null, headline))
                }
                if ("знеструмлен" in lower || "без електроенергії" in lower || "без світла" in lower) {
                    add(GridEvent(post.id + "/o", post.at, GridKind.OUTAGES, regions, null, null, null, headline))
                }
                if (Regex("атак|обстріл|удар").containsMatchIn(lower) && Regex("енергетичн|енергосистем|інфраструктур|обладнан").containsMatchIn(lower)) {
                    add(GridEvent(post.id + "/a", post.at, GridKind.ATTACK, regions, null, null, null, headline))
                }
                if ("відновлювальн" in lower || "заживлення" in lower) {
                    add(GridEvent(post.id + "/r", post.at, GridKind.RESTORING, regions, null, null, null, headline))
                }
            }
        }
    }

    /** "Завтра, 2 грудня" or "Сьогодні" or a bare date, relative to the day the post went out. */
    private fun dateOf(lower: String, posted: LocalDate): LocalDate? {
        Regex("""(\d{1,2})\s+(${months.joinToString("|")})""").find(lower)?.let { m ->
            val month = months.indexOf(m.groupValues[2]) + 1
            val day = m.groupValues[1].toInt().coerceAtLeast(1)
            // The year nearest the post: "31 грудня" posted on 1 January is the day before, not a date eleven months ahead,
            // and "1 січня" posted on 31 December is the next day.
            return (posted.year - 1..posted.year + 1)
                .map { year -> LocalDate.of(year, month, day.coerceAtMost(YearMonthLen.of(year, month))) }
                .minBy { kotlin.math.abs(it.toEpochDay() - posted.toEpochDay()) }
        }
        return when {
            "завтра" in lower -> posted.plusDays(1)
            "сьогодні" in lower -> posted
            else -> null
        }
    }

    private object YearMonthLen { fun of(year: Int, month: Int) = java.time.YearMonth.of(year, month).lengthOfMonth() }
}

/** Finds oblasts in Ukrainian text, whatever the case: "Харківській", "Харківщині", "у Харкові" all give Kharkiv. */
object OblastText {
    private val stems = mapOf(
        "4" to listOf("вінницьк", "вінниччин", "вінниці"), "8" to listOf("волинськ", "волині", "волинь", "волинн"), "9" to listOf("дніпропетровськ", "дніпропетровщин", "дніпрі"),
        "28" to listOf("донецьк", "донеччин"), "10" to listOf("житомирськ", "житомирщин", "житомирі"), "11" to listOf("закарпатськ", "закарпатт"),
        "12" to listOf("запорізьк", "запоріжж", "запоріжчин"), "13" to listOf("івано-франківськ", "прикарпатт"), "14" to listOf("київськ", "київщин"),
        "31" to listOf("києві", "києва", "київ "), "15" to listOf("кіровоградськ", "кіровоградщин", "кропивницьк"), "16" to listOf("луганськ", "луганщин"),
        "27" to listOf("львівськ", "львівщин", "львові"), "17" to listOf("миколаївськ", "миколаївщин", "миколаєві"), "18" to listOf("одеськ", "одещин", "одесі"),
        "19" to listOf("полтавськ", "полтавщин", "полтаві"), "5" to listOf("рівненськ", "рівненщин", "рівному"), "20" to listOf("сумськ", "сумщин", "сумах"),
        "21" to listOf("тернопільськ", "тернопільщин", "тернополі"), "22" to listOf("харківськ", "харківщин", "харкові"), "23" to listOf("херсонськ", "херсонщин", "херсоні"),
        "3" to listOf("хмельницьк", "хмельниччин"), "24" to listOf("черкаськ", "черкащин", "черкасах"), "26" to listOf("чернівецьк", "буковин", "чернівцях"),
        "25" to listOf("чернігівськ", "чернігівщин", "чернігові"),
    )

    /** The same oblasts as some channels write them, in Russian: "Харьковской", "Черниговщины". Not "Черкасская": a village near Kharkiv is too. */
    private val russian = mapOf(
        "4" to listOf("винницк", "винниччин"), "8" to listOf("волынск", "волыни"), "9" to listOf("днепропетровск", "днепропетровщин"), "10" to listOf("житомирщин"),
        "12" to listOf("запорожск", "запорожь"), "13" to listOf("ивано-франковск"), "14" to listOf("киевск", "киевщин"), "15" to listOf("кировоградск", "кировоградщин"),
        "27" to listOf("львовск", "львовщин"), "17" to listOf("николаевск", "николаевщин"), "18" to listOf("одесск", "одесщин"), "19" to listOf("полтавщин"),
        "5" to listOf("ровенск", "ровенщин"), "20" to listOf("сумщин"), "21" to listOf("тернопольск", "тернопольщин"), "22" to listOf("харьковск", "харьковщин"),
        "23" to listOf("херсонщин"), "3" to listOf("хмельницк", "хмельниччин"), "24" to listOf("черкасщин"), "26" to listOf("черновицк"),
        "25" to listOf("черниговск", "черниговщин"),
    )

    fun regionsIn(text: String): Set<String> {
        val lower = text.lowercase() + " "
        return stems.filterValues { list -> list.any { it in lower } }.keys + russian.filterValues { list -> list.any { it in lower } }.keys
    }
}
