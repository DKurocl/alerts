package ua.olex.alerts

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.work.Data
import androidx.work.ListenableWorker
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import ua.olex.alerts.model.PushReport
import ua.olex.alerts.model.PushTrace
import ua.olex.alerts.sources.NetworkTime
import java.io.File
import java.io.IOException

/** The moment a push reached the app, by the phone's clock and by its steady clock. Taken first, before any other work. */
internal class PushArrival(val wall: Long = System.currentTimeMillis(), val steady: Long = SystemClock.elapsedRealtime())

/**
 * How long each push took and what the phone was doing then: a few short lines appended to a file, so it costs the push no wait and the
 * phone no database write. [PushReport] reads them; docs/PUSH-SPEED.md says what each stage means.
 */
internal object PushLog {
    private const val LIMIT = 256 * 1024L
    private val changes = MutableStateFlow(0)

    private fun file(context: Context) = File(context.filesDir, "push-times.log")

    @Synchronized
    fun append(context: Context, line: String) {
        try {
            val file = file(context)
            if (file.length() > LIMIT) file.writeText(file.readText().takeLast(LIMIT.toInt() / 2).substringAfter('\n'))
            file.appendText(line + "\n")
        } catch (error: IOException) {
            // A full disk must never stop the alert this push is about.
            android.util.Log.w("AlertsPoll", "push time not kept: " + error.javaClass.simpleName)
        }
        changes.update { it + 1 }
    }

    @Synchronized
    fun text(context: Context): String = file(context).let { if (it.exists()) it.readText() else "" }

    fun flow(context: Context): Flow<PushSpeed> = changes.map { PushSpeed(PushReport.of(text(context)), SpeedTest.until(context)) }

    /** Called after the push's work is queued: reading the phone's state must not hold that back. */
    fun received(context: Context, message: RemoteMessage, arrival: PushArrival, test: Boolean) {
        val data = message.data
        val detected = data["detected"]?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
        arrived(context, arrival, listOf("kind" to if (test) "test" else "civil", "n" to data["n"]?.toIntOrNull(), "detected" to detected,
            "sent" to data["sent"]?.toLongOrNull(), "took" to data["took"]?.toLongOrNull(), "accepted" to message.sentTime,
            "asked" to message.originalPriority, "priority" to message.priority))
    }

    fun arrived(context: Context, arrival: PushArrival, push: List<Pair<String, Any?>>) {
        val power = context.getSystemService(PowerManager::class.java)
        val network = context.getSystemService(ConnectivityManager::class.java).let { it.getNetworkCapabilities(it.activeNetwork) }
        val phone = listOf(
            "screen" to flag(power.isInteractive), "asleep" to flag(power.isDeviceIdleMode), "dozing" to flag(power.isDeviceLightIdleMode),
            "saver" to flag(power.isPowerSaveMode), "unrestricted" to flag(power.isIgnoringBatteryOptimizations(context.packageName)),
            "restricted" to flag(context.getSystemService(ActivityManager::class.java).isBackgroundRestricted),
            "bucket" to context.getSystemService(UsageStatsManager::class.java).appStandbyBucket,
            "net" to when {
                network == null -> "none"
                network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                else -> "other"
            },
            "charging" to flag(context.getSystemService(BatteryManager::class.java).isCharging),
            // Small when Android had to start the app for this push: that start is then part of the way.
            "up" to arrival.steady - Process.getStartRequestedElapsedRealtime(),
        )
        append(context, "R ${arrival.wall} " + (push + phone).filter { it.second != null }.joinToString(" ") { "${it.first}=${it.second}" })
    }

    private fun flag(value: Boolean) = if (value) 1 else 0

    /** What a push's work needs to go on with its lines. */
    fun input(arrival: PushArrival) = arrayOf<Pair<String, Any?>>("trace" to arrival.wall, "steady" to arrival.steady)

    fun of(worker: ListenableWorker): Trace = Trace(worker, worker.inputData)

    /** What was measured on this phone, with what it runs: enough to read the numbers elsewhere. */
    fun export(context: Context, version: String): String =
        "Alerts $version, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.VERSION.INCREMENTAL}\n" +
            text(context)

    class Trace(private val worker: ListenableWorker, input: Data) {
        private val context = worker.applicationContext
        private val id = input.getLong("trace", 0L)
        private val steady = input.getLong("steady", 0L)

        /** A stage of this push's work, in ms since it arrived. Nothing after a restart of the phone: its steady clock began again. */
        fun stage(name: String, vararg more: Pair<String, Any?>, at: Long = SystemClock.elapsedRealtime() - steady) {
            if (id <= 0 || at < 0) return
            append(context, "S $id $name $at" + more.joinToString("") { " ${it.first}=${it.second}" })
        }

        private var shown = false

        /**
         * When the system took this push's notice. It lists a notice a moment after the call that posts it returns, with the time of that call:
         * waiting for it here, where one is [expected], does not make the time later.
         */
        suspend fun notice(test: Boolean, expected: Boolean) {
            if (shown || id <= 0) return
            val notices = AlertNotifications(context)
            var posted = notices.postedSince(id, test)
            for (look in 1..20) {
                if (posted != null || !expected) break
                delay(50)
                posted = notices.postedSince(id, test)
            }
            if (posted == null) return
            shown = true
            stage(PushTrace.SHOWN, at = posted - id)
        }

        /** Asks a time server how far off this phone's clock is. After the notice, so it never holds one back. */
        suspend fun clock() {
            if (id <= 0) return
            val reading = withContext(Dispatchers.IO) { runCatching { NetworkTime.read() } }
            reading.onSuccess { stage(PushTrace.CLOCK, "ahead" to it.aheadMillis, "error" to (it.roundTripMillis + 1) / 2) }
                .onFailure { stage(PushTrace.CLOCK, "failed" to it.javaClass.simpleName) }
        }

        /** Runs the work and notes how it ended: by itself, or stopped by Android or a newer push, and by which reason of WorkInfo. */
        suspend fun <T> followed(block: suspend () -> T): T {
            stage(PushTrace.WORK, "try" to worker.runAttemptCount)
            try {
                return block().also { stage(PushTrace.END) }
            } catch (stop: CancellationException) {
                stage(PushTrace.STOPPED, "reason" to worker.stopReason)
                throw stop
            }
        }
    }
}

/** What the Push speed page shows: the log's report, and when the running test ends (0 when none runs). */
internal data class PushSpeed(val report: PushReport = PushReport(), val until: Long = 0L)
