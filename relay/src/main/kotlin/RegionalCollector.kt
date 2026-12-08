package ua.olex.alerts.relay

import ua.olex.alerts.sources.KlymenkoSource
import ua.olex.alerts.sources.SourceHttpException
import java.sql.DriverManager
import java.time.Instant
import kotlin.random.Random

fun main(args: Array<String>) {
    val key = System.getenv("GOOGLE_APPLICATION_CREDENTIALS")?.let { java.nio.file.Path.of(it) }
    if (args.contentEquals(arrayOf("send-test"))) {
        requireNotNull(key) { "Set GOOGLE_APPLICATION_CREDENTIALS first" }
        PushSender(key).send(TEST_TOPIC, mapOf("kind" to "test", "id" to java.util.UUID.randomUUID().toString(), "detected" to Instant.now().toString()))
        return
    }
    require(args.size == 2 && args[0] in setOf("collect", "probe")) { "Usage: relay collect|probe DATABASE" }
    val source = KlymenkoSource()
    DriverManager.getConnection("jdbc:sqlite:" + args[1]).use { db ->
        db.createStatement().use {
            it.execute("CREATE TABLE IF NOT EXISTS observations(id INTEGER PRIMARY KEY, detected TEXT NOT NULL, district TEXT NOT NULL, province TEXT NOT NULL, onset TEXT)")
            it.execute("CREATE TABLE IF NOT EXISTS checkpoint(id INTEGER PRIMARY KEY CHECK(id=1), modified TEXT, confirmed TEXT NOT NULL)")
        }
        db.autoCommit = false
        val sender = key?.takeIf { args[0] == "collect" }?.let(::PushSender)
        val cursor = sender?.let { PushCursor(db) }
        var nextDelivery = Instant.MIN
        var deliveryRetry = 10L
        var retrySeconds = 10L
        do {
            var delaySeconds = 10L
            try {
                val validator = db.createStatement().use { query ->
                    query.executeQuery("SELECT modified FROM checkpoint WHERE id=1").use { if (it.next()) it.getString(1) else null }
                }
                val feed = source.current(validator)
                val detected = Instant.now().toString()
                if (feed != null) {
                    val home = feed.raions.getValue("3/Хмельницький район")
                    val district = if (home.active) home.level?.name ?: "ACTIVE" else "CLEAR"
                    val province = feed.oblasts.getValue("3").state.name
                    val onset = home.since?.toString()
                    db.prepareStatement("""
                        INSERT INTO observations(detected,district,province,onset)
                        SELECT ?,?,?,? WHERE NOT EXISTS (
                            SELECT 1 FROM (SELECT * FROM observations ORDER BY id DESC LIMIT 1)
                            WHERE district=? AND province=? AND onset IS ?
                        )
                    """.trimIndent()).use {
                        listOf(detected,district,province,onset,district,province,onset).forEachIndexed { i, s -> it.setString(i+1,s) }
                        it.executeUpdate()
                    }
                } else {
                    check(validator != null) { "Missing conditional baseline" }
                }
                db.prepareStatement("INSERT OR REPLACE INTO checkpoint VALUES(1,?,?)").use {
                    it.setString(1, if (feed == null) validator else feed.lastModified)
                    it.setString(2, detected)
                    it.executeUpdate()
                }
                db.commit()
                if (sender != null && cursor != null && Instant.now() >= nextDelivery) {
                    try {
                        cursor.flush(Instant.now()) { data, heartbeat -> sender.send(REGIONAL_TOPIC, data, heartbeat) }
                        deliveryRetry = 10L
                    } catch (e: Exception) {
                        db.rollback()
                        nextDelivery = Instant.now().plusSeconds(deliveryRetry)
                        deliveryRetry = (deliveryRetry * 2).coerceAtMost(600L)
                        System.err.println("Regional delivery unavailable: " + e.javaClass.simpleName)
                    }
                }
                if (args[0] == "probe") println(if (feed == null) "unchanged" else "parsed")
                retrySeconds = 10L
            } catch (e: Exception) {
                db.rollback()
                if (args[0] == "probe") throw e
                retrySeconds = (retrySeconds * 2).coerceAtMost(600)
                delaySeconds = maxOf(retrySeconds, (e as? SourceHttpException)?.retryAfterSeconds ?: 0L)
                System.err.println("Observation unavailable: " + e.javaClass.simpleName)
            }
            if (args[0] == "collect") Thread.sleep(delaySeconds.coerceAtMost(86400) * 1000 + Random.nextLong(500))
        } while (args[0] == "collect")
    }
}
