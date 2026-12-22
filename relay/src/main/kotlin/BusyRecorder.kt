package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.sources.TgPost
import java.io.File
import java.io.Writer
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream

/**
 * Records a busy night for an offline replay (relay replay-targets), in the same lines as measure-targets writes: every channel read with
 * its new posts and every NEPTUN body, each with the time it was read.
 *
 * It starts when the tracker shows [START] or more drones and stops once fewer than [STOP] have been shown for [QUIET]. On the recorded
 * nights of Dec 19 to 22, 2026, a quiet hour showed 6 to 10 drones and the big attacks 18 to 51 at once, so 20 catches an attack and
 * not a quiet night. Each recording is DIR/busy-<UTC start>.jsonl while it runs and DIR/busy-<UTC start>.jsonl.gz once it ends; the
 * newest [KEEP] are kept. DIR is not served: post texts stay on the server.
 */
internal class BusyRecorder(private val dir: File) {
    private var file: File? = null
    private var out: Writer? = null
    private var quietSince: Instant? = null
    val recording get() = out != null

    fun update(drones: Int, now: Instant) {
        if (out == null) {
            if (drones >= START) start(now)
            return
        }
        if (drones >= STOP) { quietSince = null; return }
        val since = quietSince ?: now.also { quietSince = it }
        if (Duration.between(since, now) >= QUIET) stop()
    }

    fun channel(name: String, posts: List<TgPost>, now: Instant) = write(JsonObject().apply {
        addProperty("t", now.toEpochMilli()); addProperty("c", name)
        add("p", JsonArray().apply { posts.forEach { p -> add(JsonArray().apply { add(p.id); add(p.at.toEpochMilli()); add(p.text) }) } })
    })

    fun neptun(body: String, now: Instant) = write(JsonObject().apply { addProperty("t", now.toEpochMilli()); addProperty("n", body) })

    private fun write(line: JsonObject) {
        val w = out ?: return
        try { w.write(line.toString() + "\n"); w.flush() } catch (e: Exception) { System.err.println("busy recording failed: " + e.javaClass.simpleName); close() }
    }

    private fun start(now: Instant) {
        try {
            dir.mkdirs()
            val f = File(dir, "busy-" + STAMP.format(now) + ".jsonl")
            file = f; out = f.bufferedWriter(); quietSince = null
            println("busy recording started: " + f.name)
        } catch (e: Exception) { System.err.println("busy recording unavailable: " + e.javaClass.simpleName); close() }
    }

    fun stop() {
        val f = file ?: return
        close()
        try {
            GZIPOutputStream(File(dir, f.name + ".gz").outputStream()).use { gz -> f.inputStream().use { it.copyTo(gz) } }
            f.delete()
            dir.listFiles { x -> x.name.startsWith("busy-") && x.name.endsWith(".jsonl.gz") }.orEmpty()
                .sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
            println("busy recording ended: " + f.name + ".gz")
        } catch (e: Exception) { System.err.println("busy recording not packed: " + e.javaClass.simpleName) }
    }

    private fun close() {
        runCatching { out?.close() }
        out = null; quietSince = null
    }

    companion object {
        const val START = 20
        const val STOP = 10
        val QUIET: Duration = Duration.ofMinutes(60)
        const val KEEP = 10
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC)
    }
}
