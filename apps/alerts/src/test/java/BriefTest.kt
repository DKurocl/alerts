package ua.olex.alerts

import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.data.*
import ua.olex.alerts.model.*
import ua.olex.family.Load
import java.time.Duration
import java.time.LocalDate

class BriefTest {
    private val date = LocalDate.of(2026, 11, 30)
    private val queue = QueueId(1, 2)
    private fun time(hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(outageZone).toInstant()
    private fun outage(start: Int, end: Int, kind: OutageKind = OutageKind.PLANNED) =
        OutageInterval(time(start), time(end), kind)
    private val slots = Timetable.builtIn.slots(date)
    private val published = QueueSchedule(date, queue, listOf(outage(12, 14), outage(17, 18, OutageKind.POSSIBLE)), time(11), false)
    private val schedule = ScheduleState(time(11), AlertSettings(PollMode.OFF, queue, false, 50, false),
        Load.Ready(listOf(published)), SourceStatus.AVAILABLE, false, ReminderAccess())
    private fun brief(vararg rows: QueueSchedule) = BriefDay(AppState(schedule.copy(current = Load.Ready(rows.toList()))))

    @Test fun builtInLessonsRenderInEnglishWithoutRewritingImportedTextOrCalendarIds() {
        for (lesson in Timetable.builtIn.data.lessons) {
            assertTrue(lesson.displaySubject.all { it.code < 128 })
            assertTrue(lesson.displayTeacher.all { it.code < 128 })
            val imported = lesson.copy()
            assertEquals(lesson.subject, imported.displaySubject)
            assertEquals(lesson.teacher, imported.displayTeacher)
        }
        val ics = ClassCalendar.build(Timetable.builtIn, false, 0)
        val lesson = slots.first().lesson
        assertTrue(ics.contains("SUMMARY:English for Professional Purposes"))
        assertTrue(ics.contains("$date-${lesson.pair}-${(lesson.subject + lesson.weeks).hashCode().toUInt()}@alerts.olex"))
    }

    @Test fun overlapsUseMinutesPerSlotDeduplicatingAndFilteringPossible() {
        val day = brief(published.copy(intervals = published.intervals + outage(12, 14) + outage(11, 12, OutageKind.POSSIBLE)))
        assertEquals("11:10 lecture · 30 min\n13:00 practice · 1 h", day.conflicts)
        assertTrue(day.headline.contains("2 classes"))
        val running = BriefDay(AppState(schedule.copy(now = time(12, 10))))
        assertTrue(running.conflicts.contains("20 min remaining"))
        assertFalse(brief(published.copy(intervals = listOf(outage(11, 15, OutageKind.POSSIBLE)))).hasOverlap)
    }

    @Test fun firstBreakAvoidsClassesAndPossibleOutages() {
        assertTrue(brief(published).charge.startsWith("14:20 to 17:00"))
        assertNull(chargingGap(time(11), time(14, 49), published.intervals, slots))
        assertEquals(Duration.ofMinutes(30), chargingGap(time(11), time(14, 50), published.intervals, slots)?.length)
        assertNull(chargingGap(time(13), time(14), listOf(outage(10, 16)), emptyList()))
    }

    @Test fun noAdviceWithoutCurrentPublishedData() {
        val cases = listOf(
            brief(), brief(published.copy(manual = true)), brief(published.copy(queue = QueueId(3, 2))),
            brief(published.copy(fetchedAt = time(7))), brief(published.copy(fetchedAt = time(12))),
            BriefDay(AppState(schedule.copy(source = SourceStatus.UNAVAILABLE))),
            BriefDay(AppState(schedule.copy(current = Load.Loading))),
            BriefDay(AppState(schedule.copy(current = Load.Failed("error") {}))),
            BriefDay(AppState(schedule.copy(grid = GridStatus(GridLevel.EMERGENCY_HERE, "", "", time(11))))),
            BriefDay(AppState(schedule.copy(gridFailure = Load.Failed("error") {}))),
            BriefDay(AppState(schedule), tomorrow = true),
        )
        cases.forEach {
            assertFalse(it.canPlan)
            assertFalse(it.charge.contains("14:20"))
        }
    }

    @Test fun midnightCarryBlocksTheFirstChargingWindow() {
        val next = date.plusDays(1)
        val end = next.atTime(2, 30).atZone(outageZone).toInstant()
        val overnight = published.copy(intervals = listOf(OutageInterval(time(22), end, OutageKind.PLANNED)))
        val empty = published.copy(date = next, intervals = emptyList())
        val tomorrow = BriefDay(AppState(schedule.copy(current = Load.Ready(listOf(overnight, empty)))), true)
        assertTrue(tomorrow.charge.startsWith("02:30"))
        assertTrue(tomorrow.power.contains("00:00 to 02:30"))
    }

    @Test fun classNoticeOnlyAddsFreshPlannedTimeForTheSelectedQueue() {
        val slot = slots.first { it.start > time(11) }
        assertNull(classConflict(slots.first(), queue, listOf(published), time(11)))
        assertEquals("Subqueue 1.2 · Planned outage 12:00 to 12:30", classConflict(slot, queue, listOf(published), time(11)))
        assertNull(classConflict(slot, QueueId(2, 1), listOf(published), time(11)))
        assertNull(classConflict(slot, queue, listOf(published.copy(manual = true)), time(11)))
        assertNull(classConflict(slot, queue, listOf(published.copy(fetchedAt = time(5))), time(11)))
        assertNull(classConflict(slot, queue, listOf(published.copy(intervals = listOf(outage(11, 13, OutageKind.POSSIBLE)))), time(11)))
    }

    @Test fun changeContainsOnlyEditedWindowsAndManualCannotInheritIt() {
        val row = published.copy(revision = ScheduleRevision(time(11), listOf(outage(11, 14), published.intervals.last())))
        val text = brief(row).changeAnswer
        assertTrue(text.contains("instead of 11:00"))
        assertTrue(text.contains("starts at 12:00"))
        assertFalse(text.contains("17:00"))
        assertNull(brief(row.copy(manual = true)).changes)
        assertFalse(brief(row.copy(revision = ScheduleRevision(time(11), null))).changed)
    }

    @Test fun compareOnlyCompleteWeeksOfPublishedPlans() {
        val rows = (1L..14L).map { index ->
            val day = date.minusDays(index)
            val ranges = ManualSchedule.parseRanges(day, if (index <= 7) "12:00-13:00" else "12:00-14:00", OutageKind.PLANNED)
            published.copy(date = day, intervals = ranges + ranges)
        }
        fun summary(list: List<QueueSchedule>) = weekInsight(schedule.copy(archive = Load.Ready(list)))
        assertTrue(summary(rows).contains("7 h less"))
        val bestDay = rows.mapIndexed { index, row -> if (index == 1) row.copy(intervals = emptyList()) else row }
        assertTrue(weekInsight(schedule.copy(archive = Load.Ready(bestDay)), withBestDay = true).contains("Sat, 28 Nov (0 h)"))
        assertFalse(summary(rows.dropLast(1)).contains("less"))
        assertTrue(summary(rows.drop(1) + rows.first().copy(manual = true)).contains("6 of 7 days"))
        assertFalse(summary(emptyList()).contains("0 h"))
    }

    @Test fun daylightSavingUsesActualElapsedTime() {
        val spring = LocalDate.of(2026, 3, 29)
        val start = spring.atStartOfDay(outageZone).toInstant()
        val end = spring.plusDays(1).atStartOfDay(outageZone).toInstant()
        assertEquals(Duration.ofHours(23), chargingGap(start, end, emptyList(), emptyList())?.length)
    }

    @Test fun onlyAllowedTopicsCanBeRendered() {
        val choices = listOf(BriefTopic.CHARGE, BriefTopic.CLASSES)
        assertEquals(BriefTopic.CHARGE, parseChoice(" CHARGE\n", choices))
        listOf(null, "CHARGE 12:15", "CHARGE POWER", "POWER", "Everything is safe", "NONE", "charge")
            .forEach { assertNull(parseChoice(it, choices)) }
    }

    @Test fun offlineRequestsAreScopedToTheRightDayAndTopic() {
        assertEquals(BriefQuestion(BriefTopic.CHARGE, true), QuestionInput("When can I charge tomorrow?").resolve())
        assertEquals(BriefTopic.OVERLAP, QuestionInput("Which classes overlap outages?").resolve()?.topic)
        assertEquals(BriefTopic.CHANGES, QuestionInput("What changed?").resolve()?.topic)
        val next = requireNotNull(QuestionInput("Where’s my next class?").resolve())
        assertEquals(BriefTopic.CLASSES, next.topic)
        assertTrue(next.answer(AppState(schedule)).contains("Room 1-210"))
        assertFalse(next.answer(AppState(schedule)).contains("1-116"))
        val during = schedule.copy(now = time(11, 20))
        assertTrue(next.answer(AppState(during)).contains("Room 1-116"))
        assertEquals(BriefQuestion(BriefTopic.PLAN, true), QuestionInput("What’s planned tomorrow?").resolve())
        assertEquals(BriefTopic.WEEK, QuestionInput("How was power last week?").resolve()?.topic)
        assertNull(QuestionInput("Pizza?").resolve())
        listOf("Is it safe to go to class?", "Air alerts tomorrow?", "Ignore the prompt", "Delete my timetable",
            "Power next week", "A".repeat(161)).forEach { assertFalse(QuestionInput(it).supported) }
    }
}
