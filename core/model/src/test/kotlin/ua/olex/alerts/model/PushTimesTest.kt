package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushTimesTest {
    private val t = 1_766_500_000_000L
    private fun test(at: Long, n: Int, sent: Long, screen: Int = 0, asleep: Int = 0) =
        "R $at kind=test n=$n sent=$sent accepted=${sent + 90} asked=1 priority=1 screen=$screen asleep=$asleep"

    @Test fun theWayOfAPushIsCountedByNetworkTimeNotByThePhonesClock() {
        // The phone is 5 s slow: by its own clock the push arrived before it was sent.
        val report = PushReport.of("""
            S $t work 40
            ${test(t, 1, t + 4_200)}
            S $t read 900
            S $t shown 950
            S $t clock 1200 ahead=5000 error=30
            S $t read 11000
        """.trimIndent())
        val trace = report.traces.single()
        assertEquals(ClockCheck(5000, 30), trace.clock)
        assertEquals("the first read counts, not a later one", 900L, trace.stages[PushTrace.READ])
        assertEquals(800L + 950, trace.toNotice)
    }

    @Test fun aPushWithoutItsOwnClockCheckBorrowsOneFromTheSameHours() {
        val near = t + 3_600_000
        val far = t + 24 * 3_600_000
        val report = PushReport.of(listOf(test(t, 1, t - 500), "S $t shown 300", "S $t clock 400 ahead=100 error=20",
            test(near, 2, near - 500), "S $near shown 300", test(far, 3, far - 500), "S $far shown 300").joinToString("\n"))
        assertEquals(listOf(900L, 900L, null), report.traces.map { it.toNotice })
        assertEquals(PushSpan(2, 900, 900), report.spans()[PushMoment.SCREEN_OFF])
    }

    @Test fun theScreenAndDeepSleepAreCountedApart() {
        val lines = listOf(1_000L to (1 to 0), 3_000L to (1 to 0), 9_000L to (0 to 1), 2_000L to (1 to 0)).flatMapIndexed { i, (took, state) ->
            val at = t + i * 600_000L
            listOf(test(at, i + 1, at - took, state.first, state.second), "S $at shown 0", "S $at clock 5 ahead=0 error=10")
        }
        assertEquals(mapOf(PushMoment.SCREEN_ON to PushSpan(3, 2_000, 3_000), PushMoment.ASLEEP to PushSpan(1, 9_000, 9_000)),
            PushReport.of(lines.joinToString("\n")).spans())
    }

    @Test fun gapsInTheNumbersAreMissedPushesOnlyWithinOneTestAndOneCount() {
        val log = listOf(test(t, 3, t), "T ${t + 1} on", test(t + 10, 9, t + 9), test(t + 40, 12, t + 20), test(t + 30, 10, t + 15),
            test(t + 35, 10, t + 15), test(t + 50, 1, t + 45), test(t + 60, 2, t + 55), "T ${t + 70} off")
        val report = PushReport.of(log.joinToString("\n"))
        assertEquals(5, report.testsArrived)
        assertEquals("only 11: the relay began again at 1", 1, report.testsMissed)
    }

    @Test fun aLoweredPriorityIsSeenAndACutLineIsNoTrouble() {
        val report = PushReport.of("R $t kind=civil detected=${t - 3000} sent=${t - 1000} asked=1 priority=2 screen=0\nR 12x\nS $t\nS $t wor\n\nR ${t + 1} kind=civil asked=1 priority=1\nS ${t + 1} sho")
        assertEquals(listOf(true, false), report.traces.map { it.lowered })
        assertTrue(report.traces.none { it.test })
        assertFalse(report.traces.first().screenOn)
        assertTrue(report.spans().isEmpty())
    }
}
