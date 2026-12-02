package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryLogTest {
    private val min = 60_000L
    private fun sample(minute: Int, uah: Long, mode: String = "LIVE", plugged: Boolean = false, interactive: Boolean = false, pct: Int = 80) =
        BatterySample(minute * min, uah, pct, mode, plugged, interactive)

    @Test fun anIdleStretchGivesTheMilliampsPerHour() {
        // Three hours, every 5 minutes, 40 000 uAh used per hour: 40 mA.
        var log = BatteryLog()
        for (i in 0..36) log = log.add(sample(i * 5, 3_000_000 - i * 5 * 40_000L / 60, pct = 80 - i / 12))
        val drain = log.drains().getValue("LIVE")
        assertEquals(3.0, drain.hours, 1e-9); assertEquals(40.0, drain.milliAmps, 0.5)
    }

    @Test fun chargingUseAndModeChangesDoNotCount() {
        var log = BatteryLog()
        for (i in 0..30) log = log.add(sample(i * 5, 3_000_000 - i * 3_000L, plugged = i % 2 == 0))
        assertNull(log.drains()["LIVE"])
        log = BatteryLog()
        for (i in 0..30) log = log.add(sample(i * 5, 3_000_000 - i * 3_000L, interactive = true))
        assertNull(log.drains()["LIVE"])
        log = BatteryLog()
        for (i in 0..30) log = log.add(sample(i * 5, 3_000_000 - i * 3_000L, mode = if (i % 2 == 0) "LIVE" else "SAVER"))
        assertEquals(emptyMap<String, Drain>(), log.drains())
    }

    @Test fun twoModesAreMeasuredSeparatelyAndLongGapsAreSkipped() {
        var log = BatteryLog()
        for (i in 0..30) log = log.add(sample(i * 5, 3_000_000 - i * 5 * 30_000L / 60, "LIVE"))
        for (i in 0..30) log = log.add(sample(1_000 + i * 5, 2_500_000 - i * 5 * 20_000L / 60, "SAVER"))
        val d = log.drains()
        assertEquals(30.0, d.getValue("LIVE").milliAmps, 0.5); assertEquals(20.0, d.getValue("SAVER").milliAmps, 0.5)
    }
}
