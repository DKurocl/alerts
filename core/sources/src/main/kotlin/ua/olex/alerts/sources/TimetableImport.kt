package ua.olex.alerts.sources

import ua.olex.alerts.model.ClassKind
import ua.olex.alerts.model.Lesson
import ua.olex.alerts.model.TimetableData
import ua.olex.alerts.model.WeekKind
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

/**
 * Reads a semester timetable from either of two forms and stores it as the app's own JSON (version 1):
 *
 * - JSON: `{"group","term":{"start","end"},"numeratorWeekStart","friday":{"first","cycle":[1,2,3,4]},
 *   "bells":{"1":["08:00","09:20"]},"lessons":[{"day":1,"pair":2,"weeks":"every|numerator|denominator",
 *   "kind":"lecture|lab|practice","subject","room","teacher"}]}`
 * - The owner's single page timetable (`rozklad.html`), whose script holds `BELLS`, `S`, `ANCHOR`,
 *   `FRI_ANCHOR`, `TERM_START` and `TERM_END`.
 */
object TimetableImport {
    fun parse(text: String): TimetableData {
        val trimmed = text.trim()
        return if (trimmed.startsWith("{")) fromJson(trimmed) else fromPage(trimmed)
    }

    fun toJson(data: TimetableData): String = JsonObject().apply {
        addProperty("version", 1)
        addProperty("group", data.group)
        add("term", JsonObject().apply { addProperty("start", data.termStart.toString()); addProperty("end", data.termEnd.toString()) })
        addProperty("numeratorWeekStart", data.numeratorMonday.toString())
        if (data.firstFriday != null && data.fridayCycle.isNotEmpty()) {
            add("friday", JsonObject().apply {
                addProperty("first", data.firstFriday.toString())
                add("cycle", JsonArray().apply { data.fridayCycle.forEach(::add) })
            })
        }
        add("bells", JsonObject().apply {
            data.bells.toSortedMap().forEach { (pair, times) -> add(pair.toString(), JsonArray().apply { add(times.first.toString()); add(times.second.toString()) }) }
        })
        add("lessons", JsonArray().apply {
            data.lessons.forEach { lesson ->
                add(JsonObject().apply {
                    addProperty("day", lesson.day); addProperty("pair", lesson.pair)
                    addProperty("weeks", lesson.weeks.name.lowercase()); addProperty("kind", lesson.kind.name.lowercase())
                    addProperty("subject", lesson.subject); addProperty("room", lesson.room); addProperty("teacher", lesson.teacher)
                })
            }
        })
    }.toString()

