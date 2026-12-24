package ua.olex.alerts.sources

import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleDay
import ua.olex.alerts.model.ScheduleFormatException
import ua.olex.alerts.model.mergeOutages
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

object HoeScheduleParser {
    private val revisionTime = Regex("""\(оновлено з\s*(\d{1,2}):(\d{2})\)""")
    private val datePattern = Regex("""\b\d{2}\.\d{2}\.\d{4}\b""")
    private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    /** The newest day on the page. */
    fun parse(html: String): ScheduleDay = parseAll(html).first()

    /**
     * Every day on the page, newest first. The page stacks one block per day, separated by rules; a block with only
     * additions or revisions belongs to the day whose full schedule follows it.
     */
    fun parseAll(html: String): List<ScheduleDay> {
        val groups = lineGroups(html)
        val days = mutableListOf<ScheduleDay>()
        var failure: ScheduleFormatException? = null
        var pending = mutableListOf<String>()
        for (group in groups) {
            pending.addAll(group)
            if (pending.none { datePattern.containsMatchIn(it) }) continue
            try {
                days.add(parseDay(pending))
            } catch (error: ScheduleFormatException) {
                if (failure == null) failure = error
            }
            pending = mutableListOf()
        }
        if (days.isEmpty()) throw failure ?: ScheduleFormatException("Missing schedule article.")
        return days.distinctBy(ScheduleDay::date).sortedByDescending(ScheduleDay::date)
    }

    /** The article's paragraphs as trimmed lines, one group per block between rules. */
    internal fun lineGroups(html: String): List<List<String>> {
        val content = Html.parse(html).first { e -> e.hasClass("post") && generateSequence(e.parent) { it.parent }.any { it.hasClass("content-main") } }
            ?: throw ScheduleFormatException("Missing schedule article.")
        val groups = mutableListOf<MutableList<String>>(mutableListOf())
        for (element in content.children) {
            if (element.tag == "hr") groups.add(mutableListOf()) else if (element.tag == "p") groups.last().addAll(paragraphLines(element))
        }
        return groups
    }

    private fun parseDay(lines: List<String>): ScheduleDay {
        val dates = lines.flatMap { line -> datePattern.findAll(line).map { it.value }.toList() }.distinct()
        if (dates.size != 1) throw ScheduleFormatException("Expected a single schedule date.")
        val date = try {
            LocalDate.parse(dates.single(), dateFormat)
        } catch (_: java.time.format.DateTimeParseException) {
            throw ScheduleFormatException("Invalid schedule date.")
        }

        var section: Section? = null
        var revisedFrom: java.time.Instant? = null
        val planned = mutableMapOf<QueueId, List<OutageInterval>>()
        val possible = mutableMapOf<QueueId, List<OutageInterval>>()
        val additions = mutableMapOf<QueueId, MutableList<OutageInterval>>()
        // Newest first on the page; each one replaces its subqueues' hours from its own time on.
        val revisions = mutableListOf<Pair<java.time.Instant, MutableMap<QueueId, List<OutageInterval>>>>()
        val unreadable = mutableSetOf<QueueId>()
        for (line in lines) {
            val lower = line.lowercase(Locale.ROOT)
            val revision = if ("оновлено графік" in lower) revisionTime.find(lower) else null
            when {
                // "оновлено графік ... (оновлено з 11:00)." followed straight by subqueues: the day's schedule from 11:00 on.
                // When "Додаткові години..." follows instead, the next line makes it an addition, as before.
                revision != null -> {
                    val (hour, minute) = revision.destructured
                    revisedFrom = date.atTime(java.time.LocalTime.of(hour.toInt().coerceIn(0, 23), minute.toInt().coerceIn(0, 59))).atZone(ua.olex.alerts.model.outageZone).toInstant()
                    section = Section.REVISION
                    revisions += revisedFrom!! to mutableMapOf()
                }
                lower.startsWith("години відсутності електроенергії") -> section = Section.PLANNED
                lower.startsWith("додаткові години відсутності електроенергії") -> section = Section.ADDITION
                lower.startsWith("можливі години відсутності електроенергії") -> section = Section.POSSIBLE
                lower.startsWith("підчерга") || lower.startsWith("черга ") -> {
                    val (queue, text) = ManualSchedule.parseQueueLine(line)
                        ?: throw ScheduleFormatException("Invalid schedule row: $line")
                    val kind = if (section == Section.POSSIBLE) OutageKind.POSSIBLE else OutageKind.PLANNED
                    // A row it cannot read costs that subqueue only, never the whole day.
                    val intervals = try { ManualSchedule.parseRanges(date, text, kind, wordsMeanNone = true) } catch (_: ScheduleFormatException) {
                        unreadable += queue; continue
                    }
                    val duplicate = when (section) {
                        Section.PLANNED -> planned.put(queue, intervals) != null
                        Section.POSSIBLE -> possible.put(queue, intervals) != null
                        Section.ADDITION -> { additions.getOrPut(queue) { mutableListOf() } += intervals; false }
                        Section.REVISION -> revisions.last().second.put(queue, intervals) != null
                        null -> throw ScheduleFormatException("Missing schedule section for $queue.")
                    }
                    if (duplicate) throw ScheduleFormatException("Duplicate schedule row for $queue.")
                }
            }
        }
        // A subqueue whose planned row was unreadable stays out with its other rows, so it reads as unknown; a page that lists no
        // subqueue at all, or leaves one out without a row, is not a schedule this parser knows.
        planned.keys.removeAll(unreadable)
        if (planned.isEmpty()) throw ScheduleFormatException("No readable subqueue.")
        val missing = QueueId.all.filterNot { it in planned || it in unreadable }
        if (missing.isNotEmpty()) throw ScheduleFormatException("Missing planned schedule for ${missing.joinToString()}.")
        return ScheduleDay(date, planned.mapValues { (queue, intervals) ->
            var hours = intervals + additions[queue].orEmpty()
            for ((from, revised) in revisions.reversed()) {
                val replacement = revised[queue] ?: continue
                hours = hours.mapNotNull { it.until(from) } + replacement
            }
            mergeOutages(hours + possible[queue].orEmpty())
        }, unreadable)
    }

    private fun paragraphLines(paragraph: HtmlElement): List<String> {
        return paragraph.wholeText().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    }

    /** The part of this outage before [cut], or null when it starts at or after it. */
    private fun OutageInterval.until(cut: java.time.Instant): OutageInterval? = when {
        start >= cut -> null
        end > cut -> copy(end = cut)
        else -> this
    }

    private enum class Section { PLANNED, POSSIBLE, ADDITION, REVISION }
}
