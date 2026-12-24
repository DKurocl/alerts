package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.olex.alerts.model.QueueId
import java.time.Instant
import java.time.LocalDate

class RelayScheduleTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val now = Instant.parse("2026-12-23T13:00:00Z")
    private val read = now.minusSeconds(120).toEpochMilli()

    private fun file(readAt: Long = read, state: String = "partial", date: String = "2026-12-23") = """{"version":1,"generated":$readAt,
        "scheduleReadAt":$readAt,"scheduleState":"$state","days":[{"date":"$date",
        "queues":{"1.1":[[1797771600000,1797782400000,"PLANNED"]],"2.2":[]},"unreadable":["3.1"]}]}"""

    @Test fun takesTheRelaysScheduleAsItIs() {
        val day = RelaySchedule.parse(file(), today, now)!!.single()
        assertEquals(today, day.date)
        assertEquals(1, day.queues.getValue(QueueId(1, 1)).size)
        assertEquals(emptyList<Any>(), day.queues.getValue(QueueId(2, 2)))
        // An unreadable subqueue arrives as unknown, never as a day without outages.
        assertEquals(setOf(QueueId(3, 1)), day.unreadable)
        assertEquals(null, day.queues[QueueId(3, 1)])
    }

    @Test fun readsThePageItselfWhenTheRelayIsStaleFailedOrHasNoToday() {
        assertNull(RelaySchedule.parse(file(readAt = now.minusSeconds(20 * 60).toEpochMilli()), today, now))
        assertNull(RelaySchedule.parse(file(state = "failed"), today, now))
        assertNull(RelaySchedule.parse(file(date = "2026-12-22"), today, now))
        assertNull(RelaySchedule.parse("""{"version":1,"generated":0}""", today, now))
    }
}
