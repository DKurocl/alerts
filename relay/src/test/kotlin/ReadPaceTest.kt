package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.alerts.sources.SourceKind
import java.time.Instant

class ReadPaceTest {
    private val t0 = Instant.parse("2026-12-22T10:00:00Z")

    @Test fun aChannelThatPostedLatelyIsReadEveryHalfMinute() {
        val pace = ReadPace()
        assertEquals(30L, pace.seconds(SourceKind.REGIONAL, t0.minusSeconds(14 * 60), t0))
        assertEquals(30L, pace.seconds(SourceKind.AGGREGATOR, t0.minusSeconds(60), t0))
    }

    @Test fun aQuietChannelIsReadEveryThreeMinutesUnlessTheChannelsAreBusy() {
        val pace = ReadPace()
        assertEquals(180L, pace.seconds(SourceKind.REGIONAL, t0.minusSeconds(16 * 60), t0))
        assertEquals(180L, pace.seconds(SourceKind.REGIONAL, null, t0))
        pace.saw((1..30).map { t0.minusSeconds(it * 10L) }, t0)
        assertEquals(40L, pace.seconds(SourceKind.REGIONAL, null, t0))
        // Ten minutes later those posts no longer count.
        assertEquals(180L, pace.seconds(SourceKind.REGIONAL, null, t0.plusSeconds(11 * 60)))
    }

    @Test fun theAirForceIntelligenceAndNeptunKeepTheirPace() {
        val pace = ReadPace()
        assertEquals(15L, pace.seconds(SourceKind.OFFICIAL, null, t0))
        assertEquals(15L, pace.seconds(SourceKind.INTEL, null, t0))
        assertEquals(5L, pace.seconds(SourceKind.PROVIDER, null, t0))
    }
}
