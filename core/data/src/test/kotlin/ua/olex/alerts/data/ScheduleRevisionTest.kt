package ua.olex.alerts.data

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ScheduleRevisionTest {
    private val first = ScheduleRow("2026-11-30", "1.2", false, """[[1000,2000,"PLANNED"]]""", 3000)
    private val edited = first.copy(intervals = """[[1000,2500,"PLANNED"]]""", fetchedAt = 4000)

    @Test fun identicalOrRearrangedPublicationDoesNotEraseLastEdit() {
        val split = edited.copy(intervals = """[[2100,2500,"PLANNED"],[1000,2100,"PLANNED"]]""", fetchedAt = 5000)
        assertNull(revisionRow(edited, split))
        val note = requireNotNull(revisionRow(first, edited))
        val result = requireNotNull(withRevisions(listOf(split), listOf(note)).single().revision)
        assertEquals(Instant.ofEpochMilli(4000), result.at)
        assertEquals(Instant.ofEpochMilli(2000), result.before!!.single().end)
        assertNull(withRevisions(listOf(first), listOf(requireNotNull(revisionRow(null, first)))).single().revision!!.before)
    }

    @Test fun mismatchedAndCorruptRevisionsAreDropped() {
        val note = requireNotNull(revisionRow(first, edited))
        listOf(first, edited.copy(date = "2026-12-02"), edited.copy(manual = true), edited.copy(queue = "2.2"),
            edited.copy(fetchedAt = 3000)).forEach {
            assertNull(withRevisions(listOf(it), listOf(note)).single().revision)
        }
        assertNull(withRevisions(listOf(edited), listOf(note.copy(payload = "bad"))).single().revision)
    }
}
