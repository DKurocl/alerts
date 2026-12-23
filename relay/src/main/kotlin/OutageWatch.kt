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
    /** When each source last answered. Kept in memory only: after a restart nothing is vouched for until both answer again. */
    private var scheduleReadAt = 0L
    private var gridReadAt = 0L
    /** The schedule itself as last read, for the phone to take as it is (so a change of the page needs only a relay deploy). */
    private var days: List<ScheduleDay> = emptyList()
    /** Why the last read of the schedule failed, or null when it succeeded. */
    private var scheduleError: String? = null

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
            val read = HoeOutageSource().schedule(LocalDate.now(outageZone))
            val fresh = scheduleFingerprint(read)
            if (fresh != schedule) { schedule = fresh; scheduleAt = now.toEpochMilli() }
            scheduleReadAt = now.toEpochMilli()
            days = read
            scheduleError = null
            read.filter { it.unreadable.isNotEmpty() }.forEach { System.err.println("outage schedule " + it.date + ": unreadable " + it.unreadable.joinToString()) }
        } catch (e: Exception) {
            scheduleError = e.javaClass.simpleName + (e.message?.let { ": " + it.take(120) } ?: "")
            System.err.println("outage schedule unavailable: " + scheduleError)
        }
        try {
            val fresh = gridFingerprint(GridParser.parse(TelegramChannel("ukrenergo").latest()))
            if (fresh != grid) { grid = fresh; gridAt = now.toEpochMilli() }
            gridReadAt = now.toEpochMilli()
        } catch (e: Exception) {
            System.err.println("ukrenergo unavailable: " + e.javaClass.simpleName)
        }
        write(now)
    }

    private fun write(now: Instant) {
        val root = JsonObject()
        root.addProperty("version", 1)
        // The phone leaves both sources to this watch while "generated" is fresh (civil_push.py puts it in health.json). So it is
        // the older of the two last successful reads, not the time of this round: when hoe.com.ua or the channel stops answering
        // the relay, "generated" stops moving and the phone goes back to reading the sources itself.
        root.addProperty("generated", if (scheduleReadAt > 0 && gridReadAt > 0) minOf(scheduleReadAt, gridReadAt) else 0L)
        root.addProperty("round", now.toEpochMilli())
        root.addProperty("schedule", schedule)
        root.addProperty("scheduleAt", scheduleAt)
        root.addProperty("grid", grid)
        root.addProperty("gridAt", gridAt)
        // The schedule as read, the time of that read, and how it went: "ok", "partial" (a subqueue's row was unreadable) or "failed".
        root.addProperty("scheduleReadAt", scheduleReadAt)
        root.addProperty("scheduleState", scheduleState())
        scheduleError?.let { root.addProperty("scheduleError", it) }
        root.add("days", encodeDays(days))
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

    private fun scheduleState(): String = when {
        scheduleError != null || scheduleReadAt == 0L -> "failed"
        days.any { it.unreadable.isNotEmpty() } -> "partial"
        else -> "ok"
    }

    companion object {
        /** Each day: its date, every readable subqueue's outages as [start ms, end ms, kind], and the subqueues it could not read. */
        fun encodeDays(days: List<ScheduleDay>): com.google.gson.JsonArray = com.google.gson.JsonArray().apply {
            days.sortedBy { it.date }.forEach { day ->
                add(JsonObject().apply {
                    addProperty("date", day.date.toString())
                    add("queues", JsonObject().apply {
                        day.queues.entries.sortedBy { it.key.toString() }.forEach { (queue, intervals) ->
                            add(queue.toString(), com.google.gson.JsonArray().apply {
                                intervals.sortedBy { it.start }.forEach { i ->
                                    add(com.google.gson.JsonArray().apply { add(i.start.toEpochMilli()); add(i.end.toEpochMilli()); add(i.kind.name) })
                                }
                            })
                        }
                    })
                    add("unreadable", com.google.gson.JsonArray().apply { day.unreadable.map { it.toString() }.sorted().forEach { add(it) } })
                })
            }
        }

        fun scheduleFingerprint(days: List<ScheduleDay>): String = sha(days.sortedBy { it.date }.joinToString("\n") { day ->
            day.date.toString() + ":" + day.queues.entries.sortedBy { it.key.toString() }.joinToString(";") { (queue, intervals) ->
                "$queue=" + intervals.sortedBy { it.start }.joinToString(",") { "${it.start.epochSecond}-${it.end.epochSecond}-${it.kind}" }
            }
        })

        /**
         * The findings of Ukrenergo's newest post that has any. A new post moves it; an old one leaving the phone's two-day window
         * does not, which a fingerprint of the whole window did, sending a push with nothing new to read.
         */
        fun gridFingerprint(events: List<GridEvent>): String {
            val newest = events.maxOfOrNull { it.at } ?: return sha("")
            return sha(events.filter { it.at == newest }.map { it.id }.sorted().joinToString("\n"))
        }

        private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }
}
