package ua.olex.alerts.relay

import com.google.gson.JsonObject
import ua.olex.alerts.model.GridEvent
import ua.olex.alerts.model.ScheduleDay
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.sources.GridParser
import ua.olex.alerts.sources.HoeOutageSource
import ua.olex.alerts.sources.TelegramChannel
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * Watches the two slow sources for the phone, so its battery need not: the grid operator's hourly-outage schedule and Ukrenergo's
 * channel, every five minutes. It writes outages.json beside targets.json with a fingerprint of each; civil_push.py sends an
 * "outage_refresh" push when one changes, and the phone then reads the source itself. Nothing of the schedule or the posts is kept here.
 */
internal class OutageWatch(private val output: File) {
    private var schedule: String? = null
    private var grid: String? = null
    private var scheduleAt = 0L
    private var gridAt = 0L

    init {
        // A restart keeps the fingerprints, so it does not look like a change and wake the phone for nothing.
        runCatching {
            val root = com.google.gson.JsonParser.parseString(output.readText()).asJsonObject
            schedule = root.get("schedule")?.takeIf { !it.isJsonNull }?.asString
            grid = root.get("grid")?.takeIf { !it.isJsonNull }?.asString
            scheduleAt = root.get("scheduleAt")?.asLong ?: 0L
            gridAt = root.get("gridAt")?.asLong ?: 0L
        }
    }

    /** One round: each source on its own, so a failing one keeps the other's fingerprint moving. */
    fun round(now: Instant = Instant.now()) {
        try {
            val fresh = scheduleFingerprint(HoeOutageSource().schedule(LocalDate.now(outageZone)))
            if (fresh != schedule) { schedule = fresh; scheduleAt = now.toEpochMilli() }
        } catch (e: Exception) {
            System.err.println("outage schedule unavailable: " + e.javaClass.simpleName)
        }
        try {
            val fresh = gridFingerprint(GridParser.parse(TelegramChannel("ukrenergo").latest()))
            if (fresh != grid) { grid = fresh; gridAt = now.toEpochMilli() }
        } catch (e: Exception) {
            System.err.println("ukrenergo unavailable: " + e.javaClass.simpleName)
        }
        write(now)
    }

    private fun write(now: Instant) {
        val root = JsonObject()
        root.addProperty("version", 1)
        root.addProperty("generated", now.toEpochMilli())
        root.addProperty("schedule", schedule)
        root.addProperty("scheduleAt", scheduleAt)
        root.addProperty("grid", grid)
        root.addProperty("gridAt", gridAt)
        val temp = File(output.parentFile, "." + output.name + ".tmp")
        temp.writeText(root.toString())
        temp.setReadable(true, false)
        Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Runs [round] every [every] on a daemon thread of its own, beside the channel loop. */
    fun start(every: Duration = Duration.ofMinutes(5)): Thread = Thread({
        while (true) {
            try { round() } catch (e: Exception) { System.err.println("outage watch: " + e.javaClass.simpleName) }
            Thread.sleep(every.toMillis())
        }
    }, "outage-watch").apply { isDaemon = true; start() }

    companion object {
        fun scheduleFingerprint(days: List<ScheduleDay>): String = sha(days.sortedBy { it.date }.joinToString("\n") { day ->
            day.date.toString() + ":" + day.queues.entries.sortedBy { it.key.toString() }.joinToString(";") { (queue, intervals) ->
                "$queue=" + intervals.sortedBy { it.start }.joinToString(",") { "${it.start.epochSecond}-${it.end.epochSecond}-${it.kind}" }
            }
        })

        /** Ukrenergo's findings of the last two days, as the phone keeps them. */
        fun gridFingerprint(events: List<GridEvent>, now: Instant = Instant.now()): String =
            sha(events.filter { Duration.between(it.at, now) <= Duration.ofDays(2) }.map { it.id }.sorted().joinToString("\n"))

        private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }
}
