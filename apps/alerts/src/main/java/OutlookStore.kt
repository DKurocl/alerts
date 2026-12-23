package ua.olex.alerts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.parseOutlook
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.BandCount
import ua.olex.alerts.model.ObservedLog
import ua.olex.alerts.model.Outlook
import ua.olex.alerts.model.OutlookModel
import ua.olex.alerts.model.RiskBand

/** The bundled model, parsed once; null if the file is damaged, in which case the outlook simply does not show. */
internal object OutlookStore {
    @Volatile private var model: OutlookModel? = null

    fun get(context: Context): OutlookModel? = model ?: synchronized(this) {
        model ?: runCatching { parseOutlook(context.assets.open("predictor.json").bufferedReader().use { it.readText() }) }.getOrNull().also { model = it }
    }
}

/** Returns null if the model lacks the selected district. [log] is this phone's own record of alerts there. */
internal fun OutlookModel.forReading(air: AirSnapshot, raion: String, log: ObservedLog): Outlook? {
    fun alert(uid: String) = air.states[uid].let { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }
    val input = OutlookModel.input(air.states.keys, log.home(air.checkedAt.toEpochMilli()), ::alert)
    return outlook(raion, input) ?: outlook("oblast", input)
}

internal object ObservedStore {
    const val KEY = "observed"

    fun encode(log: ObservedLog): String = JSONObject().apply {
        put("periods", JSONArray().apply { log.periods.forEach { put(JSONArray().put(it.first).put(it.second)) } })
        put("open", log.open); put("last", log.lastSample); put("model", log.model)
        put("counts", JSONObject().apply { log.counts.forEach { (band, c) -> put(band.name, JSONArray().put(c.tries).put(c.hits)) } })
        put("pending", JSONArray().apply { log.pending.forEach { put(JSONArray().put(it.first).put(it.second.name)) } })
    }.toString()

    fun decode(text: String?): ObservedLog {
        if (text == null) return ObservedLog()
        return runCatching {
            val json = JSONObject(text)
            val periods = json.getJSONArray("periods").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getLong(0) to p.getLong(1) } } }
            val counts = json.getJSONObject("counts").let { o -> RiskBand.entries.mapNotNull { band -> o.optJSONArray(band.name)?.let { band to BandCount(it.getInt(0), it.getInt(1)) } }.toMap() }
            val pending = json.getJSONArray("pending").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getLong(0) to RiskBand.valueOf(p.getString(1)) } } }
            ObservedLog(periods, json.getLong("open"), counts, pending, json.getLong("last"), json.optString("model"))
        }.getOrDefault(ObservedLog())
    }
}
