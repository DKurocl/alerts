package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.alerts.model.*
import ua.olex.alerts.sources.AirFeed
import ua.olex.alerts.sources.OblastAlert
import java.io.File
import java.sql.DriverManager
import java.time.Instant

class DistrictPushTest {
    private val at = Instant.parse("2026-12-01T20:00:00Z")
    private val locations = AlertLocations.parse(File("../apps/alerts/src/main/assets/regions.txt").readText())
    private val names = listOf("Хмельницький район", "Кам'янець-Подільський район", "Шепетівський район")
    private fun api(vararg ids: String) = home(ids.map {
        CivilAlert("id$it", AlertKind.AIR, it, null, null, at, null, emptyList(), null)
    }, locations)
    private fun publicFeed(mask: Int) = home(AirFeed(
        mapOf("3" to OblastAlert(when(mask) {
            0 -> AirAlertState.NO_ALERT_REPORTED
            7 -> AirAlertState.ACTIVE
            else -> AirAlertState.PARTIAL
        })),
        names.mapIndexed { i, name -> "3/$name" to RaionAlert(mask and (1 shl i) != 0, null) }.toMap(), null
    ))

    @Test fun bothProvidersUseTheSameDistricts() {
        for (mask in 0..7) {
            val ids = listOf("134","135","136").filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            assertEquals(mask, publicFeed(mask).mask)
            assertEquals(mask, api(*ids.toTypedArray()).mask)
        }
        assertEquals(7, api("3").mask)
        assertEquals(2, api("1422").mask)
    }

    @Test fun transitionsAndRestarts() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            prepare(db)
            fun event(s: Long, via: String, state: Home) {
                val t = at.plusSeconds(s)
                confirm(db, via, null, t)
                observe(db, via, t, state)
                combine(db, t)
            }
            event(0, "public", publicFeed(0))
            event(1, "alerts.in.ua", api("136"))
            event(2, "public", publicFeed(4))
            event(3, "public", publicFeed(4).copy(onset = at))
            prepare(db)
            combine(db, at.plusSeconds(4))
            event(5, "public", publicFeed(0))
            event(6, "alerts.in.ua", api())
            event(7, "public", publicFeed(2))
            event(8, "public", publicFeed(4))
            event(9, "public", publicFeed(5))
            event(10, "public", publicFeed(5).copy(district = "RED"))
            event(11, "public", publicFeed(7))
            event(12, "public", publicFeed(4))
            event(13, "alerts.in.ua", api("136"))
            event(14, "public", publicFeed(0))
            combine(db, at.plusSeconds(104)) // expired API, public confirmed clear
            combine(db, at.plusSeconds(250)) // no fresh data
            val changes = db.createStatement().use { q ->
                q.executeQuery("SELECT area_mask FROM observations WHERE source='combined' ORDER BY id").use {
                    buildList { while(it.next()) add(it.getInt(1)) }
                }
            }
            assertEquals(listOf(0,4,0,2,4,5,7,4,0), changes)
        }
    }

    @Test fun upgradeDoesNotDuplicateAnExistingHomeAlertOrMissANeighbour() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE observations(id INTEGER PRIMARY KEY, detected TEXT, district TEXT, province TEXT, onset TEXT, source TEXT, via TEXT)")
                it.execute("INSERT INTO observations VALUES(1,'$at','RED','PARTIAL',NULL,'combined','public')")
            }
            prepare(db)
            confirm(db, "public", null, at)
            observe(db, "public", at, publicFeed(1))
            combine(db, at)
            observe(db, "public", at.plusSeconds(5), publicFeed(3))
            combine(db, at.plusSeconds(5))
            db.createStatement().use { q ->
                q.executeQuery("SELECT COUNT(*), MAX(area_mask) FROM observations WHERE source='combined'").use {
                    it.next()
                    assertEquals(2, it.getInt(1))
                    assertEquals(3, it.getInt(2))
                }
            }
        }
    }
}
