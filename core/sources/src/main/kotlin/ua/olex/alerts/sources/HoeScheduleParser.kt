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
        val planned = mutableMapOf<QueueId, List<OutageInterval>>()
        val possible = mutableMapOf<QueueId, List<OutageInterval>>()
        val additions = mutableMapOf<QueueId, List<OutageInterval>>()
        for (line in lines) {
            val lower = line.lowercase(Locale.ROOT)
            when {
                lower.startsWith("години відсутності електроенергії") -> section = Section.PLANNED
                lower.startsWith("додаткові години відсутності електроенергії") -> section = Section.ADDITION
                lower.startsWith("можливі години відсутності електроенергії") -> section = Section.POSSIBLE
                lower.startsWith("підчерга") || lower.startsWith("черга ") -> {
                    val (queue, text) = ManualSchedule.parseQueueLine(line)
                        ?: throw ScheduleFormatException("Invalid schedule row: $line")
                    val target = when (section) {
                        Section.PLANNED -> planned
                        Section.POSSIBLE -> possible
                        Section.ADDITION -> additions
                        null -> throw ScheduleFormatException("Missing schedule section for $queue.")
                    }
                    val kind = if (section == Section.POSSIBLE) OutageKind.POSSIBLE else OutageKind.PLANNED
                    if (target.put(queue, ManualSchedule.parseRanges(date, text, kind)) != null) {
                        throw ScheduleFormatException("Duplicate schedule row for $queue.")
                    }
                }
            }
        }
        val missing = QueueId.all.filterNot(planned::containsKey)
        if (missing.isNotEmpty()) throw ScheduleFormatException("Missing planned schedule for ${missing.joinToString()}.")
        return ScheduleDay(date, planned.mapValues { (queue, intervals) ->
            mergeOutages(intervals + additions[queue].orEmpty() + possible[queue].orEmpty())
        })
    }

    private fun paragraphLines(paragraph: HtmlElement): List<String> {
        return paragraph.wholeText().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    }

    private enum class Section { PLANNED, POSSIBLE, ADDITION }
}
