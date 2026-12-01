package ua.olex.alerts.sources

import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertPeriod
import ua.olex.alerts.model.AirAlertState
import java.time.Instant
import java.time.format.DateTimeParseException

data class OblastAlert(val state: AirAlertState, val level: AirAlertLevel? = null)

object AlertsInUaParser {
    val oblastUids = listOf(
        "29", "8", "4", "9", "28", "10", "11", "12", "13", "31", "14", "15", "16", "27",
        "17", "18", "19", "5", "30", "20", "21", "22", "23", "3", "24", "26", "25",
    )
    private val oblastNames = listOf(
        "Автономна Республіка Крим", "Волинська область", "Вінницька область",
        "Дніпропетровська область", "Донецька область", "Житомирська область",
        "Закарпатська область", "Запорізька область", "Івано-Франківська область", "м. Київ",
        "Київська область", "Кіровоградська область", "Луганська область", "Львівська область",
        "Миколаївська область", "Одеська область", "Полтавська область", "Рівненська область",
        "м. Севастополь", "Сумська область", "Тернопільська область", "Харківська область",
        "Херсонська область", "Хмельницька область", "Черкаська область", "Чернівецька область",
        "Чернігівська область",
    ).zip(oblastUids).toMap()

    fun oblastUid(name: String): String? = oblastNames[name]

    fun parseIot(body: String, withLevels: Boolean = false): Map<String, OblastAlert> {
        val json = parseJson(body)
        if (!json.isJsonPrimitive || !json.asJsonPrimitive.isString || json.asString.length != oblastUids.size) {
            throw SourceFormatException("Expected a JSON string with ${oblastUids.size} oblast statuses.")
        }
        return oblastUids.zip(json.asString.map { code ->
            when {
                code == 'N' -> OblastAlert(AirAlertState.NO_ALERT_REPORTED)
                code == 'P' -> OblastAlert(AirAlertState.PARTIAL)
                code == 'A' && !withLevels -> OblastAlert(AirAlertState.ACTIVE)
                code == 'R' && withLevels -> OblastAlert(AirAlertState.ACTIVE, AirAlertLevel.RED)
                code == 'Y' && withLevels -> OblastAlert(AirAlertState.ACTIVE, AirAlertLevel.YELLOW)
                else -> throw SourceFormatException("Unrecognized oblast status: $code")
            }
        }).toMap()
    }

    fun parsePeriods(body: String): List<AirAlertPeriod> {
        val root = parseJson(body).objectValue("Alerts response")
        val alerts = root.get("alerts")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw SourceFormatException("Missing alerts array.")
        return alerts.mapNotNull { element ->
            val row = element.objectValue("Alert")
            if (row.requiredText("alert_type") != "air_raid") return@mapNotNull null
            val location = row.id("location_uid") ?: throw SourceFormatException("Missing location_uid.")
            val scope = row.requiredText("location_type")
            val oblast = oblastNames[row.text("location_oblast")]
                ?: row.id("location_oblast_uid")?.takeIf { it in oblastUids && it != location }
                ?: location.takeIf { (scope == "oblast" || scope == "city") && it in oblastUids }
            val start = timestamp(row.requiredText("started_at"), "started_at")
            val end = row.text("finished_at")?.let { timestamp(it, "finished_at") }
            if (end != null && end < start) throw SourceFormatException("Alert ends before it starts.")
            AirAlertPeriod(
                id = row.id("id") ?: throw SourceFormatException("Missing alert id."),
                oblastUid = oblast,
                locationUid = location,
                startedAt = start,
                finishedAt = end,
                level = when (row.text("alert_level")) {
                    null -> null
                    "red" -> AirAlertLevel.RED
                    "yellow" -> AirAlertLevel.YELLOW
                    else -> throw SourceFormatException("Unrecognized alert level.")
                },
            )
        }
    }

    fun parseError(body: String): String = parseJson(body).objectValue("Error response").requiredText("message")

    private fun timestamp(value: String, key: String): Instant = try {
        Instant.parse(value)
    } catch (_: DateTimeParseException) {
        throw SourceFormatException("Invalid $key timestamp.")
    }
}
