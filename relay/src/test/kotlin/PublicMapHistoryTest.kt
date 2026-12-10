package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import ua.olex.alerts.sources.AirFeed
import java.sql.DriverManager
import java.time.Instant

class PublicMapHistoryTest {
    @Test fun unchangedResponsesKeepTheObservationGap() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val history = PublicMapHistory(db)
            assertFalse(history.hasBaseline())
            history.record(AirFeed(emptyMap(), emptyMap(), null), Instant.EPOCH)
            history.record(null, Instant.ofEpochSecond(10))
            history.record(null, Instant.ofEpochSecond(70))
            db.createStatement().use { query ->
                query.executeQuery("SELECT first_ms,last_ms FROM public_map_history ORDER BY id").use {
                    val intervals = buildList { while (it.next()) add(it.getLong(1) to it.getLong(2)) }
                    assertEquals(listOf(0L to 10000L, 70000L to 70000L), intervals)
                }
            }
        }
    }
}
