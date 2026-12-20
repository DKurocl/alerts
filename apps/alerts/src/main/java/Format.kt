package ua.olex.alerts

import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.outageZone
import ua.olex.family.Glyph
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "1 h 20 min", "45 min", "2 d 3 h": the length of a stretch of time in the fewest words. */
internal fun Duration.words(): String {
    val minutes = toMinutes().coerceAtLeast(0)
    return when {
        minutes < 1 -> "under a minute"
        minutes < 60 -> "$minutes min"
        minutes < 24 * 60 -> "${minutes / 60} h" + (minutes % 60).let { if (it == 0L) "" else " $it min" }
        else -> "${minutes / (24 * 60)} d" + (minutes / 60 % 24).let { if (it == 0L) "" else " $it h" }
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val snapshotClock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
private val dayClock = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)

internal fun Instant.clock(): String = atZone(outageZone).format(clock)
// The source can publish several distinct snapshots in a single displayed minute.
internal fun Instant.reportTime(now: Instant): String {
    val stamp = atZone(outageZone)
    return if (stamp.toLocalDate() == now.atZone(outageZone).toLocalDate()) stamp.format(snapshotClock)
        else dayClock()
}
internal fun Instant.dayClock(): String = atZone(outageZone).format(dayClock)

/** "14:02", or "yesterday 23:10"-style with the date once it is not today, so an old time is never mistaken for a fresh one. */
internal fun Instant.checkedAt(now: Instant): String =
    if (atZone(outageZone).toLocalDate() == now.atZone(outageZone).toLocalDate()) clock() else dayClock()

internal data class AlertLook(val headline: String, val detail: String, val glyph: Glyph)

internal fun look(state: AirAlertState?): AlertLook = when (state) {
    AirAlertState.ACTIVE -> AlertLook("Air alert", "In the whole oblast", Glyph.WARNING)
    // Not the warning triangle: at home PARTIAL means "elsewhere in the oblast", and it must not look like an alert here.
    AirAlertState.PARTIAL -> AlertLook("Alert in part of the oblast", "Some districts", Glyph.RADAR)
    AirAlertState.NO_ALERT_REPORTED -> AlertLook("No alert reported", "", Glyph.CHECK_CIRCLE)
    AirAlertState.UNKNOWN, null -> AlertLook("Alert status unknown", "Not checked yet", Glyph.HELP)
}

internal val oblastNames: Map<String, String> = mapOf(
    "29" to "Crimea", "8" to "Volyn", "4" to "Vinnytsia", "9" to "Dnipropetrovsk", "28" to "Donetsk", "10" to "Zhytomyr",
    "11" to "Zakarpattia", "12" to "Zaporizhzhia", "13" to "Ivano-Frankivsk", "31" to "Kyiv city", "14" to "Kyiv",
    "15" to "Kirovohrad", "16" to "Luhansk", "27" to "Lviv", "17" to "Mykolaiv", "18" to "Odesa", "19" to "Poltava",
    "5" to "Rivne", "30" to "Sevastopol", "20" to "Sumy", "21" to "Ternopil", "22" to "Kharkiv", "23" to "Kherson",
    "3" to "Khmelnytskyi", "24" to "Cherkasy", "26" to "Chernivtsi", "25" to "Chernihiv",
)

internal const val HOME_OBLAST = "3"

/** The raions of the home oblast, as the alert feed names them. */
internal val HOME_RAIONS = listOf("Кам'янець-Подільський район", "Хмельницький район", "Шепетівський район")
