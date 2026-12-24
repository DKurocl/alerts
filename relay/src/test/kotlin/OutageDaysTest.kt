package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleDay
import ua.olex.alerts.sources.RelaySchedule
import java.time.Instant
import java.time.LocalDate

class OutageDaysTest {
    @Test fun thePhoneReadsBackTheScheduleTheRelayWrote() {
        val today = LocalDate.of(2026, 12, 23)
        val now = Instant.parse("2026-12-23T13:00:00Z")
        val off = OutageInterval(Instant.parse("2026-12-23T13:00:00Z"), Instant.parse("2026-12-23T16:00:00Z"), OutageKind.PLANNED)
        val day = ScheduleDay(today, mapOf(QueueId(1, 1) to listOf(off), QueueId(2, 1) to emptyList()), setOf(QueueId(3, 1)))
        val file = com.google.gson.JsonObject().apply {
            addProperty("version", 1)
            addProperty("scheduleReadAt", now.toEpochMilli())
            addProperty("scheduleState", "partial")
            add("days", OutageWatch.encodeDays(listOf(day)))
        }
        assertEquals(listOf(day), RelaySchedule.parse(file.toString(), today, now))
    }
}
