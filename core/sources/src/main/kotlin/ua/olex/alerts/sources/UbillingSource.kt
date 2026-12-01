package ua.olex.alerts.sources

import ua.olex.alerts.model.AirAlertState

/**
 * The public, keyless alert feed at ubilling.net.ua/aerialalerts: one object per oblast with `alertnow`.
 * It works without the alerts.in.ua token, so alerts are read from the first launch. It has no partial
 * alerts and no history; an oblast it does not list (Crimea) stays unknown, never calm.
 */
class UbillingAlertSource {
    private val http = SourceHttp()

    fun current(): Map<String, OblastAlert> = UbillingParser.parse(http.get(URL).body)

    private companion object {
        const val URL = "https://ubilling.net.ua/aerialalerts/"
    }
}

object UbillingParser {
    private val aliases = mapOf("Севастополь" to "м. Севастополь")

    fun parse(body: String): Map<String, OblastAlert> {
        val states = parseJson(body).objectValue("Alert feed").get("states")
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: throw SourceFormatException("Missing states object.")
        val result = states.entrySet().mapNotNull { (name, value) ->
            val uid = AlertsInUaParser.oblastUid(aliases[name] ?: name) ?: return@mapNotNull null
            val alert = value.objectValue("Oblast state").get("alertnow")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
                ?: throw SourceFormatException("Missing alertnow for $name.")
            uid to OblastAlert(if (alert) AirAlertState.ACTIVE else AirAlertState.NO_ALERT_REPORTED)
        }.toMap()
        if (result.size < 20) throw SourceFormatException("Alert feed lists only ${result.size} oblasts.")
        return result
    }
}
