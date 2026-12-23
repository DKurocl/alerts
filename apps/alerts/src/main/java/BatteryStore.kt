package ua.olex.alerts

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.model.BatteryLog
import ua.olex.alerts.model.BatterySample

/**
 * Takes a battery reading at most every five minutes while a mode runs, and keeps two weeks of them; see [BatteryLog] for what is made
 * of them. Each day has a note of its own, so a reading rewrites that day and not all two weeks. The one note older versions kept
 * ("battery") is still read until it is two weeks old.
 */
internal object BatteryStore {
    private const val KEY = "battery"
    private var last = 0L

    suspend fun sample(context: Context, repository: AlertsRepository, mode: PollMode) {
        val now = System.currentTimeMillis()
        if (now - last < 290_000) return
        last = now
        val battery = context.getSystemService(BatteryManager::class.java)
        val micro = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (micro <= 0 || percent !in 1..100) return
        val plugged = (context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val interactive = context.getSystemService(PowerManager::class.java).isInteractive
        append(repository, BatterySample(now, micro, percent, mode.name, plugged, interactive))
    }

    internal suspend fun append(repository: AlertsRepository, sample: BatterySample) {
        val day = KEY + ":" + Math.floorDiv(sample.at, 86_400_000L)
        val today = repository.note(day)
        if (today == null) repository.dropNotes(KEY, sample.at - BatteryLog.KEEP_MS)
        repository.putNote(day, encode(decode(today).add(sample)))
    }

    fun flow(repository: AlertsRepository): Flow<BatteryLog> = repository.notesFlow(KEY).map(::join)

    /** The days' readings as one log of the last two weeks. */
    internal fun join(days: List<String>): BatteryLog {
        val samples = days.flatMap { decode(it).samples }.sortedBy { it.at }
        val newest = samples.lastOrNull() ?: return BatteryLog()
        return BatteryLog(samples.dropLast(1)).add(newest)
    }

    fun encode(log: BatteryLog): String = JSONArray().apply {
        log.samples.forEach { put(JSONArray().put(it.at).put(it.microAmpHours).put(it.percent).put(it.mode).put(it.plugged).put(it.interactive)) }
    }.toString()

    fun decode(text: String?): BatteryLog = if (text == null) BatteryLog() else runCatching {
        JSONArray(text).let { a -> BatteryLog(List(a.length()) { i -> a.getJSONArray(i).let { BatterySample(it.getLong(0), it.getLong(1), it.getInt(2), it.getString(3), it.getBoolean(4), it.getBoolean(5)) } }) }
    }.getOrDefault(BatteryLog())
}
