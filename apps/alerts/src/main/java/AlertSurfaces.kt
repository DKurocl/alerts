package ua.olex.alerts

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.data.toDays
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.scheduledPowerAt
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class AmbientData(
    val air: AirAlertState?,
    val airCheckedAt: Instant?,
    val currentAir: AirAlertState?,
    val power: ScheduledPower,
    val nextOutage: Instant?,
    val evaluatedAt: Instant,
)

internal fun ambientData(
    now: Instant,
    preferences: AlertSettings,
    snapshot: AirSnapshot?,
    source: SourceStatus,
    schedules: List<QueueSchedule>,
): AmbientData {
    val report = snapshot.takeIf { preferences.hasToken }
    val air = report?.states?.get(AlertPolling.KH_MELNYTSKA_UID)?.takeUnless { it == AirAlertState.UNKNOWN }
    val fresh = report?.isFresh(now, preferences.mode) == true && source == SourceStatus.AVAILABLE
    val queue = preferences.queue
    val rows = schedules.filter { it.queue == queue }
    val next = rows.asSequence().flatMap { it.intervals.asSequence() }
        .filter { it.kind == OutageKind.PLANNED && it.start > now }.minOfOrNull { it.start }
    return AmbientData(air, report?.checkedAt, air.takeIf { fresh },
        if (queue == null) ScheduledPower.UNKNOWN else scheduledPowerAt(rows.toDays(), queue, now), next, now)
}

private suspend fun readAmbient(context: Context): AmbientData {
    val repo = AlertsRepository.Provider.get(context)
    val now = Instant.now()
    return ambientData(now, repo.preferences.snapshot(), repo.currentAir.first(), repo.alertStatus.value,
        repo.scheduleNow(now.atZone(outageZone).toLocalDate()))
}

class AlertsTileService : TileService() {
    private var read: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        read?.cancel()
        read = CoroutineScope(Dispatchers.Main).launch {
            val content = readAmbient(applicationContext)
            val status = content.currentAir
            val text = status.reportLabel()
            val outage = content.nextOutage?.let { "Outage ${it.atZone(outageZone).format(shortTime)}" }
            qsTile?.apply {
                label = "Alerts"
                subtitle = if (outage == null) text else "$text · $outage"
                contentDescription = if (outage == null) text else "$text. Next scheduled $outage."
                state = if (status == AirAlertState.ACTIVE || status == AirAlertState.PARTIAL)
                    Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                updateTile()
            }
        }
    }

    override fun onStopListening() {
        read?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        startActivityAndCollapse(openAlerts(this))
    }
}

class AlertsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = renderAlertsWidget(context, readAmbient(context))
                manager.updateAppWidget(ids, views)
            } finally {
                result.finish()
            }
        }
    }
}

internal object AlertSurfaces {
    private var previous: SurfaceRevision? = null
    private val mutex = kotlinx.coroutines.sync.Mutex()

    suspend fun update(context: Context) {
        mutex.lock()
        try {
            val manager = AppWidgetManager.getInstance(context)
            val widget = ComponentName(context, AlertsWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(widget)
            if (ids.isEmpty()) return
            val content = readAmbient(context)
            val revision = SurfaceRevision(content.air, content.power, content.nextOutage)
            if (previous == revision) return
            manager.updateAppWidget(ids, renderAlertsWidget(context, content))
            previous = revision
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Widget availability must not interrupt polling or alarm delivery.
        } finally {
            mutex.unlock()
        }
    }

    private data class SurfaceRevision(
        val air: AirAlertState?,
        val power: ScheduledPower,
        val nextOutage: Instant?,
    )
}

internal fun renderAlertsWidget(context: Context, content: AmbientData): RemoteViews =
    RemoteViews(context.packageName, R.layout.alerts_widget).apply {
        val airTime = content.airCheckedAt?.atZone(outageZone)?.format(widgetTime)
        val air = if (content.air == null || airTime == null) "Air report unavailable"
            else "${content.air.reportLabel()} · $airTime"
        val power = when (content.power) {
            ScheduledPower.PLANNED_OUTAGE -> "Outage scheduled"
            ScheduledPower.POSSIBLE_OUTAGE -> "Possible outage"
            ScheduledPower.NO_SCHEDULED_OUTAGE -> "No outage scheduled"
            ScheduledPower.UNKNOWN -> "Schedule unavailable"
        }
        val checked = content.evaluatedAt.atZone(outageZone).format(widgetTime)
        val next = content.nextOutage?.atZone(outageZone)?.format(widgetTime)
        setTextViewText(R.id.widget_air, air)
        setTextViewText(R.id.widget_power, "$power · $checked")
        setTextViewText(R.id.widget_next, next?.let { "Next planned · $it" } ?: "No upcoming window in the saved schedule")
        setOnClickPendingIntent(R.id.widget_root, openAlerts(context))
    }

private fun AirAlertState?.reportLabel(): String = when (this) {
    AirAlertState.ACTIVE -> "Air alert reported"
    AirAlertState.PARTIAL -> "Partial air alert reported"
    AirAlertState.NO_ALERT_REPORTED -> "No air alert reported"
    else -> "Air status unavailable"
}

private fun openAlerts(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

private val shortTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val widgetTime = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
