package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Test

class GradeJournalTest {
    private val page = """
        <meta charset="utf-8"><b>Дисципліна: Example (1 сем.)</b>
        <table><tr><th rowspan="3">№</th><th rowspan="3">Студенти</th><th colspan="2">Грудень</th><th>Сем</th></tr>
        <tr><td>01</td><td>07</td><td>1</td></tr><tr><td>тк</td><td>сем</td><td>ПО</td></tr>
        <tr><td>1</td><td>Student One</td><td></td><td>Н</td><td><s>8/F</s></td></tr>
        <tr><td>2</td><td>Student Two</td><td>9</td><td>3</td><td>72/C</td></tr></table>
    """.trimIndent()

    @Test fun alignsSpanningHeadersAndKeepsReportedResults() {
        val result = GradeJournal.read(page.byteInputStream())
        assertEquals("Example (1 сем.)", result.title)
        assertEquals(listOf("Грудень / 07 / сем" to "Н", "Сем / 1 / ПО" to "8/F (crossed out)"), result.students.first().entries)
        assertEquals("72/C", result.students.last().entries.last().second)
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsAStudentRowWithMissingCells() {
        GradeJournal.read(page.replace("<td>9</td>", "").byteInputStream())
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsLoginAndCourseLists() {
        GradeJournal.read("<title>Sign in</title>".byteInputStream())
    }
}
