package ua.olex.alerts.sources

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.InputStream

data class JournalStudent(val name: String, val entries: List<Pair<String, String>>)
data class JournalSubject(val title: String, val students: List<JournalStudent>)

/** Parse an offline subject journal without loading links or executing scripts. */
object GradeJournal {
    private const val limit = 2 * 1024 * 1024

    fun read(input: InputStream): JournalSubject {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= limit) { "Journal file is too large." }
            bytes.write(buffer, 0, count)
        }
        val document = Jsoup.parse(bytes.toByteArray().inputStream(), null, "")
        val heading = document.getElementsMatchingOwnText(Regex("^\\s*Дисципліна\\s*:", RegexOption.IGNORE_CASE).toPattern())
            .firstOrNull()?.text()?.substringAfter(':')?.trim()?.takeIf { it.length in 1..240 }
        requireNotNull(heading) { "Open a subject journal and save that page as HTML." }
        for (table in document.select("table")) {
            val rows = table.select("tr").filter { it.closest("table") === table }
            val start = rows.indexOfFirst { r -> cells(r).any { it.text().trim().equals("Студенти", true) } }
            if (start < 0) continue
            val headers = mutableMapOf<Int, MutableList<String>>()
            val occupied = mutableMapOf<Int, Int>()
            var nameColumn = -1
            val students = mutableListOf<JournalStudent>()
            for ((index, row) in rows.drop(start).withIndex()) {
                val values = cells(row)
                if (values.firstOrNull()?.text()?.trim()?.toIntOrNull() != null && nameColumn >= 0 && values.getOrNull(nameColumn)?.text()?.any(Char::isLetter) == true) {
                    require(values.size == headers.size && values.all { span(it, "colspan") == 1 }) { "The grade columns do not match their headings." }
                    val entries = values.indices.drop(nameColumn + 1).mapNotNull { col ->
                        val value = values[col].text().trim()
                        if (value.isEmpty()) null else {
                            val label = headers[col].orEmpty().joinToString(" / ")
                            require(label.isNotBlank()) { "A grade column is missing its heading." }
                            label to if (values[col].select("s,del,strike").isEmpty()) value else "$value (crossed out)"
                        }
                    }
                    students += JournalStudent(values[nameColumn].text(), entries)
                } else if (students.isEmpty()) {
                    var column = 0
                    for (cell in values) {
                        while ((occupied[column] ?: 0) > index) column++
                        val title = cell.text().trim()
                        if (title.equals("Студенти", true)) nameColumn = column
                        val width = span(cell, "colspan")
                        require(column + width <= 256) { "Too many journal columns." }
                        repeat(width) {
                            val labels = headers.getOrPut(column) { mutableListOf() }
                            if (title.isNotBlank()) labels += title
                            occupied[column++] = index + span(cell, "rowspan")
                        }
                    }
                }
            }
            if (students.isNotEmpty() && headers.size > nameColumn + 1) return JournalSubject(heading, students)
        }
        throw IllegalArgumentException("This file has no supported student grade table.")
    }

    private fun cells(row: Element) = row.children().filter { it.normalName() in setOf("th", "td") }
    private fun span(cell: Element, name: String) = (cell.attr(name).toIntOrNull() ?: 1).coerceIn(1, 256)
}
