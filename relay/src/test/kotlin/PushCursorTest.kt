package ua.olex.alerts.relay

import java.sql.DriverManager
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PushCursorTest {
    @Test fun retriesFreshMessagesAndNeverReplaysAnOldClear() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { it.execute("CREATE TABLE observations(id INTEGER PRIMARY KEY,detected TEXT,district TEXT,province TEXT,onset TEXT)") }
            db.autoCommit = false
            val base = Instant.parse("2026-12-08T00:00:00Z")
            fun add(at: Instant, district: String) {
                db.prepareStatement("INSERT INTO observations(detected,district,province) VALUES(?,?,'PARTIAL')").use {
                    it.setString(1, at.toString())
                    it.setString(2, district)
                    it.executeUpdate()
                }
                db.commit()
            }
            add(base, "CLEAR")
            val cursor = PushCursor(db)
            val received = mutableListOf<String>()
            fun capture(data: Map<String,String>, heartbeat: Boolean) {
                received.add(if (heartbeat) "heartbeat" else data.getValue("district"))
            }
            cursor.flush(base, ::capture)
            add(base.plusSeconds(10), "YELLOW")
            assertThrows(IllegalStateException::class.java) { cursor.flush(base.plusSeconds(11)) { _, _ -> error("offline") } }
            db.rollback()
            PushCursor(db).flush(base.plusSeconds(12), ::capture)
            cursor.flush(base.plusSeconds(13), ::capture)
            add(base.plusSeconds(20), "CLEAR")
            cursor.flush(base.plusSeconds(500), ::capture)
            cursor.flush(base.plusSeconds(3600), ::capture)
            assertEquals(listOf("heartbeat", "YELLOW", "heartbeat"), received)
        }
    }
}
