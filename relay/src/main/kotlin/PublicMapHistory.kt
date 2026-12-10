package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.sources.AirFeed
import java.sql.Connection
import java.time.Instant
import java.time.Duration

/** Observation intervals of the public feed. Times between intervals have unknown state. */
internal class PublicMapHistory(private val db: Connection) {
    init {
        db.createStatement().use { it.execute("""
            CREATE TABLE IF NOT EXISTS public_map_history (
                id INTEGER PRIMARY KEY, first_ms INTEGER NOT NULL, last_ms INTEGER NOT NULL,
                snapshot TEXT NOT NULL
            )
        """.trimIndent()) }
    }

    fun hasBaseline(): Boolean = db.createStatement().use { query ->
        query.executeQuery("SELECT 1 FROM public_map_history LIMIT 1").use { it.next() }
    }

    fun record(feed: AirFeed?, observed: Instant) {
        val time = observed.toEpochMilli()
        val previous = db.createStatement().use { query ->
            query.executeQuery("SELECT last_ms, snapshot FROM public_map_history ORDER BY id DESC LIMIT 1").use {
                if (it.next()) it.getLong(1) to it.getString(2) else null
            }
        }
        val snapshot = feed?.let(::encode) ?: requireNotNull(previous).second
        if (previous != null && time - previous.first in 0..30_000 && snapshot == previous.second) {
            db.prepareStatement("UPDATE public_map_history SET last_ms=? WHERE id=(SELECT MAX(id) FROM public_map_history)").use {
                it.setLong(1, time)
                it.executeUpdate()
            }
        } else {
            db.prepareStatement("INSERT INTO public_map_history(first_ms,last_ms,snapshot) VALUES(?,?,?)").use {
                it.setLong(1, time)
                it.setLong(2, time)
                it.setString(3, snapshot)
                it.executeUpdate()
            }
            db.prepareStatement("DELETE FROM public_map_history WHERE last_ms < ?").use {
                it.setLong(1, time - Duration.ofDays(7).toMillis())
                it.executeUpdate()
            }
        }
    }

    private fun encode(feed: AirFeed): String = JsonObject().apply {
        val oblasts = JsonObject()
        for ((id, area) in feed.oblasts.toSortedMap()) {
            oblasts.add(id, JsonArray().apply { add(area.state.name); add(area.level?.name) })
        }
        add("oblasts", oblasts)
        val districts = JsonObject()
        for ((id, district) in feed.raions.toSortedMap()) {
            districts.add(id, JsonArray().apply {
                add(district.active)
                add(district.level?.name)
                add(district.since?.toString())
            })
        }
        add("districts", districts)
    }.toString()
}
