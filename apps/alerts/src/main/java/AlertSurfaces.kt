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
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.scheduledPowerAt
import java.time.Duration
import java.time.Instant

internal enum class Tone { CALM, PARTIAL, ALERT, UNKNOWN }

/** What the tile and the widget say, built from the cache alone so neither ever waits for the network. Times are clock times: a countdown would be wrong a minute later and nothing refreshes them on a timer. */
internal data class SurfaceContent(val tone: Tone, val state: String, val power: String, val next: String, val checked: String) {
    val tileSubtitle: String get() = listOf(state, next.removePrefix("Next outage ").takeIf { it.isNotBlank() && next.startsWith("Next") }?.let { "outage $it" }).filterNotNull().joinToString(", ")
    val description: String get() = listOf("Khmelnytska oblast", state, power, next, checked).filter { it.isNotBlank() }.joinToString(". ")
}

internal object AlertSurfaces {
    fun content(air: AirSnapshot?, mode: PollMode, queue: QueueId?, rows: List<QueueSchedule>, now: Instant, raion: String = ua.olex.alerts.data.DEFAULT_RAION, nearbyFull: Boolean = false): SurfaceContent {
        val value = air?.home(raion, nearbyFull)
        val (fresh, state) = when {
            air == null -> Tone.UNKNOWN to "No data yet"
            value == AirAlertState.ACTIVE -> Tone.ALERT to "Air alert"
            value == AirAlertState.PARTIAL -> Tone.PARTIAL to "Alert nearby"
            value == AirAlertState.NO_ALERT_REPORTED -> Tone.CALM to "No alert"
            else -> Tone.UNKNOWN to "Unknown"
        }
        // An answer older than its mode's validity must not look current: the grey of "unknown", as in the app.
        val stale = air != null && !air.isFresh(now, mode)
        val tone = if (stale) Tone.UNKNOWN else fresh
        // An old answer says so in its own words, as in the app: "Last known", never a plain "No alert" that looks current.
        val shown = if (stale && air != null) "Last known: " + state.replaceFirstChar { it.lowercase() } else state
        val checked = if (air != null && stale) "Checked ${air.checkedAt.checkedAt(now)}" else ""
        if (queue == null) return SurfaceContent(tone, shown, "Choose your subqueue", "", checked)
        val power = when (scheduledPowerAt(rows.toDays(), queue, now)) {
            ScheduledPower.PLANNED_OUTAGE -> outagesAround(rows, queue, now).first?.let { "Power off until ${it.end.clock()}" } ?: "Power off"
            ScheduledPower.POSSIBLE_OUTAGE -> "Power may be off"
            ScheduledPower.NO_SCHEDULED_OUTAGE -> "Power on"
            ScheduledPower.UNKNOWN -> "No schedule yet"
        }
        val next = outagesAround(rows, queue, now).second?.let {
            val tomorrow = it.start.atZone(outageZone).toLocalDate() != now.atZone(outageZone).toLocalDate()
            "Next outage ${it.start.clock()}-${it.end.clock()}" + if (tomorrow) " tomorrow" else ""
        } ?: if (power == "No schedule yet" || power.startsWith("Power off")) "" else "No outage planned"
        return SurfaceContent(tone, shown, power, next, checked)
    }

    suspend fun current(context: Context): SurfaceContent {
        val repository = AlertsRepository.Provider.get(context)
        val settings = repository.preferences.snapshot()
        val now = Instant.now()
        val rows = repository.scheduleNow(now.atZone(outageZone).toLocalDate())
        return content(repository.currentAir.first(), settings.mode, settings.queue, rows, now, settings.raion, settings.nearbyFull)
    }

    /** Called when the poller sees a change or a schedule changes: redraws the widgets and asks the tile to read again. */
    suspend fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, AlertWidget::class.java))
        if (ids.isNotEmpty()) manager.updateAppWidget(ids, AlertWidget.views(context, current(context)))
        TileService.requestListeningState(context, ComponentName(context, AlertTile::class.java))
    }
}