    private fun fromJson(text: String): TimetableData {
        val root = parseJson(text).objectValue("Timetable")
        val term = root.get("term")?.objectValue("term") ?: throw SourceFormatException("Missing term.")
        val friday = root.get("friday")?.takeIf { it.isJsonObject }?.asJsonObject
        val bells = (root.get("bells") ?: throw SourceFormatException("Missing bells.")).objectValue("bells").entrySet().associate { (key, value) ->
            val times = value.takeIf { it.isJsonArray && it.asJsonArray.size() == 2 }?.asJsonArray ?: throw SourceFormatException("Bell $key needs two times.")
            (key.toIntOrNull() ?: throw SourceFormatException("Bell number $key.")) to (time(times[0].asString) to time(times[1].asString))
        }
        val lessons = (root.get("lessons")?.takeIf { it.isJsonArray } ?: throw SourceFormatException("Missing lessons.")).asJsonArray.map { element ->
            val row = element.objectValue("Lesson")
            Lesson(
                day = row.number("day"), pair = row.number("pair"),
                weeks = when (row.requiredText("weeks").lowercase()) {
                    "every" -> WeekKind.EVERY; "numerator" -> WeekKind.NUMERATOR; "denominator" -> WeekKind.DENOMINATOR
                    else -> throw SourceFormatException("Unknown weeks value.")
                },
                kind = kind(row.requiredText("kind")), subject = row.requiredText("subject"),
                room = row.text("room").orEmpty(), teacher = row.text("teacher").orEmpty(),
            )
        }
        return validated(TimetableData(
            group = root.text("group").orEmpty(),
            termStart = date(term.requiredText("start")), termEnd = date(term.requiredText("end")),
            numeratorMonday = date(root.requiredText("numeratorWeekStart")),
            bells = bells, lessons = lessons,
            firstFriday = friday?.text("first")?.let(::date),
            fridayCycle = friday?.get("cycle")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asInt }.orEmpty(),
        ))
    }

    private fun fromPage(html: String): TimetableData {
        val script = html.substringAfter("<script>", "").substringBefore("</script>")
        if (script.isEmpty()) throw SourceFormatException("This is neither a timetable JSON nor a timetable page.")
        val bells = JavaScriptData.literal(script, "BELLS").objectValue("BELLS").entrySet().associate { (key, value) ->
            val t = value.asJsonArray.map { it.asInt }
            (key.toIntOrNull() ?: throw SourceFormatException("Bell number $key.")) to (LocalTime.of(t[0], t[1]) to LocalTime.of(t[2], t[3]))
        }
        val lessons = JavaScriptData.literal(script, "S").asJsonArray.map { element ->
            val row = element.objectValue("Lesson")
            Lesson(
                day = row.number("d"), pair = row.number("p"),
                weeks = when (row.number("w")) { 0 -> WeekKind.EVERY; 1 -> WeekKind.NUMERATOR; 2 -> WeekKind.DENOMINATOR; else -> throw SourceFormatException("Unknown week value.") },
                kind = kind(row.requiredText("k")), subject = row.requiredText("n"), room = row.text("r").orEmpty(), teacher = row.text("t").orEmpty(),
            )
        }
        val start = JavaScriptData.utcDate(script, "TERM_START")
        val end = JavaScriptData.utcDate(script, "TERM_END")
        val friday = runCatching { JavaScriptData.utcDate(script, "FRI_ANCHOR") }.getOrNull()
        val title = Regex("<title>([^<]*)</title>").find(html)?.groupValues?.get(1).orEmpty()
        val group = title.split('·').map(String::trim).firstOrNull { Regex("[\\p{L}]+\\d+-\\d+-\\d+").containsMatchIn(it) }.orEmpty()
        return validated(TimetableData(
            group = group, termStart = start, termEnd = end, numeratorMonday = JavaScriptData.utcDate(script, "ANCHOR"),
            bells = bells, lessons = lessons, firstFriday = friday,
            // The page's Friday mirrors Monday to Thursday in turn only when no lesson is filed under day 5.
            fridayCycle = if (friday != null && lessons.none { it.day == 5 }) listOf(1, 2, 3, 4) else emptyList(),
        ))
    }

    private fun validated(data: TimetableData): TimetableData {
        if (data.termEnd < data.termStart) throw SourceFormatException("The term ends before it starts.")
        if (data.fridayCycle.any { it !in 1..5 }) throw SourceFormatException("Friday can repeat only weekdays 1 to 5.")
        if (data.lessons.isEmpty()) throw SourceFormatException("The timetable has no lessons.")
        data.lessons.forEach { lesson ->
            if (lesson.day !in 1..5) throw SourceFormatException("A lesson is on day ${lesson.day}; use 1 to 5.")
            if (lesson.pair !in data.bells) throw SourceFormatException("Lesson \"${lesson.subject}\" uses bell ${lesson.pair}, which has no times.")
        }
        data.bells.forEach { (pair, times) -> if (times.second <= times.first) throw SourceFormatException("Bell $pair ends before it starts.") }
        return data
    }

    private fun JsonObject.number(key: String): Int =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: throw SourceFormatException("Missing number $key.")

    private fun kind(word: String): ClassKind = when (word.trim().lowercase()) {
        "lecture", "лекція" -> ClassKind.LECTURE
        "lab", "laboratory", "лабораторна" -> ClassKind.LAB
        "practice", "practical", "seminar", "практика", "практична", "семінар" -> ClassKind.PRACTICE
        else -> throw SourceFormatException("Unknown class kind: $word.")
    }

    private fun date(text: String): LocalDate = try {
        LocalDate.parse(text.trim())
    } catch (error: DateTimeParseException) {
        throw SourceFormatException("Invalid date: $text.", error)
    }

    private fun time(text: String): LocalTime = try {
        LocalTime.parse(text.trim())
    } catch (error: DateTimeException) {
        throw SourceFormatException("Invalid time: $text.", error)
    }
}

/** Just enough JavaScript to lift a page's `const NAME = <literal>;` data: object keys may be bare, strings are double quoted. */
internal object JavaScriptData {
    fun literal(script: String, name: String): JsonElement {
        val start = Regex("""\b(?:const|let|var)\s+$name\s*=\s*""").find(script)?.range?.last?.plus(1)
            ?: throw SourceFormatException("The page has no $name data.")
        val open = script[start]
        val close = when (open) { '[' -> ']'; '{' -> '}'; else -> throw SourceFormatException("$name is not a list or an object.") }
        var depth = 0
        var inString = false
        var end = -1
        var i = start
        while (i < script.length) {
            val c = script[i]
            if (inString) { if (c == '\\') i++ else if (c == '"') inString = false }
            else if (c == '"') inString = true
            else if (c == open) depth++
            else if (c == close && --depth == 0) { end = i; break }
            i++
        }
        if (end < 0) throw SourceFormatException("$name is not closed.")
        return parseJson(quoteKeys(script.substring(start, end + 1)))
    }

    /** `Date.UTC(2026,8,14)` as a date; the month counts from zero in JavaScript. */
    fun utcDate(script: String, name: String): LocalDate {
        val m = Regex("""\b$name\s*=\s*Date\.UTC\((\d{4}),\s*(\d{1,2}),\s*(\d{1,2})\)""").find(script)
            ?: throw SourceFormatException("The page has no $name date.")
        return LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt() + 1, m.groupValues[3].toInt())
    }

    private fun quoteKeys(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"') {
                var j = i + 1
                while (j < text.length && text[j] != '"') { if (text[j] == '\\') j++; j++ }
                out.append(text, i, minOf(j + 1, text.length)); i = j + 1
            } else if ((c.isLetter() || c.isDigit() || c == '_') && out.trimEnd().lastOrNull().let { it == '{' || it == ',' }) {
                var j = i
                while (j < text.length && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                if (text.substring(j).trimStart().startsWith(":")) out.append('"').append(text, i, j).append('"') else out.append(text, i, j)
                i = j
            } else { out.append(c); i++ }
        }
        return out.toString()
    }
}
