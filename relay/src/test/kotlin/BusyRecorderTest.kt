package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.sources.TgPost
import java.nio.file.Files
import java.time.Instant
import java.util.zip.GZIPInputStream

class BusyRecorderTest {
    private val t0 = Instant.parse("2026-12-22T00:00:00Z")

    @Test fun recordsOnlyABusySpellAndPacksItWhenItEnds() {
        val dir = Files.createTempDirectory("busy").toFile()
        val busy = BusyRecorder(dir)
        busy.update(9, t0)
        busy.channel("quiet", listOf(TgPost("quiet/1", t0, "nothing yet")), t0)
        assertFalse(busy.recording)
        busy.update(BusyRecorder.START, t0.plusSeconds(60))
        assertTrue(busy.recording)
        busy.channel("kpszsu", listOf(TgPost("kpszsu/2", t0.plusSeconds(50), "post")), t0.plusSeconds(70))
        busy.neptun("{\"threats\":[]}", t0.plusSeconds(75))
        // A dip under the start line does not stop it; an hour under the stop line does.
        busy.update(12, t0.plusSeconds(600))
        busy.update(5, t0.plusSeconds(1200))
        busy.update(5, t0.plusSeconds(1200 + 3540))
        assertTrue(busy.recording)
        busy.update(5, t0.plusSeconds(1200 + 3600))
        assertFalse(busy.recording)
        val packed = dir.listFiles()!!.single()
        assertEquals("busy-20261222-0001.jsonl.gz", packed.name)
        val lines = GZIPInputStream(packed.inputStream()).bufferedReader().readLines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("\"c\":\"kpszsu\""))
        assertTrue(lines[1].contains("\"n\""))
    }
}
