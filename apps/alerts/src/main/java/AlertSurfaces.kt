package ua.olex.alerts

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import kotlinx.coroutines.flow.first
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.toDays
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.scheduledPowerAt
import java.time.Duration
import java.time.Instant

internal enum class Tone { CALM, PARTIAL, YELLOW, ALERT, UNKNOWN;
    val localAlert: Boolean get() = this == ALERT || this == YELLOW
}

internal data class WidgetPower(val time: String, val ending: Boolean) {
    val label: String get() = if (ending) "To $time" else "Off $time"
}

/** What the tile and the widget say, built from the cache alone so neither ever waits for the network. Times are clock times: a countdown would be wrong a minute later and nothing refreshes them on a timer. */
internal data class SurfaceContent(val tone: Tone, val state: String, val power: String, val next: String, val checked: String,
    val nextStart: String? = null, val alertSince: String? = null, val singlePower: WidgetPower? = null, val lastRead: String? = null,
    val level: AirAlertLevel? = null, val nearbyCount: Int = 0, val regionalOnly: Boolean = false) {
    val singleLabel: String get() = when (tone) {
        Tone.CALM -> "No alert"
        Tone.PARTIAL -> if (regionalOnly) "Oblast" else "Nearby"
        Tone.YELLOW -> "Yellow alert"
        Tone.ALERT -> if (level == AirAlertLevel.RED) "Red alert" else "Air alert"
        Tone.UNKNOWN -> if (checked.isBlank()) "No data" else "Unknown"
    }
    fun detailLine(): String? = when (tone) {
        Tone.ALERT, Tone.YELLOW -> alertSince?.let { "Since $it" }
        Tone.CALM -> singlePower?.label
        Tone.UNKNOWN -> lastRead
        Tone.PARTIAL -> when (nearbyCount) {
            0 -> null
            1 -> "1 raion"
            else -> "$nearbyCount raions"
        }
    }
    val singleDescription: String get() = listOfNotNull(
        if (tone.localAlert && !regionalOnly) singleLabel else state, detailLine().takeIf { tone.localAlert || tone == Tone.PARTIAL },
        checked.takeIf(String::isNotBlank), nextStart?.takeIf { singlePower != null },
        "Tap to refresh").joinToString(". ")
    val widgetTitle: String get() = if (tone.localAlert && !regionalOnly) singleLabel else
        state.replace("Last known: ", "Last: ").removeSuffix(" · Yellow level")
    val widgetFooter: String get() = checked.ifBlank { next }
    val compactDetail: String get() = checked.ifBlank { nextStart ?: power }
    val tileSubtitle: String get() = when (compactDetail) {
        "Choose your subqueue" -> "No queue"
        "No schedule yet" -> "No schedule"
        else -> compactDetail
    }
    val description: String get() = listOf("Khmelnytskyi oblast", state, power, next, checked).filter { it.isNotBlank() }.joinToString(". ")
}

