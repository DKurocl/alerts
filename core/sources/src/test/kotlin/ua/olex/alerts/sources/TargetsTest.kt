package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.model.AlertCause
import ua.olex.alerts.model.AlertDetail
import ua.olex.alerts.model.AlertKind
import ua.olex.alerts.model.AlertLocations
import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.Cover
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.LocationKind
import ua.olex.alerts.model.Place
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.TargetRules
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.model.approaching
import ua.olex.alerts.model.destination
import ua.olex.alerts.model.position
import java.io.File
import java.time.Duration
import java.time.Instant

class TargetsTest {
    private val gazetteer by lazy {
        Gazetteer(File("../../apps/alerts/src/main/assets/places.txt").readLines().filter { it.isNotBlank() }.map(ua.olex.alerts.model.Place::parse))
    }
    private val locations by lazy { AlertLocations.parse(File("../../apps/alerts/src/main/assets/regions.txt").readText()) }
    private val at = Instant.parse("2026-12-10T18:10:00Z")
    private fun read(text: String, minutesAgo: Long = 0) = ThreatParser.read(TgPost("kpszsu/" + text.hashCode(), at.minus(Duration.ofMinutes(minutesAgo)), text), gazetteer)!!

    @Test fun aPostSaysWhereTheTargetIsAndWhereItHeads() {
        val t = read("🛵 БпЛА в р-ні Конотопа у напрямку Ніжина")
        assertTrue(t.position()!!.name.startsWith("Конотоп"))
        assertEquals(PointRole.AT, t.position()!!.role)
        assertTrue(t.destination()!!.name.startsWith("Ніжин"))
        assertFalse(t.approaching())
        // A two-word town is one place: the target is at Велика Багачка, heading for Myrhorod.
        val poltava = read("🏍 Реактивний БпЛА на Полтавщині в р-ні Великої Багачки у напрямку Миргорода")
        assertEquals("Велика Багачка", poltava.position()!!.name)
        assertTrue(!poltava.approaching() && poltava.destination()!!.name.startsWith("Миргород"))
        // A place the list does not know is skipped, and the place it heads to is where the mark goes, approaching.
        val unknown = read("🏍 Реактивний БпЛА на Полтавщині в р-ні Кукуріківки у напрямку Миргорода")
        assertTrue(unknown.approaching() && unknown.position()!!.name.startsWith("Миргород"))
        // Only a destination: the target is approaching it, and the mark is not at the town itself.
        val sumy = read("🛵 БпЛА на Суми з півночі.")
        assertTrue(sumy.approaching() && sumy.position()!!.name.startsWith("Сум"))
        val decl = read("🏍 Реактивний БпЛА з Чернігівщини на Київщину у напрямку Броварів")
        assertEquals(PointRole.FROM, decl.points.first().role)
        assertTrue(decl.position()!!.name.startsWith("Бровар") && decl.approaching())
        // "На заході від Чернігова" is a side of the town, not where the drones came from.
        val sides = read("🏍 Реактивні БпЛА на заході та сході від Чернігова, курс на південь та на місто.")
        assertEquals(PointRole.AT, sides.points.first { it.name.startsWith("Черніг") }.role)
        assertEquals(PointRole.AT, read("🏍 Реактивний БпЛА повз Балаклію на Харківщині, курс південно західний.").position()!!.role)
        // A settlement keeps the oblast it lies in, so a stand-down for that oblast can find it.
        assertEquals("22", read("🏍 Реактивний БпЛА повз Балаклію на Харківщині").position()!!.oblast)
    }

