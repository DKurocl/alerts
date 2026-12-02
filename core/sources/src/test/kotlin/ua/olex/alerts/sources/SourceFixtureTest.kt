package ua.olex.alerts.sources

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleFormatException
import ua.olex.alerts.model.outageZone

class SourceFixtureTest {
    @Test fun readsAllTwelveQueuesAndMidnight() {
        val schedule = HoeScheduleParser.parse(fixture("hoe/schedule-2026-11-30.html"))
        assertEquals(LocalDate.of(2026, 11, 30), schedule.date)
        assertEquals(QueueId.all.toSet(), schedule.queues.keys)
        val last = schedule.queues.getValue(QueueId(2, 2)).last()
        assertEquals(schedule.date.plusDays(1).atStartOfDay(outageZone).toInstant(), last.end)
    }

    @Test fun mergesTheRevisionIntoTheBaseSchedule() {
        val schedule = HoeScheduleParser.parse(fixture("hoe/forecast-update-2026-11-27.html"))
        val queue = schedule.queues.getValue(QueueId(6, 1))
        assertEquals(2, queue.size)
        assertEquals(LocalTime.of(13, 0), queue.first().start.atZone(outageZone).toLocalTime())
        assertEquals(LocalTime.of(17, 0), queue.first().end.atZone(outageZone).toLocalTime())
    }

    @Test fun readsTheLateNightAdditionsAboveTheSchedule() {
        val schedule = HoeScheduleParser.parse(fixture("hoe/schedule-2026-12-01-update.html"))
        assertEquals(LocalDate.of(2026, 12, 1), schedule.date)
        val queue = schedule.queues.getValue(QueueId(4, 1))
        assertEquals(LocalTime.of(2, 0), queue.first().start.atZone(outageZone).toLocalTime())
        assertEquals(LocalTime.of(5, 0), queue.first().end.atZone(outageZone).toLocalTime())
    }

    @Test fun readsTheKeylessAlertFeed() {
        val states = UbillingParser.parse(fixture("ubilling/aerialalerts-2026-12-01.json"))
        assertEquals(AirAlertState.NO_ALERT_REPORTED, states.getValue("3").state)
        assertEquals(AirAlertState.ACTIVE, states.getValue("10").state)
        assertEquals(26, states.size)
        assertThrows(SourceFormatException::class.java) { UbillingParser.parse("{\"states\":{}}") }
    }

    @Test fun importsTheOwnersTimetablePage() {
        val data = TimetableImport.parse(fixture("timetable/rozklad-2026-autumn.html"))
        assertEquals(17, data.lessons.size)
        assertEquals(listOf(1, 2, 3, 4), data.fridayCycle)
        assertEquals(LocalDate.of(2026, 9, 14), data.numeratorMonday)
        assertEquals(LocalDate.of(2026, 12, 20), data.termEnd)
        val tuesday = ua.olex.alerts.model.Timetable(data).slots(LocalDate.of(2026, 12, 1))
        assertEquals(listOf(5, 6), tuesday.map { it.lesson.pair })
        assertEquals(ua.olex.alerts.model.Timetable.builtIn.slots(LocalDate.of(2026, 12, 4)).map { it.lesson },
            ua.olex.alerts.model.Timetable(data).slots(LocalDate.of(2026, 12, 4)).map { it.lesson })
    }

    @Test fun timetableJsonRoundTripsAndRejectsBadData() {
        val built = ua.olex.alerts.model.Timetable.builtIn.data
        assertEquals(built, TimetableImport.parse(TimetableImport.toJson(built)))
        val json = TimetableImport.toJson(built)
        listOf(
            json.replace("\"pair\":2", "\"pair\":9"), json.replace("\"weeks\":\"every\"", "\"weeks\":\"sometimes\""),
            json.replace("2026-12-20", "2026-08-20"), "[]", "<html>no script</html>",
        ).forEach { assertThrows(SourceFormatException::class.java) { TimetableImport.parse(it) } }
    }

    @Test fun rejectsChangedOrIncompleteScheduleMarkup() {
        val html = fixture("hoe/schedule-2026-11-30.html")
        listOf(
            html.replace("Підчерга 1.1", "Група 1.1"),
            html.replace("30.11.2026", "31.11.2026"),
            html.replace("11:00-14:00", "not confirmed"),
            html.replace("Години відсутності електроенергії", "Години"),
            "<html><img src='schedule.png'></html>",
        ).forEach { assertThrows(ScheduleFormatException::class.java) { HoeScheduleParser.parse(it) } }
    }

    @Test fun readsIotExamplesAndPreservesUnknownErrors() {
        val v1 = AlertsInUaParser.parseIot(fixture("alerts-in-ua/iot-v1-docs-example.json"))
        val v2 = AlertsInUaParser.parseIot(fixture("alerts-in-ua/iot-v2-docs-example.json"), withLevels = true)
        assertEquals(27, v1.size)
        assertEquals("3", AlertsInUaParser.oblastUids[23])
        assertEquals(AirAlertState.NO_ALERT_REPORTED, v1.getValue("3").state)
        assertEquals(AirAlertState.ACTIVE, v1.getValue("29").state)
        assertEquals(AirAlertLevel.YELLOW, v2.getValue("31").level)
        val unauthorized = fixture("alerts-in-ua/iot-v1-unauthorized.json")
        assertEquals(true, AlertsInUaParser.parseError(unauthorized).startsWith("API token required"))
        listOf(unauthorized, """"NNZNNNNNNNNNNNNNNNNNNNNNNNN"""", """"NN"""", "null").forEach {
            assertThrows(SourceFormatException::class.java) { AlertsInUaParser.parseIot(it) }
        }
    }

    @Test fun detailAcceptsRealDistrictIdsAndExcludesOtherThreatTypes() {
        val periods = AlertsInUaParser.parsePeriods(fixture("alerts-in-ua/active-upstream-excerpt.json"))
        assertEquals(listOf("28", "16"), periods.map { it.oblastUid })
        assertEquals(listOf("53", "16"), periods.map { it.locationUid })
        assertThrows(SourceFormatException::class.java) { AlertsInUaParser.parsePeriods("""{"alerts":null}""") }
        assertThrows(SourceFormatException::class.java) { AlertsInUaParser.parsePeriods("""{"alerts":[{}]}""") }
    }

    @Test fun readsPublicAddressOptions() {
        assertEquals("26499", HoeAddressParser.parseOptions(fixture("hoe/settlements-khmelnytskyi.json")).single().id)
        assertEquals("280439", HoeAddressParser.parseOptions(fixture("hoe/streets-khmelnytskyi.json")).single().id)
        assertThrows(SourceFormatException::class.java) { HoeAddressParser.parseOptions("""{"options":[]}""") }
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader.getResource(name)) { "Missing fixture $name" }.readText()
}