internal object AlertSurfaces {
    fun content(air: AirSnapshot?, mode: PollMode, queue: QueueId?, rows: List<QueueSchedule>, now: Instant, raion: String = ua.olex.alerts.data.DEFAULT_RAION, nearbyFull: Boolean = false, readFailed: Boolean = false): SurfaceContent {
        val value = air?.home(raion, nearbyFull)
        val regionalOnly = air?.hasUnspecifiedRaion(HOME_OBLAST) == true
        val (fresh, headline) = when {
            air == null -> Tone.UNKNOWN to "No data yet"
            value == AirAlertState.ACTIVE -> (if (air.isYellowAtHome(raion)) Tone.YELLOW else Tone.ALERT) to homeHeadline(air, raion)
            value == AirAlertState.PARTIAL -> Tone.PARTIAL to "Alert nearby"
            value == AirAlertState.NO_ALERT_REPORTED -> Tone.CALM to "No alert"
            else -> Tone.UNKNOWN to "Unknown"
        }
        // An answer older than its mode's validity must not look current: the grey of "unknown", as in the app.
        val stale = air?.requiresCacheLabel(now, mode, readFailed) == true
        val tone = if (stale) Tone.UNKNOWN else fresh
        // An old answer says so in its own words, as in the app: "Last known", never a plain "No alert" that looks current.
        val state = if (regionalOnly) "Alert in the oblast" else headline
        val shown = if (stale) "Last known: " + state.replaceFirstChar { it.lowercase() } else state
        val checked = if (air != null && stale) "Checked ${air.checkedAt.checkedAt(now)}" else ""
        val today = now.atZone(outageZone).toLocalDate()
        val lastRead = air?.checkedAt?.takeIf { stale && it <= now }?.let {
            val date = it.atZone(outageZone).toLocalDate()
            if (date == today) "Last " + it.clock() else date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
        }
        // The small widget may display only the start reported for this very raion.
        val since = air?.activeRaions?.get("$HOME_OBLAST/$raion")?.takeIf {
            tone.localAlert && it <= air.checkedAt && it.atZone(outageZone).toLocalDate() == today
        }?.clock()
        val level = air?.levelOf("$HOME_OBLAST/$raion")?.takeIf { tone.localAlert }
        val nearbyCount = if (tone == Tone.PARTIAL) air?.homeRaions()?.count { it != raion } ?: 0 else 0
        val base = SurfaceContent(tone, shown, "Choose your subqueue", "", checked, alertSince = since,
            lastRead = lastRead, level = level, nearbyCount = nearbyCount, regionalOnly = regionalOnly)
        if (queue == null) return base
        val (current, upcoming) = outagesAround(rows, queue, now)
        val schedule = scheduledPowerAt(rows.toDays(), queue, now)
        val power = when (schedule) {
            ScheduledPower.PLANNED_OUTAGE -> current?.let { "Planned outage to ${it.end.clock()}" } ?: "Planned outage"
            ScheduledPower.POSSIBLE_OUTAGE -> "Possible outage"
            ScheduledPower.NO_SCHEDULED_OUTAGE -> "No planned outage now"
            ScheduledPower.UNKNOWN -> "No schedule yet"
        }
        val next = upcoming?.let {
            val tomorrow = it.start.atZone(outageZone).toLocalDate() != now.atZone(outageZone).toLocalDate()
            "Next planned ${it.start.clock()}-${it.end.clock()}" + if (tomorrow) " tomorrow" else ""
        } ?: ""
        // A later planned window should never displace a possible outage in progress.
        val changeAt = if (schedule == ScheduledPower.POSSIBLE_OUTAGE) null else current?.end ?: upcoming?.start
        val nextStart = changeAt?.let { change ->
            val day = if (change.atZone(outageZone).toLocalDate() == now.atZone(outageZone).toLocalDate()) "" else
                " " + change.atZone(outageZone).format(java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.ENGLISH))
            val label = if (current == null) "Planned" else "Plan ends"
            "$label ${change.clock()}$day"
        }
        // One short line fits below the state. Never imply a different day's plan is today's.
        val singlePower = changeAt?.takeIf {
            tone == Tone.CALM && schedule != ScheduledPower.UNKNOWN && it.atZone(outageZone).toLocalDate() == today
        }?.let { WidgetPower(it.clock(), ending = current != null) }
        return base.copy(power = power, next = next, nextStart = nextStart, singlePower = singlePower)
    }

    suspend fun current(context: Context): SurfaceContent {
        val repository = AlertsRepository.Provider.get(context)
        val settings = repository.preferences.snapshot()
        val now = Instant.now()
        val rows = repository.scheduleNow(now.atZone(outageZone).toLocalDate())
        return content(repository.currentAir.first(), settings.mode, settings.queue, rows, now, settings.raion, settings.nearbyFull, repository.alertStatus.value.civilReadFailed)
    }

    /** Called when the poller sees a change or a schedule changes: redraws the widgets and asks the tile to read again. */
    suspend fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, AlertWidget::class.java))
        val small = manager.getAppWidgetIds(ComponentName(context, SmallAlertWidget::class.java))
        if (ids.isNotEmpty() || small.isNotEmpty()) {
            val content = current(context)
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, AlertWidget.sized(context, content))
            if (small.isNotEmpty()) manager.updateAppWidget(small, AlertWidget.singleViews(context, content))
        }
        TileService.requestListeningState(context, ComponentName(context, AlertTile::class.java))
    }
}
