package ua.olex.alerts.sources

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.HomeRecord
import ua.olex.alerts.model.OutlookInput
import ua.olex.alerts.model.RiskBand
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

    @Test fun readsSubqueuesWrittenAsHavingNoCuts() {
        // The page of 2026-12-23 wrote "вимкнень немає" where earlier pages wrote "відключень немає"; the relay stopped reading it.
        val schedule = HoeScheduleParser.parse(fixture("hoe/schedule-2026-12-23.html"))
        assertEquals(java.time.LocalDate.of(2026, 12, 23), schedule.date)
        assertEquals(12, schedule.queues.size)
        assertEquals(emptyList<Any>(), schedule.queues.getValue(QueueId(2, 1)))
        assertEquals(1, schedule.queues.getValue(QueueId(1, 1)).size)
        assertEquals(1, schedule.queues.getValue(QueueId(3, 2)).size)
    }

    @Test fun mergesTheRevisionIntoTheBaseSchedule() {
        val schedule = HoeScheduleParser.parse(fixture("hoe/forecast-update-2026-11-27.html"))
        val queue = schedule.queues.getValue(QueueId(6, 1))
        assertEquals(2, queue.size)
        assertEquals(LocalTime.of(13, 0), queue.first().start.atZone(outageZone).toLocalTime())
        assertEquals(LocalTime.of(17, 0), queue.first().end.atZone(outageZone).toLocalTime())
    }

    @Test fun appliesASameDayRevisionFromItsOwnTime() {
        // 11 December: the base schedule, an addition from 9:40 and a full revision from 11:00, newest first on the page.
        val schedule = HoeScheduleParser.parse(fixture("hoe/forecast-revision-2026-12-11.html"))
        assertEquals(LocalDate.of(2026, 12, 11), schedule.date)
        fun hours(group: Int, sub: Int) = schedule.queues.getValue(QueueId(group, sub)).joinToString("; ") {
            it.start.atZone(outageZone).toLocalTime().toString() + "-" + it.end.atZone(outageZone).toLocalTime().toString().replace("00:00", "24:00")
        }
        assertEquals("00:00-02:00; 12:00-16:00; 19:00-22:00", hours(1, 1))
        assertEquals("08:00-12:00; 14:00-16:00; 22:00-24:00", hours(4, 1))
        assertEquals("08:00-12:00; 16:00-19:00", hours(5, 1))
        assertEquals("10:00-12:00; 15:00-19:00; 22:00-24:00", hours(6, 1))
    }

    @Test fun readsTheLateNightAdditionsAboveTheSchedule() {
        val schedule = HoeScheduleParser.parse(fixture("hoe/schedule-2026-12-01-update.html"))
        assertEquals(LocalDate.of(2026, 12, 1), schedule.date)
        val queue = schedule.queues.getValue(QueueId(4, 1))
        assertEquals(LocalTime.of(2, 0), queue.first().start.atZone(outageZone).toLocalTime())
        assertEquals(LocalTime.of(5, 0), queue.first().end.atZone(outageZone).toLocalTime())
    }

    @Test fun readsEveryDayStackedOnTheCurrentPage() {
        val days = HoeScheduleParser.parseAll(fixture("hoe/page-2026-12-02-three-days.html"))
        assertEquals(listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1)), days.map { it.date }.take(3))
        val tomorrow = days.first().queues.getValue(QueueId(1, 2))
        assertEquals(2, tomorrow.size)
        assertEquals(LocalTime.of(8, 0), tomorrow.first().start.atZone(outageZone).toLocalTime())
        // The additions posted above the first of December belong to that day, not to the next one.
        val first = days.first { it.date == LocalDate.of(2026, 12, 1) }.queues.getValue(QueueId(4, 1))
        assertEquals(LocalTime.of(2, 0), first.first().start.atZone(outageZone).toLocalTime())
    }

    @Test fun readsTheRaionAlertFeed() {
        val feed = KlymenkoParser.parse(fixture("klymenko/statuses-2026-12-02.json"))
        assertEquals(AirAlertState.NO_ALERT_REPORTED, feed.oblasts.getValue("3").state)
        assertEquals(AirAlertState.ACTIVE, feed.oblasts.getValue("28").state)
        assertEquals(AirAlertState.PARTIAL, feed.oblasts.getValue("14").state)
        assertEquals(27, feed.oblasts.size)
        assertEquals(126, feed.raions.size)
        assertEquals(false, feed.raions.getValue("3/Хмельницький район").active)
        assertEquals(true, feed.raions.getValue("28/Покровський район").active)
        assertEquals(java.time.Instant.parse("2026-12-01T20:53:54.558Z"), feed.raions.getValue("9/Синельниківський район").since)
        // Luhansk is an oblast wide alert, so all of its raions count as under it.
        assertEquals(true, feed.raions.getValue("16/Сватівський район").active)
        // Levels as the feed marks them: red near the front, yellow elsewhere, none on a calm raion.
        assertEquals(ua.olex.alerts.model.AirAlertLevel.RED, feed.raions.getValue("22/Харківський район").level)
        assertEquals(ua.olex.alerts.model.AirAlertLevel.YELLOW, feed.raions.getValue("14/Броварський район").level)
        assertEquals(null, feed.raions.getValue("3/Хмельницький район").level)
        assertEquals(ua.olex.alerts.model.AirAlertLevel.YELLOW, feed.oblasts.getValue("31").level)
        assertEquals(ua.olex.alerts.model.AirAlertLevel.RED, feed.raions.getValue("16/Сватівський район").level)
        assertThrows(SourceFormatException::class.java) { KlymenkoParser.parse("{\"states\":{}}") }
        assertThrows(SourceFormatException::class.java) { KlymenkoParser.parse("[]") }
    }

    @Test fun readsTheBundledOutlookModelAndScoresQuietAndBusyMoments() {
        val text = java.io.File("../../apps/alerts/src/main/assets/predictor.json").readText()
        val model = OutlookImport.parse(text)
        assertEquals(4, model.heads.size)
        assertEquals(32, model.remaining(0)?.median)
        val home = "Хмельницький район"
        // Nothing under alert and few alerts lately is calm; neighbours under alert in a busy week is not.
        val calm = model.outlook(home, OutlookInput(emptySet(), 0, 4, HomeRecord(3, 14, 60.0, 900.0)))!!
        val busy = model.outlook(home, OutlookInput(setOf("4", "10"), 3, 15, HomeRecord(28, 100, 60.0, 90.0)))!!
        // The same inputs through scripts/train_model.py's arithmetic: the app and the training must read them alike.
        assertEquals(0.00994, calm.probability, 1e-4)
        assertEquals(0.55074, busy.probability, 1e-4)
        assertEquals(RiskBand.LOW, calm.band)
        assertEquals(RiskBand.RAISED, busy.band)
        assertTrue(busy.reasons.contains("alerts in neighbouring oblasts"))
        // The same map means more when alerts have been frequent here, and a phone without a record starts from the rate the data ended with.
        fun chance(record: HomeRecord) = model.outlook(home, OutlookInput(emptySet(), 1, 8, record))!!.probability
        assertTrue(chance(HomeRecord(28, 100, 60.0, 300.0)) > 2 * chance(HomeRecord(2, 8, 60.0, 300.0)))
        assertEquals(chance(HomeRecord(22, 88, 60.0)), chance(HomeRecord()), 0.005)
        assertThrows(SourceFormatException::class.java) { OutlookImport.parse("{}") }
    }

    @Test fun readsUkrenergoPostsIntoGridFindings() {
        val posts = TelegramParser.parse(fixture("telegram/ukrenergo-2026-12-02.html"))
        assertTrue(posts.size >= 8)
        val events = GridParser.parse(posts)
        val schedule = events.first { it.kind == ua.olex.alerts.model.GridKind.SCHEDULES && it.date == LocalDate.of(2026, 12, 2) }
        assertEquals(0.5, schedule.queuesFrom!!, 0.0); assertEquals(3.5, schedule.queuesTo!!, 0.0)
        val emergency = events.filter { it.kind == ua.olex.alerts.model.GridKind.EMERGENCY }
        assertTrue(emergency.any { "14" in it.regions && "22" in it.regions })
        assertTrue(emergency.any { "15" in it.regions }) // Kirovohrad, written "на Кіровоградщині"
        assertEquals(setOf("14", "31"), OblastText.regionsIn("У Києві та Київській області"))
        assertThrows(SourceFormatException::class.java) { TelegramParser.parse("<html>no posts</html>") }
    }

    @Test fun readsTheAirForceChannelIntoThreatsOnTheMap() {
        val places = java.io.File("../../apps/alerts/src/main/assets/places.txt").readLines().filter { it.isNotBlank() }.map(ua.olex.alerts.model.Place::parse)
        val gazetteer = ua.olex.alerts.model.Gazetteer(places)
        val posts = TelegramParser.parse(fixture("telegram/kpszsu-2026-12-02.html"))
        val threats = posts.mapNotNull { ThreatParser.read(it, gazetteer) }
        assertTrue("most lines are placed, got ${threats.size}", threats.size >= 14)
        // On the map the same target reported again as it moves keeps one mark: the line about the centre of Kyiv gives way to Вишневе.
        val marks = ThreatParser.parse(posts, gazetteer)
        assertTrue(marks.size < threats.size && marks.none { "центру Києва" in it.text } && marks.any { "Вишневого" in it.text })
        fun byText(part: String) = threats.first { part in it.text }
        val brovary = byText("з Чернігівщини на Київщину у напрямку Броварів")
        assertEquals(ua.olex.alerts.model.ThreatType.JET_DRONE, brovary.type)
        assertTrue(brovary.points.first().from && brovary.points.first().uid == "25")
        assertTrue(brovary.points.any { it.name.startsWith("Бровар") && it.lon != null })
        assertTrue(byText("над Черніговом").points.any { it.name.startsWith("Черніг") })
        assertTrue("Kyiv is placed", byText("центру Києва").points.any { it.name.startsWith("Київ") })
        assertEquals(ua.olex.alerts.model.ThreatType.MISSILE, byText("Бандероль").type)
        assertEquals(ua.olex.alerts.model.ThreatType.DRONE, byText("БпЛА на Суми").type)
        assertTrue(byText("БпЛА на Суми").points.any { it.name.startsWith("Сум") })
        // Two hromadas are called Березанська, in Kyiv and in Mykolaiv oblast: the oblast the post names decides.
        val berezanka = ThreatParser.parse(listOf(TgPost("b", java.time.Instant.EPOCH, "Миколаївщина: Реактивний БпЛА курсом на Березанку.")), gazetteer).single()
        assertEquals("17", berezanka.points.first().uid)
        assertTrue(berezanka.points.last().let { it.name.startsWith("Березан") && it.lat!! < 48.0 })
        val berezan = ThreatParser.parse(listOf(TgPost("c", java.time.Instant.EPOCH, "БпЛА на Київщині курсом на Березань.")), gazetteer).single()
        assertTrue(berezan.points.last().lat!! > 50.0)
        // A group reported again as it moves leaves one mark, the newest; a different type near the same place keeps its own.
        val moving = ThreatParser.parse(listOf(
            TgPost("d", java.time.Instant.ofEpochSecond(0), "БпЛА на Сумщині курсом на Конотоп."),
            TgPost("e", java.time.Instant.ofEpochSecond(600), "БпЛА повз Конотоп на Чернігівщину."),
            TgPost("f", java.time.Instant.ofEpochSecond(700), "Ракета курсом на Конотоп."),
        ), gazetteer)
        assertEquals(listOf("e", "f"), moving.map { it.id })
        // A name that only exists far from every oblast the post names is a misreading and is left out.
        assertEquals(null, gazetteer.find("Березанку", setOf("8")))
        // A word that is only a direction or a country is never taken for a place.
        assertTrue(threats.none { t -> t.points.any { it.name.lowercase().startsWith("захід") || it.name.lowercase().startsWith("рос") } })
    }

    @Test fun rejectsChangedOrIncompleteScheduleMarkup() {
        val html = fixture("hoe/schedule-2026-11-30.html")
        listOf(
            html.replace("Підчерга 1.1", "Група 1.1"),
            html.replace("30.11.2026", "31.11.2026"),
            html.replace("Години відсутності електроенергії", "Години"),
            "<html><img src='schedule.png'></html>",
        ).forEach { assertThrows(ScheduleFormatException::class.java) { HoeScheduleParser.parse(it) } }
    }

    @Test fun aRowItCannotReadCostsOnlyThatSubqueue() {
        val html = fixture("hoe/schedule-2026-11-30.html")
        val base = HoeScheduleParser.parse(html)
        val row = Regex("Підчерга (\\d\\.\\d) [^<]*11:00-14:00").find(html)!!
        val queue = QueueId.parse(row.groupValues[1])!!
        val changed = HoeScheduleParser.parse(html.replace(row.value, "Підчерга ${row.groupValues[1]} – уточнюється"))
        // Unknown, not "no outages": the subqueue is left out and named, the other eleven keep their hours.
        assertTrue(queue !in changed.queues)
        assertEquals(setOf(queue), changed.unreadable)
        assertEquals(base.queues - queue, changed.queues)
    }

    @Test fun anyWordingThatDeniesCutsReadsAsNoOutages() {
        val html = fixture("hoe/schedule-2026-12-23.html")
        for (words in listOf("вимкнень не передбачено", "знеструмлень немає", "без відключень", "відключення відсутні")) {
            val day = HoeScheduleParser.parse(html.replace("вимкнень немає", words))
            assertEquals(emptyList<Any>(), day.queues.getValue(QueueId(2, 1)))
            assertEquals(emptySet<QueueId>(), day.unreadable)
        }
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
        assertEquals("1", HoeAddressParser.parseHouses(fixture("hoe/houses-heroiv-maidanu.json")).first())
    }

    @Test fun readsEverySubqueueOfOneBuilding() {
        assertEquals(listOf(QueueId(3, 1), QueueId(6, 1), QueueId(6, 2)), HoeAddressParser.parseQueues(fixture("hoe/shutdown-queues-multiple.html")).queues)
        assertThrows(SourceFormatException::class.java) { HoeAddressParser.parseQueues("<div>Помилка</div>") }
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader.getResource(name)) { "Missing fixture $name" }.readText()

    /** Texts of the Air Force channel of 2026-12-04, as it worded them. */
    private fun live(text: String): ua.olex.alerts.model.Threat? {
        val places = java.io.File("../../apps/alerts/src/main/assets/places.txt").readLines().filter { it.isNotBlank() }.map(ua.olex.alerts.model.Place::parse)
        return ThreatParser.read(TgPost("kpszsu/1", java.time.Instant.parse("2026-12-04T12:00:00Z"), text), ua.olex.alerts.model.Gazetteer(places))
    }

    @Test fun readsGuidedBombPostsInEveryWording() {
        for (text in listOf("💣 КАБи на Запорізьку область!", "💣 КАБи на Донеччину", "💣 КАБи на м.Запоріжжя", "💣 КАБ на Харківщину (Великий Бурлук).")) {
            assertEquals(text, ua.olex.alerts.model.ThreatType.BOMB, live(text)?.type)
        }
        // A rocket emoji on a post about guided bombs does not make it a missile.
        assertEquals(ua.olex.alerts.model.ThreatType.BOMB, live("🚀Пуски керованих авіаційних бомб ворожою тактичною авіацією на Дніпропетровщину (Синельниківський район)")?.type)
    }

    @Test fun skipsTheMorningSummaryOfWhatWasShotDown() {
        assertNull(live("⚡️ ЗБИТО/ПОДАВЛЕНО 44 ВОРОЖІ БПЛА\n➖➖➖\nУ ніч на 04 грудня противник атакував 71 ударним БпЛА типу Shahed. Збито над Вороніжем, Кримківською, Гвардійською."))
    }

    @Test fun readsTheSideOfAnOblastAndAHeadingWrittenAfterTheWord() {
        val north = live("🏍 Реактивний БпЛА на півночі Чернігівщини, курс вздовж кордону з Білоруссю")!!
        assertEquals(0.0, north.points.single().side!!, 0.0)
        assertEquals(90.0, live("💣 КАБи на схід Харківщини!")!!.points.single().side!!, 0.0)
        assertEquals(270.0, live("🏍 Одещина: Реактивний БпЛА повз Чигирин, курс західний.")!!.heading!!, 0.0)
        assertEquals(225.0, live("🏍 Реактивний БпЛА повз Балаклію на Харківщині, курс південно західний.")!!.heading!!, 0.0)
    }

    @Test fun twoTownsWithASlashAreOneTarget() {
        val t = live("🏍 Київщина: Реактивний БпЛА курсом на Обухів/Узин.")!!
        assertEquals(2, t.points.size)
        assertTrue(t.points.last().name.contains("/"))
    }
}
