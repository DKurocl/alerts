package ua.olex.alerts.sources

import ua.olex.alerts.model.AirAlertPeriod

data class AirAlertFetch(val states: Map<String, OblastAlert>?, val lastModified: String?)

/** Every active alert with its detail, or null when nothing changed since [lastModified]. */
data class ActiveAlertsFetch(val alerts: List<ua.olex.alerts.model.CivilAlert>?, val lastModified: String?)

interface AirAlertSource {
    fun current(token: String, lastModified: String?): AirAlertFetch
    fun active(token: String): List<AirAlertPeriod>
    fun history(token: String, oblastUid: String): List<AirAlertPeriod>
}

class AlertsInUaSource : AirAlertSource {
    private val http = SourceHttp()

    override fun current(token: String, lastModified: String?): AirAlertFetch {
        val response = request("/v1/iot/active_air_raid_alerts_by_oblast.json", token, lastModified)
        return AirAlertFetch(
            states = if (response.notModified) null else AlertsInUaParser.parseIot(response.body),
            lastModified = response.lastModified,
        )
    }

    override fun active(token: String): List<AirAlertPeriod> =
        AlertsInUaParser.parsePeriods(request("/v1/alerts/active.json", token).body)

    /** The full list of active alerts, asked with If-Modified-Since so an unchanged list costs no body and no parsing. */
    fun activeDetail(token: String, lastModified: String?): ActiveAlertsFetch {
        val response = request("/v1/alerts/active.json", token, lastModified)
        return ActiveAlertsFetch(if (response.notModified) null else AlertsInUaParser.parseActive(response.body), response.lastModified)
    }

    override fun history(token: String, oblastUid: String): List<AirAlertPeriod> {
        require(oblastUid in AlertsInUaParser.oblastUids)
        return AlertsInUaParser.parsePeriods(request("/v1/regions/$oblastUid/alerts/month_ago.json", token).body)
    }

    private fun request(path: String, token: String, lastModified: String? = null): SourceResponse =
        http.get("https://api.alerts.in.ua$path", "Bearer $token", lastModified)
}
