package ua.olex.alerts.sources

import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleDay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * The outage schedule as the relay read it from the operator's page (outages.json, written by OutageWatch every five minutes). The
 * phone takes it as it is, so when the page changes its wording only the relay needs a new build; the phone reads the page itself only
 * when this is missing, stale or the relay could not read the page.
 */
object RelaySchedule {
    const val URL = "https://92.5.67.232/civil/outages.json"
    /** The relay reads every five minutes: a read older than this means it stopped. */
    val FRESH: Duration = Duration.ofMinutes(15)

    /** The days in [text] from [today] on, or null when the relay has no fresh readable schedule for today. */
    fun parse(text: String, today: LocalDate, now: Instant): List<ScheduleDay>? {
        val root = parseJson(text).asJsonObject
        if (root.req("version").asInt != 1) return null
        val readAt = root.get("scheduleReadAt")?.takeIf { !it.isJsonNull }?.asLong ?: return null
        if (readAt <= 0 || Duration.between(Instant.ofEpochMilli(readAt), now).abs() > FRESH) return null
        if (root.text("scheduleState") == "failed") return null
        val days = root.get("days")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val read = days.map { it.asJsonObject }.mapNotNull { day ->
            val date = LocalDate.parse(day.req("date").asString)
            if (date < today) return@mapNotNull null
            val queues = day.req("queues").asJsonObject.entrySet().associate { (key, value) ->
                requireNotNull(QueueId.parse(key)) { "Unknown subqueue" } to value.asJsonArray.map { row ->
                    val r = row.asJsonArray
                    OutageInterval(Instant.ofEpochMilli(r[0].asLong), Instant.ofEpochMilli(r[1].asLong), OutageKind.valueOf(r[2].asString))
                }
            }
            val unreadable = day.get("unreadable")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { QueueId.parse(it.asString) }?.toSet().orEmpty()
            ScheduleDay(date, queues, unreadable)
        }
        return read.takeIf { days -> days.any { it.date == today } }
    }
}
