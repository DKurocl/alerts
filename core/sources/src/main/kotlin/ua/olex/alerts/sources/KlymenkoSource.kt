package ua.olex.alerts.sources

import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.RaionAlert

/** One reading of the whole country: each oblast's state and every raion, keyed "<oblast uid>/<raion name>". */
class AirFeed(val oblasts: Map<String, OblastAlert>, val raions: Map<String, RaionAlert>, val lastModified: String?)

/**
 * The public map feed of Vadym Klymenko (vadimklimenko.com/map), the same one other alert apps build on: no key, about 2 KB
 * compressed, and it answers `If-Modified-Since` so an unchanged state costs no body. It carries 126 raions, which the
 * alert API's cheap country endpoint does not.
 */
class KlymenkoSource {
    private val http = SourceHttp()

    /** [lastModified] from the previous answer; null in the result's states means nothing changed. */
    fun current(lastModified: String?): AirFeed? {
        val response = http.get(URL, lastModified = lastModified)
        if (response.notModified) return null
        return KlymenkoParser.parse(response.body, response.lastModified)
    }

    private companion object {
        const val URL = "https://vadimklimenko.com/map/statuses.json"
    }
}

object KlymenkoParser {
    private val aliases = mapOf("АР Крим" to "Автономна Республіка Крим", "Севастополь" to "м. Севастополь")

    fun parse(body: String, lastModified: String? = null): AirFeed {
        val states = parseJson(body).objectValue("Alert feed").get("states")
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: throw SourceFormatException("Missing states object.")
        val oblasts = mutableMapOf<String, OblastAlert>()
        val raions = mutableMapOf<String, RaionAlert>()
        for ((name, value) in states.entrySet()) {
            val uid = AlertsInUaParser.oblastUid(aliases[name] ?: name) ?: continue
            val oblast = value.objectValue("Oblast state")
            val whole = oblast.flag("enabled", name)
            val wholeSince = oblast.instant("enabled_at")
            val wholeLevel = oblast.level()
            val districts = oblast.get("districts")?.takeIf { it.isJsonObject }?.asJsonObject
            var any = whole
            var every = districts != null && districts.size() > 0
            districts?.entrySet()?.forEach { (district, state) ->
                val on = state.objectValue("District state").flag("enabled", district)
                val districtState = state.asJsonObject
                raions["$uid/$district"] = if (whole) RaionAlert(true, wholeSince, wholeLevel ?: districtState.level())
                    else RaionAlert(on, if (on) districtState.instant("enabled_at") else null, if (on) districtState.level() else null)
                any = any || on
                every = every && (on || whole)
            }
            oblasts[uid] = OblastAlert(when { whole || every -> AirAlertState.ACTIVE; any -> AirAlertState.PARTIAL; else -> AirAlertState.NO_ALERT_REPORTED },
                if (whole) wholeLevel else null)
        }
        if (oblasts.size < 20) throw SourceFormatException("Alert feed lists only ${oblasts.size} oblasts.")
        return AirFeed(oblasts, raions, lastModified)
    }

    /** "red" or "yellow"; anything else (null, or a word the feed may add later) is read as no level rather than as an error. */
    private fun com.google.gson.JsonObject.level(): AirAlertLevel? =
        when (get("alert_level")?.takeIf { it.isJsonPrimitive }?.asString) { "red" -> AirAlertLevel.RED; "yellow" -> AirAlertLevel.YELLOW; else -> null }

    private fun com.google.gson.JsonObject.instant(key: String): java.time.Instant? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }

    private fun com.google.gson.JsonObject.flag(key: String, label: String): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: throw SourceFormatException("Missing $key for $label.")
}
