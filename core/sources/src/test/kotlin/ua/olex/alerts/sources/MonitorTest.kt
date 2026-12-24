package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.position
import java.io.File
import java.time.Instant

/** Lines as the monitoring channels wrote them on the night of 2026-12-11, and what the relay makes of them. */
class MonitorTest {
    @Test fun countsMustBelongToTheGroupRatherThanTheTimeOrDistance() {
        val examples = mapOf(
            "19:55 БпЛА" to null, "18.12 БпЛА" to null, "14 км, БпЛА" to null, "через п'ять хвилин БпЛА" to null,
            "23:06 2х БпЛА" to 2, "18.12.2026 3 БпЛА" to 3, "11:23, 6 реактивних" to 6,
            "2 Герань-5" to 2, "Герань-5 БпЛА" to null, "2х" to 2, "дві турби" to 2,
            "2-3 БпЛА" to null, "21/12 3 БпЛА" to 3, "18:45 4×" to 4,
        )
        examples.forEach { (line, expected) -> assertEquals(line, expected, MonitorParser.countOf(line)) }
    }

    private val places = Gazetteer(File("../../apps/alerts/src/main/assets/places.txt").readLines().filter { it.isNotBlank() }.map(Place::parse))
    private val villages = Gazetteer(File("../../relay/src/main/resources/villages.txt").readLines().filter { it.isNotBlank() }.map(Place::parse))
    private val t0 = Instant.parse("2026-12-11T00:30:00Z")
    private val regional = MonitorChannel("RadarChernihiv", SourceKind.REGIONAL, setOf("25"))
    private val intel = MonitorChannel("Ukrainian_Intelligence", SourceKind.INTEL)
    private val aggregator = MonitorChannel("sectorv666", SourceKind.AGGREGATOR)

    private fun read(text: String, channel: MonitorChannel = intel, at: Instant = t0, id: String = channel.name + "/1") =
        MonitorParser.read(TgPost(id, at, text), channel, places, villages = villages)

    @Test fun aWordMadeFromATownsNameIsNotThatTown() {
        val khm = MonitorChannel("khmlv", SourceKind.REGIONAL, setOf("3"))
        // khmlv/42764, 2026-12-21: a news post that the relay drew as a jet drone at Khmelnytskyi.
        assertTrue(read("Хмельничанка просить прибрати рекламні банери з «Плази» в центрі міста", khm).isEmpty())
        assertTrue(read("Також Сумчанам з 36 бригади морської піхоти потрібна допомога", regional).isEmpty())
        // The hromada's and raion's own adjectives and the town itself still read.
        assertEquals("Хмельницький", read("Реактивний на Хмельницький", khm).single().threat.points.single().name)
        assertEquals(1, read("Реактивний в Нікопольському районі", aggregator).size)
        assertEquals(1, read("Реактив на Нікопольщині", aggregator).size)
    }

    @Test fun readsCountKindAndPlaceOfEachTarget() {
        val r = read("Чернігівщина: 5 реактивних на Славутич\nЖитомирщина: реактивний на Коростень")
        assertEquals(2, r.size)
        assertEquals(ThreatType.JET_DRONE, r[0].type)
        assertEquals(5, r[0].count)
        assertEquals("Славутич", r[0].threat.position()?.name)
        assertEquals(PointRole.TO, r[0].threat.position()?.role)
        assertEquals("Коростень", r[1].threat.position()?.name)
        assertNull(r[1].count)
    }

    @Test fun readsSlangRussianAndVillages() {
        assertEquals(ThreatType.JET_DRONE, read("Реактив від Новокиївки на Томаківку", MonitorChannel("eyes_everywhere_ua", SourceKind.REGIONAL, setOf("12"))).single().type)
        assertEquals(ThreatType.JET_DRONE, read("⚠️2 Герань-5 з Рівненщини на Львів!").single().type)
        // A village the town list lacks, after "на"; not the town Хорол that only shares its first letters.
        assertEquals("Хоробичі", read("Пролітає на Хоробичі", regional).single().threat.position()?.name)
        // On a Chernihiv channel "Хмільниці" is the village there, not the town Хмільник in Vinnytsia oblast.
        assertEquals("25", read("реактивний пролітає район Хмільниці на Пакуль", MonitorChannel("Northern_Sich_ukr", SourceKind.REGIONAL, setOf("14", "25"))).single().threat.points.first().oblast)
        // "Черкасскую Лозовую" is a village near Kharkiv, not Cherkasy oblast.
        assertTrue(read("❗на Дементиевку, Черкасскую Лозовую", MonitorChannel("Nablydatel_Dozor", SourceKind.REGIONAL, setOf("22"))).none { r -> r.threat.points.any { it.uid == "24" } })
        val bombs = read("❗❗ БОМБЫ курсом на Казачью Лопань, Слатино", MonitorChannel("Nablydatel_Dozor", SourceKind.REGIONAL, setOf("22")))
        assertEquals(ThreatType.BOMB, bombs.first().type)
        assertEquals("Казачья Лопань", bombs.first().threat.position()?.name)
    }

