package ua.olex.alerts.relay

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.RelayTargets
import java.io.File
import java.time.Instant
import java.util.zip.GZIPInputStream

class NeptunTest {
    private val at = Instant.parse("2026-01-01T10:00:00Z")
    private fun row(id: String, fields: String) =
        """{"id":"$id","locality":"Example","lat":34.0,"lon":-121.0,"updatedAt":"$at","status":"active",$fields}"""
    private fun snapshot(vararg rows: String, stamp: Instant = at) = Neptun.snapshot(
        """{"serverTime":"$stamp","threats":[${rows.joinToString()}]}""", at)

    @Test fun providerAndIdentitiesSurviveIncludingAnUnclassifiedItem() {
        val a = row("one", """"type":"fpv","count":3,"heading":null""")
        val b = row("two", """"type":"future","heading":null""")
        val feed = RelayTargets.parse(snapshot(a, b, a).toString())
        assertTrue(feed.neptun)
        assertEquals(at, feed.generated)
        assertEquals(listOf(ThreatType.FPV, ThreatType.UNCLASSIFIED), feed.threats.map { it.type })
        assertEquals(3, feed.threats.first().relay?.count)
        assertNull(feed.threats.first().heading)
    }

    @Test fun nonLocationsHaveNoPointAndCannotTriggerNearbyPush() {
        val rows = listOf("areaOnly", "advisory", "destination").map {
            row(it, """"type":"uav","$it":true,"confidenceLevel":"high","heading":42""")
        }
        val feed = snapshot(*rows.toTypedArray())
        val parsed = RelayTargets.parse(feed.toString())
        assertEquals(3, parsed.threats.size)
        assertTrue(parsed.threats.all { it.points.single().lat == null && it.heading == null })
        assertTrue(feed.getAsJsonArray("targets").all { it.asJsonObject.get("region").asBoolean })
        assertTrue(parsed.threats[1].relay!!.advisory)
    }

    @Test fun expiredFailuresAndGenuineEmptyAreDistinct() {
        assertEquals(0, snapshot().getAsJsonArray("targets").size())
        assertEquals(0, snapshot(row("id", """"type":"kab"""").replace("active", "resolved")).getAsJsonArray("targets").size())
        assertTrue(runCatching { snapshot(stamp = at.minusSeconds(130)) }.isFailure)
        assertTrue(runCatching { Neptun.snapshot("{}", at) }.isFailure)
    }

    @Test fun archiveKeepsOldFramesAndDoesNotReplayACachedResponseTwice() {
        val file = File.createTempFile("neptun-test", ".gz").apply { deleteOnExit(); delete() }
        ReplayRecord(file, at).record(at.minusSeconds(90), emptyList())
        val targets = snapshot(row("id", """"type":"recon","areaOnly":true""")).getAsJsonArray("targets")
        ReplayRecord(file, at).recordPublic(at, targets)
        ReplayRecord(file, at).recordPublic(at.plusSeconds(5), targets)
        val data = GZIPInputStream(file.inputStream()).bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        assertEquals(2, data.get("version").asInt)
        assertEquals(2, data.getAsJsonArray("frames").size())
        val item = data.getAsJsonArray("frames")[1].asJsonArray[1].asJsonArray[0].asJsonArray
        assertEquals("NEPTUN", item[9].asString)
        assertTrue(item[1].isJsonNull && item[2].isJsonNull)
    }
}
