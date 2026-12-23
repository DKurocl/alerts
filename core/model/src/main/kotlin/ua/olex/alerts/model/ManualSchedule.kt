package ua.olex.alerts.model

import java.time.LocalDate

class ScheduleFormatException(message: String) : IllegalArgumentException(message)

object ManualSchedule {
    private val dashes = Regex("[\u2010-\u2015\u2212]")
    private val interval = Regex("""(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})""")
    private val clockTime = Regex("""\d{1,2}:\d{2}""")
    private val cutWord = Regex("""відключ|вимкн|знеструм|outage""")
    // Whole words without \b or (?U): Android's regex engine rejects the (?U) flag, and Java's \b alone stops at Cyrillic.
private val denial = Regex("""(?<![\p{L}\p{N}])(немає|нема|без|не|відсутні|no|none)(?![\p{L}\p{N}])""")
    private val queueLine = Regex("""(?:Підчерга|Черга|Subqueue|Queue)?\s*([1-6]\.[12])\s*[-:]\s*(.+)""", RegexOption.IGNORE_CASE)

    /**
     * The hours in [text]. With [wordsMeanNone] (the operator's published page), a row without any time that names cuts and denies
     * them means no outages, however it is put: the page wrote "відключень немає" for weeks and "вимкнень немає" on 2026-12-23, and
     * matching whole phrases lost the day to one new word. A row without times that does not say so ("уточнюється") stays unreadable,
     * so it is never read as a quiet day. Typed by hand, only the known phrases mean no outages.
     */
    fun parseRanges(date: LocalDate, text: String, kind: OutageKind, wordsMeanNone: Boolean = false): List<OutageInterval> {
        val cleaned = normalize(text).trim().trimEnd('.')
        if (cleaned.lowercase() in setOf("без відключень", "відключень немає", "без вимкнень", "вимкнень немає", "no outages")) return emptyList()
        if (cleaned.isEmpty()) throw ScheduleFormatException("Enter at least one time range or confirm no outages.")
        if (wordsMeanNone && !clockTime.containsMatchIn(cleaned)) {
            val lower = cleaned.lowercase()
            if (cutWord.containsMatchIn(lower) && denial.containsMatchIn(lower)) return emptyList()
            throw ScheduleFormatException("Unrecognized time range: $cleaned")
        }
        val ranges = cleaned.split(Regex("[;,\n]+"))
        return mergeOutages(ranges.map { value ->
            val parsed = interval.matchEntire(value.trim())
                ?: throw ScheduleFormatException("Unrecognized time range: ${value.trim()}")
            val start = minuteOfDay(parsed.groupValues[1], parsed.groupValues[2], allowMidnightEnd = false)
            val end = minuteOfDay(parsed.groupValues[3], parsed.groupValues[4], allowMidnightEnd = true)
            if (start == end) throw ScheduleFormatException("Start and end must differ.")
            val endOffset = if (end < start) end + 1440 else end
            val midnight = date.atStartOfDay()
            val from = midnight.plusMinutes(start.toLong()).atZone(outageZone).toInstant()
            val to = midnight.plusMinutes(endOffset.toLong()).atZone(outageZone).toInstant()
            if (from >= to) throw ScheduleFormatException("Time range does not exist on this date.")
            OutageInterval(from, to, kind)
        })
    }

    fun parsePost(date: LocalDate, queue: QueueId, text: String): List<OutageInterval> {
        val lines = normalize(text).lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val dated = Regex("""\b\d{2}\.\d{2}\.\d{4}\b""").findAll(text).map { it.value }.toSet()
        val expected = "%02d.%02d.%04d".format(java.util.Locale.ROOT, date.dayOfMonth, date.monthValue, date.year)
        if (dated.isNotEmpty() && dated != setOf(expected)) {
            throw ScheduleFormatException("The pasted post does not match the selected date.")
        }
        val labelled = lines.any { queueLine.matches(it) }
        if (!labelled) return parseRanges(date, text, OutageKind.PLANNED)

        var kind = OutageKind.PLANNED
        var revision = false
        val baseKinds = mutableSetOf<OutageKind>()
        val found = mutableListOf<OutageInterval>()
        for (line in lines) {
            val lower = line.lowercase()
            when {
                lower.startsWith("додаткові години відсутності") -> {
                    kind = OutageKind.PLANNED
                    revision = true
                }
                lower.startsWith("можлив") || lower.startsWith("possible") -> {
                    kind = OutageKind.POSSIBLE
                    revision = false
                }
                lower.startsWith("години відсутності") || lower.startsWith("запланован") ||
                    lower.startsWith("planned") -> {
                    kind = OutageKind.PLANNED
                    revision = false
                }
                else -> {
                    val row = parseQueueLine(line) ?: continue
                    if (row.first == queue) {
                        if (!revision && !baseKinds.add(kind)) {
                            throw ScheduleFormatException("More than one schedule was given for $queue.")
                        }
                        found += parseRanges(date, row.second, kind)
                    }
                }
            }
        }
        if (baseKinds.isEmpty()) throw ScheduleFormatException("No base schedule found for $queue.")
        return mergeOutages(found)
    }

    fun parseQueueLine(line: String): Pair<QueueId, String>? {
        val match = queueLine.matchEntire(normalize(line).trim()) ?: return null
        val queue = requireNotNull(QueueId.parse(match.groupValues[1]))
        return queue to match.groupValues[2]
    }

    private fun normalize(text: String): String =
        text.replace(dashes, "-").replace('\u00a0', ' ').replace('\u202f', ' ')

    private fun minuteOfDay(hours: String, minutes: String, allowMidnightEnd: Boolean): Int {
        val hour = hours.toInt()
        val minute = minutes.toInt()
        if (allowMidnightEnd && hour == 24 && minute == 0) return 1440
        if (hour !in 0..23 || minute !in 0..59) throw ScheduleFormatException("Invalid time: $hours:$minutes")
        return hour * 60 + minute
    }
}
