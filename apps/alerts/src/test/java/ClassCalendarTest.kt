package ua.olex.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.Timetable

class ClassCalendarTest {
    private val ics = ClassCalendar.build(Timetable.builtIn, shift = false, fridayOffset = 0, name = "KN-24")

    @Test fun isAWellFormedCalendarWithOneEventPerClass() {
        assertTrue(ics.startsWith("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
        val events = ics.split("\r\n").count { it == "BEGIN:VEVENT" }
        assertTrue(events > 20)
        assertEquals(events, ics.split("\r\n").count { it == "END:VEVENT" })
    }

    @Test fun noLineIsLongerThan75Bytes() {
        ics.split("\r\n").forEach { assertTrue("too long: $it", it.toByteArray().size <= 75) }
    }

    @Test fun escapesTheTextOfAnEvent() {
        assertEquals("a\\, b\\; c\\nd", ClassCalendar.escape("a, b; c\nd"))
    }

    @Test fun unfoldedTextIsTheOriginal() {
        val text = "SUMMARY:" + "Комп'ютерні мережі, системне адміністрування та кібербезпека ".repeat(3)
        assertEquals(text, ClassCalendar.fold(text).replace("\r\n ", ""))
    }
}
