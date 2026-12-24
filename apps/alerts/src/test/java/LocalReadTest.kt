package ua.olex.alerts

import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.family.Load
import ua.olex.family.Messages

class LocalReadTest {
    @Test fun retryYieldsARealEmptyListOnlyAfterSuccess() = runBlocking {
        val read = LocalRead<List<String>>("Unavailable")
        var attempts = 0
        val stream = flow {
            if (++attempts == 1) throw IOException()
            emit(emptyList<String>())
        }
        val job = launch { read.observe(stream, Messages()) }
        try {
            withTimeout(5000) {
                while (read.state !is Load.Failed) delay(10)
                (read.state as Load.Failed).retry()
                while (read.state !is Load.Ready) delay(10)
            }
            assertEquals(emptyList<String>(), (read.state as Load.Ready).value)
            assertEquals(2, attempts)
        } finally { job.cancelAndJoin() }
    }

    @Test fun interruptedReadPreservesLastValueAndMarksItUntilRecovery() = runBlocking {
        val read = LocalRead<String>("Unavailable")
        var attempts = 0
        val stream = flow {
            if (++attempts == 1) {
                emit("previous")
                // A failure right behind a value can overtake it in flowOn: fail once the value is on the screen, as this test means.
                while (read.value == null) delay(10)
                throw IOException()
            }
            emit("new")
        }
        val job = launch { read.observe(stream, Messages()) }
        try {
            withTimeout(5000) {
                while (!read.interrupted) delay(10)
                assertEquals("previous", read.value)
                read.retryIfNeeded()
                while (read.interrupted) delay(10)
                assertEquals("new", read.value)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun returningToTheScreenDoesNotBypassTheIntervalButMidnightDoes() {
        val day = LocalDate.of(2026, 12, 31)
        val gate = ScheduleRefreshGate()
        check(gate.due(day, 10))
        gate.record(day, 10)
        check(!gate.due(day, 10))
        check(!gate.due(day, 180_009))
        check(gate.due(day, 180_010))
        gate.record(day, 180_010)
        check(gate.due(day.plusDays(1), 180_011))
    }

    @Test fun batchAdvancesOncePerSubjectAndStopsAtTheEnd() {
        val initial = JournalBatch(listOf("one", "two"), null)
        assertEquals("Subject 1 of 2", initial.progress)
        assertEquals("one", initial.url)
        val next = checkNotNull(initial.next("Ada"))
        assertEquals("Ada", next.name)
        assertEquals("two", next.url)
        assertEquals("Subject 2 of 2", next.progress)
        assertEquals(null, next.next("Ada"))
    }
}