    /** Lines as the channel wrote them on 2026-12-10, each once read wrongly or not at all. */
    @Test fun everyLineOfAPostIsItsOwnTargetAndTownsAreFoundByTheirOwnNames() {
        fun all(text: String) = ThreatParser.readAll(TgPost("kpszsu/9", at, text), gazetteer)
        val two = all("🏍 Реактивні БпЛА на Запоріжжя.\n🛵 БпЛА на Суми з півночі.")
        assertEquals(listOf("kpszsu/9", "kpszsu/9#1"), two.map { it.id })
        assertEquals(listOf(ThreatType.JET_DRONE, ThreatType.DRONE), two.map { it.type })
        assertEquals(listOf("Запоріжжя", "Суми"), two.map { it.position()!!.name })
        val four = all("🏍 Реактивний БпЛА на півночі від Кропивницького, курс на захід.\n🏍 Реактивний БпЛА на заході Кіровоградщини, курс на Вінниччину.\n" +
            "🏍 Реактивний БпЛА на заході Харківщини, курс на південь.\n🏍 Реактивний БпЛА на півночі Запоріжжя, курс на Дніпропетровщину.")
        assertEquals(4, four.size)
        assertEquals(listOf(270.0, null, 180.0, null), four.map { it.heading })
        // Volyn is an oblast in every case, not the Волицька hromada of Zhytomyr oblast.
        val volyn = all("🏍 Реактивний БпЛА на сході Волині, курс на захід.\n🏍 Реактивний БпЛА на Одесу.")
        assertEquals("8", volyn[0].position()!!.uid)
        assertEquals(90.0, volyn[0].position()!!.side)
        assertEquals("Одеса", volyn[1].position()!!.name)
        // A header line is context for every target under it.
        val kyiv = all("Київщина:\n🏍 Реактивний БпЛА на Бровари\n🏍 Реактивний БпЛА на Обухів")
        assertEquals(listOf("Бровари", "Обухів"), kyiv.map { it.position()!!.name })
        assertTrue(kyiv.all { t -> t.points.any { it.uid == "14" } })
        // Towns by their own names, two-word names, and the oblast the post names.
        fun place(text: String) = read(text).position()!!
        assertEquals("Велика Олександрівка" to "23", place("🏍 Херсонщина: реактивний БпЛА на Велику Олександрівку").let { it.name to it.oblast })
        assertEquals("Новий Буг", place("🏍 Миколаївщина: реактивний БпЛА курсом на Новий Буг").name)
        assertEquals("Кривий Ріг", place("🏍 Реактивний БпЛА повз Кривого Рогу").name)
        assertEquals("Кам'янець-Подільський" to "3", place("🛵 БпЛА курсом на Кам'янець-Подільський").let { it.name to it.oblast })
        assertEquals("Шепетівка" to "3", place("🛵 БпЛА в районі Шепетівки").let { it.name to it.oblast })
        assertEquals("Ромни", place("🛵 БпЛА у напрямку Ромнів").name)
        assertEquals("Чорноморськ" to "18", place("🏍 Одещина: реактивний БпЛА курсом на Чорноморськ з акваторії Чорного моря").let { it.name to it.oblast })
        // Obolon is a part of Kyiv, not the village in Poltava oblast.
        assertEquals("31", place("🏍 Реактивний БпЛА над Києвом! Оболонь.").oblast)
        // Oleksandriia is not Oleksandrivka.
        assertEquals("Олександрія", place("🛵 БпЛА на Олександрію").name)
    }

    @Test fun ballisticsAreTheirOwnKindAndStandDownsAreRead() {
        assertEquals(ThreatType.BALLISTIC, read("🚀 Загроза застосування балістичного озброєння з півдня на Дніпропетровщину").type)
        assertEquals(ThreatType.MISSILE, read("🚀 \"Бандероль\" на сході Полтавщини, курс на захід(на Чутове).").type)
        val downs = ThreatParser.standDowns(listOf(
            TgPost("a", at, "Відбій загрози застосування балістичного озброєння!"),
            TgPost("b", at, "Відбій загрози БпЛА на Сумщині"),
            TgPost("c", at, "⚡️ ЗБИТО/ПОДАВЛЕНО 44 ВОРОЖІ БПЛА. Відбій"),
            TgPost("d", at, "🛵 БпЛА на Суми з півночі."),
        ))
        assertEquals(2, downs.size)
        assertEquals(setOf(ThreatType.BALLISTIC), downs[0].types)
        assertTrue(downs[0].oblasts.isEmpty())
        assertTrue(ThreatType.DRONE in downs[1].types && downs[1].oblasts == setOf("20"))
    }

