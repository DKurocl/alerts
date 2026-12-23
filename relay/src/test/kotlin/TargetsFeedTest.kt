package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.MonitorParser
import ua.olex.alerts.sources.RelayTargets
import ua.olex.alerts.sources.TgPost
import ua.olex.alerts.sources.Tracker
import java.io.File
import java.time.Instant

/** What the relay writes is what the phone reads: targets.json from the tracker, back through [RelayTargets]. */
class TargetsFeedTest {
    @Test fun outageFingerprintsMoveOnlyWhenTheScheduleOrTheFindingsDo() {
        val html = File("../testdata/hoe/page-2026-12-02-three-days.html").readText()
        val days = ua.olex.alerts.sources.HoeScheduleParser.parseAll(html)
        val a = OutageWatch.scheduleFingerprint(days)
        assertEquals(a, OutageWatch.scheduleFingerprint(days.reversed()))
        val changed = days.first().let { d -> d.copy(queues = d.queues.mapValues { (_, v) -> v.drop(1) }) }
        assertTrue(a != OutageWatch.scheduleFingerprint(listOf(changed) + days.drop(1)))
        val posts = ua.olex.alerts.sources.TelegramParser.parse(File("../testdata/telegram/ukrenergo-2026-12-02.html").readText())
        val events = ua.olex.alerts.sources.GridParser.parse(posts)
        assertEquals(OutageWatch.gridFingerprint(events), OutageWatch.gridFingerprint(events.shuffled()))
        val newest = events.maxBy { it.at }
        assertTrue(OutageWatch.gridFingerprint(events) != OutageWatch.gridFingerprint(events - newest))
        // An old finding leaving the window is not news.
        val oldest = events.minBy { it.at }
        assertEquals(OutageWatch.gridFingerprint(events), OutageWatch.gridFingerprint(events - oldest))
    }

    @Test fun theFeedSaysHowTelegramServesTheRelayAndThePhoneIgnoresIt() {
        val now = Instant.parse("2026-12-23T18:00:00Z")
        val served = telegram(listOf(null, 429, 403, 500, null), now.minusSeconds(30))
        val text = json(emptyList(), 5, 2, now, telegram = served)
        val part = com.google.gson.JsonParser.parseString(text).asJsonObject.getAsJsonObject("telegram")
        assertEquals("a server error is not a refusal", 2, part.get("refused").asInt)
        assertEquals(now.minusSeconds(30).toEpochMilli(), part.get("newest").asLong)
        assertEquals(2, RelayTargets.parse(text).answering)
        assertTrue(!telegram(emptyList(), null).has("newest"))
    }

    @Test fun aRestartKeepsTheDaysReplay() {
        val file = File.createTempFile("targets-day", ".json.gz").also { it.deleteOnExit() }
        file.delete()
        val start = Instant.parse("2026-12-11T00:00:00Z")
        val first = ReplayRecord(file, start)
        for (minute in 0L..2L) first.record(start.plusSeconds(minute * 60), emptyList())
        assertEquals(3, ReplayRecord(file, start.plusSeconds(600)).size)
        // A day later only what is younger than 24 hours comes back.
        assertEquals(1, ReplayRecord(file, start.plusSeconds(86_400L + 90)).size)
        file.writeText("not gzip")
        assertEquals(0, ReplayRecord(file, start).size)
    }

    @Test fun theFeedCarriesKindCountPlaceAndSources() {
        val places = Gazetteer(File("../apps/alerts/src/main/assets/places.txt").readLines().filter { it.isNotBlank() }.map(Place::parse))
        val channels = monitorChannels().associateBy { it.name }
        val at = Instant.parse("2026-12-11T00:30:00Z")
        val tracker = Tracker(places)
        MonitorParser.read(TgPost("Ukrainian_Intelligence/1", at, "Чернігівщина: 5 реактивних на Славутич"), channels.getValue("Ukrainian_Intelligence"), places).forEach(tracker::add)
        MonitorParser.read(TgPost("kpszsu/2", at.plusSeconds(30), "🏍 Реактивні БпЛА на Славутич"), channels.getValue("kpszsu"), places).forEach(tracker::add)
        val feed = RelayTargets.parse(json(tracker.snapshot(at.plusSeconds(60)), 87, 80, at.plusSeconds(60)))
        assertEquals(80, feed.answering)
        val target = feed.threats.single()
        assertEquals(ThreatType.JET_DRONE, target.type)
        assertEquals(5, target.relay?.count)
        assertEquals(listOf("Ukrainian_Intelligence", "kpszsu"), target.relay?.sources)
        assertEquals(Confidence.CONFIRMED, target.relay?.confidence)
        assertTrue(target.relay?.official == true)
        assertEquals("Славутич", target.points.first().name)
        val archive = File.createTempFile("feed-scope", ".json.gz").also { it.deleteOnExit() }
        archive.delete()
        ReplayRecord(archive, at).record(at.plusSeconds(60), tracker.snapshot(at.plusSeconds(60)))
        val frame = java.util.zip.GZIPInputStream(archive.inputStream()).bufferedReader().use {
            com.google.gson.JsonParser.parseReader(it).asJsonObject.getAsJsonArray("frames")[0].asJsonArray
        }
        val row = frame[1].asJsonArray[0].asJsonArray
        assertEquals("Славутич", row[6].asString)
        assertEquals("toward", row[7].asString)
        assertEquals(false, row[8].asBoolean)
    }

    @Test fun everyListedChannelHasAKnownKindAndOblasts() {
        val channels = monitorChannels()
        assertTrue(channels.size >= 80)
        val uids = setOf("3", "4", "5", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "31")
        channels.forEach { c -> assertTrue(c.name, c.oblasts.all { it in uids }) }
    }
}