    @Test fun anArrowHeadsThere() {
        val r = read("✈️Житомирщина:\n→Народичі/Овруч (2х);\n→Олевськ/Рівненщина.", aggregator)
        assertEquals(2, r.size)
        assertEquals(2, r[0].count)
        assertEquals(PointRole.TO, r[1].threat.position()?.role)
        assertEquals("Олевськ", r[1].threat.position()?.name)
    }

    @Test fun leavesOutWhatIsNotATarget() {
        assertTrue(read("🔴 Чернігівський район (Чернігівська обл.)\nЧервоний рівень тривоги. Прямуйте в укриття!").isEmpty())
        assertTrue(read("⚪️Відбій загрози застосування балістичного озброєння").isEmpty())
        assertTrue(read("Кривий Ріг та Криворіжжя локаційно чисто 📡.").isEmpty())
        // "15 хв" is minutes, not fifteen drones.
        assertNull(read("15 хв до Шостки йому, може довернути", MonitorChannel("monitoring_shostka", SourceKind.REGIONAL, setOf("20"))).firstOrNull()?.count)
    }

    @Test fun aLineWithoutAKindTakesTheChannelsLastOne() {
        val posts = listOf(TgPost("zaborzp/1", t0, "🚧✈️🚀Реактив на Хортицький"), TgPost("zaborzp/2", t0.plusSeconds(60), "Далі на Дніпрорудне"))
        val r = MonitorParser.readAll(posts, MonitorChannel("zaborzp", SourceKind.REGIONAL, setOf("12")), places, villages)
        assertEquals(ThreatType.JET_DRONE, r.last().type)
    }

    @Test fun foldsReportsIntoTargetsAndCountsCopiesOnce() {
        val tracker = Tracker(places)
        // The same target from an intelligence channel and a regional one, in their own words.
        read("5 реактивних на Славутич").forEach(tracker::add)
        read("2х реактивні повз Славутич", regional, t0.plusSeconds(60)).forEach(tracker::add)
        // An aggregator repeating the intelligence channel's line word for word adds nothing.
        read("5 реактивних на Славутич", aggregator, t0.plusSeconds(90), "sectorv666/9").forEach(tracker::add)
        val targets = tracker.snapshot(t0.plusSeconds(120))
        assertEquals(1, targets.size)
        assertEquals(listOf("RadarChernihiv", "Ukrainian_Intelligence"), targets.single().sources)
        assertEquals(FusedConfidence.HIGH, targets.single().confidence())
    }

    @Test fun aTargetKeepsItsRouteAndALateChannelOnlyConfirmsIt() {
        val tracker = Tracker(places)
        // Brovary, then Baryshivka, then Yahotyn: one jet drone flying east, reported by two channels.
        read("Реактивний повз Бровари курсом на Баришівку", at = t0, id = "Ukrainian_Intelligence/1").forEach(tracker::add)
        read("Реактивний повз Баришівку на Яготин", at = t0.plusSeconds(300), id = "Ukrainian_Intelligence/2").forEach(tracker::add)
        // A channel a step behind still puts it at Brovary: that is the same target, not a second one, and it does not go back.
        read("Реактивний біля Броварів", MonitorChannel("kyiv_airdef", SourceKind.REGIONAL, setOf("14", "31")), t0.plusSeconds(360), "kyiv_airdef/7").forEach(tracker::add)
        val targets = tracker.snapshot(t0.plusSeconds(400))
        assertEquals(1, targets.size)
        val target = targets.single()
        assertEquals("Баришівка", target.place)
        assertTrue(target.trail.size >= 2)
        assertEquals(listOf("Ukrainian_Intelligence", "kyiv_airdef"), target.sources)
        assertEquals(1, tracker.stats.created)
    }

    @Test fun headingToWhereItAlreadyIsIsTheSameTarget() {
        val tracker = Tracker(places)
        read("Реактивний у районі Городні", regional, t0, "RadarChernihiv/1").forEach(tracker::add)
        read("Реактивний на Городню", MonitorChannel("Northern_Sich_ukr", SourceKind.REGIONAL, setOf("14", "25")), t0.plusSeconds(90), "Northern_Sich_ukr/3").forEach(tracker::add)
        assertEquals(1, tracker.snapshot(t0.plusSeconds(120)).size)
    }

