package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OwnHistoryTest {
    private val minute = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test fun anAlertOpensAtTheFeedsStartAndClosesAtTheFirstClearPoll() {
        val h = OwnHistory().update(t0 + 5 * minute, active = true, since = t0).update(t0 + 40 * minute, active = false, since = null)
        assertEquals(listOf(OwnHistory.Span(t0, t0 + 40 * minute)), h.spans)
    }

    @Test fun polesInsideTheSameAlertChangeNothing() {
        val h = OwnHistory().update(t0, active = true, since = t0)
        assertSame(h, h.update(t0 + minute, active = true, since = t0))
    }

    @Test fun anEarlierStartFromTheFeedReplacesTheLaterOneThatNoticedIt() {
        val h = OwnHistory().update(t0 + 10 * minute, active = true, since = null).update(t0 + 11 * minute, active = true, since = t0 + 2 * minute)
        assertEquals(t0 + 2 * minute, h.spans.single().start)
    }

    @Test fun aCalmPollWithNothingOpenChangesNothing() {
        val h = OwnHistory()
        assertSame(h, h.update(t0, active = false, since = null))
    }

    @Test fun aFeedStartFromADayAgoIsNotTrustedForANewSpan() {
        val h = OwnHistory().update(t0, active = true, since = t0 - 2 * 24 * 60 * minute)
        assertEquals(t0, h.spans.single().start)
    }

    @Test fun itSurvivesBeingSavedAndRead() {
        val h = OwnHistory().update(t0, active = true, since = t0).update(t0 + minute, active = false, since = null).update(t0 + 90 * minute, active = true, since = t0 + 80 * minute)
        assertEquals(h, OwnHistory.decode(h.encode()))
        assertNull(OwnHistory.decode(h.encode()).spans.last().end)
    }

    @Test fun periodsCarryTheOblastAndRaion() {
        val p = OwnHistory().update(t0, active = true, since = t0).periods("3", "3/Хмельницький район").single()
        assertEquals("3", p.oblastUid); assertEquals("3/Хмельницький район", p.locationUid)
    }
}
