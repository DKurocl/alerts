package ua.olex.alerts.relay

import com.google.auth.oauth2.ServiceAccountCredentials
import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.time.Duration
import java.time.Instant

internal const val REGIONAL_TOPIC = "civil-khmelnytskyi-raion"
internal const val TEST_TOPIC = "civil-owner-diagnostics"

internal class PushSender(key: Path) {
    private val account = Files.newInputStream(key).use { ServiceAccountCredentials.fromStream(it) }
    private val credentials = account.createScoped(listOf("https://www.googleapis.com/auth/firebase.messaging"))
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val json = Gson()
    private val endpoint = URI.create("https://fcm.googleapis.com/v1/projects/" + account.projectId + "/messages:send")

    fun send(topic: String, data: Map<String, String>, heartbeat: Boolean = false) {
        require(topic == REGIONAL_TOPIC || topic == TEST_TOPIC)
        val android = mutableMapOf("priority" to if (heartbeat) "normal" else "high", "ttl" to if (heartbeat) "3600s" else "120s")
        if (heartbeat) android["collapse_key"] = "civil-heartbeat"
        val body = json.toJson(mapOf("message" to mapOf("topic" to topic, "data" to data, "android" to android)))
        credentials.refreshIfExpired()
        val request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + credentials.accessToken.tokenValue)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build()
        val status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
        check(status in 200..299) { "FCM returned HTTP " + status }
    }
}

internal class PushCursor(private val db: Connection) {
    init {
        db.createStatement().use {
            it.execute("CREATE TABLE IF NOT EXISTS delivery(id INTEGER PRIMARY KEY CHECK(id=1), last_event INTEGER NOT NULL, heartbeat INTEGER NOT NULL)")
            it.execute("INSERT OR IGNORE INTO delivery SELECT 1,COALESCE(MAX(id),0),0 FROM observations")
        }
        db.commit()
    }

    fun flush(now: Instant, send: (Map<String, String>, Boolean) -> Unit) {
        val (lastEvent, lastHeartbeat) = db.createStatement().use { sql ->
            sql.executeQuery("SELECT last_event, heartbeat FROM delivery WHERE id=1").use { it.next(); it.getLong(1) to it.getLong(2) }
        }
        // Catch up to the latest state. A delayed all-clear must never supersede a newer warning.
        val data = db.prepareStatement("SELECT id,detected,district,province,onset FROM observations WHERE id>? ORDER BY id DESC LIMIT 1").use { query ->
            query.setLong(1, lastEvent)
            query.executeQuery().use { rows ->
                if (!rows.next()) null else buildMap<String, String> {
                    put("kind", "region")
                    put("id", rows.getLong(1).toString())
                    put("detected", rows.getString(2))
                    put("district", rows.getString(3))
                    put("province", rows.getString(4))
                    rows.getString(5)?.let { put("onset", it) }
                }
            }
        }
        if (data != null) {
            val elapsed = Duration.between(Instant.parse(data.getValue("detected")), now)
            if (!elapsed.isNegative && elapsed <= Duration.ofMinutes(2)) send(data, false)
            db.prepareStatement("UPDATE delivery SET last_event=? WHERE id=1").use { it.setLong(1,data.getValue("id").toLong()); it.executeUpdate() }
            db.commit()
        }
        if (now.epochSecond - lastHeartbeat >= 3600) {
            send(mapOf("kind" to "heartbeat", "detected" to now.toString()), true)
            db.prepareStatement("UPDATE delivery SET heartbeat=? WHERE id=1").use { it.setLong(1,now.epochSecond); it.executeUpdate() }
        }
        db.commit()
    }
}