    @Test fun twoGroupsThatComeTogetherFlyAsOneWithBothCounted() {
        val tracker = Tracker(places)
        // One list names two groups 21 km apart, both heading for Kozelets: two targets at first, one group of three once they meet.
        read("2х реактивні біля Ніжина курсом на Козелець\n1х реактивний біля Носівки курсом на Козелець", regional, t0, "RadarChernihiv/1").forEach(tracker::add)
        assertEquals(2, tracker.snapshot(t0.plusSeconds(10)).size)
        val joined = tracker.snapshot(t0.plusSeconds(300))
        assertEquals(1, joined.size)
        assertEquals(3, joined.single().count)
    }

    @Test fun twoGroupsFlyingApartStayTwo() {
        val tracker = Tracker(places)
        read("Реактивний біля Ніжина курсом на Козелець\nРеактивний біля Носівки курсом на Прилуки", regional, t0, "RadarChernihiv/1").forEach(tracker::add)
        assertEquals(2, tracker.snapshot(t0.plusSeconds(300)).size)
    }

    @Test fun twoLinesOfOnePostAreTwoTargets() {
        val tracker = Tracker(places)
        read("Станом на 02:30:\n- 1х реактивний на Петруші\n- 1х реактивний на Клубівку", regional).forEach(tracker::add)
        assertEquals(2, tracker.snapshot(t0.plusSeconds(30)).size)
    }

    @Test fun theAirForcesAllClearEndsItsKind() {
        val tracker = Tracker(places)
        read("2 реактивних на Кропивницький").forEach(tracker::add)
        ThreatParser.standDowns(listOf(TgPost("kpszsu/9", t0.plusSeconds(60), "Відбій загрози БпЛА"))).forEach(tracker::standDown)
        assertTrue(tracker.snapshot(t0.plusSeconds(90)).isEmpty())
    }

    @Test fun anAggregatorAloneIsNotShownAndATargetExpires() {
        val tracker = Tracker(places)
        read("2 реактивних на Кропивницький", aggregator).forEach(tracker::add)
        assertTrue(tracker.snapshot(t0.plusSeconds(30)).isEmpty())
        read("2 реактивних на Кропивницький").forEach(tracker::add)
        assertEquals(1, tracker.snapshot(t0.plusSeconds(30)).size)
        assertTrue(tracker.snapshot(t0.plusSeconds(25 * 60)).isEmpty())
    }

    @Test fun theEnemyIsNotVorokhta() {
        // vanek_nikolaev, 2026-12-23 16:52: a post about an assault near Novodanylivka that the map put in the Carpathians.
        val r = read("Ворог пішов на механізований штурм у напрямку Новоданилівки на Оріхівському відтинку", regional)
        assertTrue(r.none { report -> report.threat.points.any { it.name == "Ворохта" } })
    }

    @Test fun oneChannelThatNamesNoKindIsNotDrawn() {
        val tracker = Tracker(places)
        // A news post: no kind, one channel. It stays in the list as a hint, not a mark.
        read("Завтра у Ніжині на 1 градус тепліше, на вулицях до обіду дощ", regional).forEach(tracker::add)
        tracker.snapshot(t0.plusSeconds(30)).forEach { assertEquals(FusedConfidence.LOW, it.confidence()) }
        // A second channel shows it.
        read("Повз Ніжин на захід", MonitorChannel("ne_rodina", SourceKind.REGIONAL, setOf("25")), t0.plusSeconds(60)).forEach(tracker::add)
        assertTrue(tracker.snapshot(t0.plusSeconds(90)).any { it.confidence() != FusedConfidence.LOW })
    }
    @Test fun thePlaneEmojiAloneIsADroneAndAviationIsNamed() {
        // povitryanatrivogaaa, 2026-12-23 16:54: its lists of drone routes carry a plane emoji and no word of the kind.
        assertEquals(ThreatType.DRONE, read("✈️Житомирщина:\n→Романів/Хмельниччина;\n→Довбиш/Хмельниччина.", aggregator).first().type)
        assertEquals(ThreatType.DRONE, ThreatParser.typeOf("Калинівка✈️", "калинівка✈️"))
        assertEquals(ThreatType.AIRCRAFT, ThreatParser.typeOf("‼️✈️Загроза вильоту стратавіа Ту-95", "‼️✈️загроза вильоту стратавіа ту-95"))
    }

}