    @Test fun aReportOverACalmAreaLeavesTheMap() {
        val drone = read("🛵 БпЛА в р-ні Конотопа курсом на захід", minutesAgo = 30)
        val fresh = read("🛵 БпЛА повз Балаклію на Харківщині", minutesAgo = 1)
        fun marks(cover: Cover, causes: Set<AlertCause>? = null) =
            TargetRules.marks(listOf(drone, fresh), at, emptyList(), { cover }, { causes })
        // The case the owner saw: a 30-minute-old drone over an oblast whose alert has ended stays on no map.
        assertEquals(listOf(fresh.id), marks(Cover.CLEAR).map { it.threat.id })
        assertEquals(Confidence.UNVERIFIED, marks(Cover.CLEAR).single().confidence)
        // Under an alert both stay; alerts.in.ua saying the alert is for drones confirms them.
        assertEquals(Confidence.LIKELY, marks(Cover.ALERT).first().confidence)
        assertEquals(Confidence.CONFIRMED, marks(Cover.ALERT, setOf(AlertCause.DRONES)).first().confidence)
        assertEquals(Confidence.LIKELY, marks(Cover.ALERT, setOf(AlertCause.BALLISTIC)).first().confidence)
        // Without alert data a report is kept only briefly.
        assertEquals(listOf(fresh.id), marks(Cover.UNKNOWN).map { it.threat.id })
        // A drone 30 minutes old can be 85 km away by now; the circle says so.
        val radius = marks(Cover.ALERT).first { it.threat.id == drone.id }.radiusKm
        assertTrue(radius in 80.0..90.0)
        // Past its kind's life a report goes, alert or not.
        assertTrue(TargetRules.marks(listOf(read("🚀 Ракета повз Конотоп", minutesAgo = 15)), at, emptyList(), { Cover.ALERT }, { null }).isEmpty())
    }

    @Test fun aStandDownClearsOlderReportsOfItsKind() {
        val ballistic = read("🚀 Загроза балістики на Харківщину", minutesAgo = 2)
        val drone = read("🛵 БпЛА повз Балаклію на Харківщині", minutesAgo = 2)
        val down = ThreatParser.standDowns(listOf(TgPost("x", at.minusSeconds(30), "Відбій загрози балістики")))
        val marks = TargetRules.marks(listOf(ballistic, drone), at, down, { Cover.ALERT }, { null })
        assertEquals(listOf(drone.id), marks.map { it.threat.id })
    }

    @Test fun readsEveryAlertWithItsKindPlaceAndCauses() {
        val alerts = AlertsInUaParser.parseActive(javaClass.classLoader.getResource("alerts-in-ua/active-synthetic-detail.json")!!.readText())
        assertEquals(3, alerts.size) // the unknown alert type is left out, not a failure
        assertEquals(listOf(AlertKind.AIR, AlertKind.SHELLING, AlertKind.AIR), alerts.map { it.kind })
        assertEquals(setOf(AlertCause.DRONES, AlertCause.UNKNOWN), alerts[0].causes.map { it.cause }.toSet())
        assertEquals(listOf(AlertCause.BALLISTIC), alerts[2].causes.map { it.cause }) // the finished drone threat is not active
        assertEquals(LocationKind.HROMADA, alerts[1].locationKind)
        val detail = AlertDetail.of(alerts, locations, at)
        assertEquals("3/Хмельницький район", locations["134"]!!.mapKey)
        val hromada = detail.hromadas.single()
        assertEquals("22/Берестинський район", hromada.raionKey)
        assertEquals(setOf(AlertKind.SHELLING), hromada.kinds)
        assertTrue(hromada.lon != null)
        assertEquals(setOf(AlertCause.DRONES, AlertCause.UNKNOWN), detail.causesOf("3/Хмельницький район"))
        assertEquals(setOf(AlertCause.BALLISTIC), detail.causesOf("20/Сумський район"))
        assertTrue(detail.causesOf("8").isEmpty())
        // The upstream excerpt still parses, with its raion and oblast alerts placed.
        val upstream = AlertsInUaParser.parseActive(javaClass.classLoader.getResource("alerts-in-ua/active-upstream-excerpt.json")!!.readText())
        assertEquals(3, upstream.size)
    }

    @Test fun everyLocationUidLandsOnTheMap() {
        val map = File("../../apps/alerts/src/main/assets/map.txt").readLines().filter { it.startsWith("R|") }.map { it.split('|').let { f -> f[1] + "/" + f[2] } }.toSet()
        assertEquals(1622, locations.size)
        val raions = File("../../apps/alerts/src/main/assets/regions.txt").readLines().filter { "|R|" in it || "|H|" in it }.map { locations[it.substringBefore('|')]!!.mapKey }.toSet()
        assertEquals(emptySet<String>(), raions - map)
    }

    @Test fun anOblastOnlyReportIsPlacedAtTheOblast() {
        val t = Threat("x", at, ThreatType.BALLISTIC, listOf(ThreatPoint("Дніпропетровщину", null, null, "9", false, role = PointRole.TO)), "Балістика на Дніпропетровщину")
        assertEquals("9", t.position()!!.uid)
        assertNull(t.destination())
    }
}
