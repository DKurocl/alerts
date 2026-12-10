package ua.olex.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageReminder
import ua.olex.alerts.model.ReminderKind
import ua.olex.alerts.model.ReminderPlanner
import ua.olex.alerts.model.outageZone
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

internal class OutageAlarms(private val context: Context) {
    private val repository = AlertsRepository.Provider.get(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    suspend fun reschedule() = lock.withLock {
        val canSchedule = alarms.canScheduleExactAlarms()
        val reminders = if (canSchedule) ReminderPlanner.plan(Instant.now(), selectedIntervals()) else emptyList()
        updateLive()
        rescheduleBack(canSchedule)
        rescheduleEdge(canSchedule)
        for (kind in ReminderKind.entries) {
            val reminder = reminders.firstOrNull { it.kind == kind }
            if (reminder == null) {
                pending(kind, null, PendingIntent.FLAG_NO_CREATE)?.let {
                    alarms.cancel(it)
                    it.cancel()
                }
                continue
            }
            val intent = requireNotNull(pending(kind, reminder, PendingIntent.FLAG_UPDATE_CURRENT))
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at.toEpochMilli(), intent)
            } catch (_: SecurityException) {
                intent.cancel()
            }
        }
    }

    /** The ongoing notice while a planned outage runs, or none; and no reminder left for an outage that has begun or was dropped. */
    private suspend fun updateLive() {
        val now = Instant.now()
        val planned = ua.olex.alerts.model.mergeOutages(selectedIntervals().filter { it.kind == ua.olex.alerts.model.OutageKind.PLANNED })
        val current = if (repository.preferences.snapshot().powerBack) planned.firstOrNull { now in it } else null
        val notices = AlertNotifications(context)
        if (current != null) notices.powerOff(current.start, current.end, now) else notices.powerOffClear()
        notices.outageCheck(planned.map { it.start }.toSet(), now)
    }

    /**
     * The widget and the tile are redrawn by the poller only when the alert changes, so nothing would redraw them when the power goes off
     * or comes back by the schedule. One alarm at the next edge of any outage does: exact when the phone allows it, else the system's own timing.
     */
    private suspend fun rescheduleEdge(canSchedule: Boolean) {
        val now = Instant.now()
        val edge = selectedIntervals().flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull()
        if (edge == null) {
            pendingEdge(PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
            return
        }
        val intent = requireNotNull(pendingEdge(PendingIntent.FLAG_UPDATE_CURRENT))
        try {
            if (canSchedule) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC, edge.toEpochMilli(), intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC, edge.toEpochMilli(), intent)
        } catch (_: SecurityException) {
            intent.cancel()
        }
    }

    suspend fun deliverEdge() {
        AlertSurfaces.refresh(context)
        reschedule()
    }

    /** The one alarm for the next planned end of an outage, when the owner wants the notice. */
    private suspend fun rescheduleBack(canSchedule: Boolean) {
        val end = if (canSchedule && repository.preferences.snapshot().powerBack) ReminderPlanner.nextReturn(Instant.now(), selectedIntervals()) else null
        if (end == null) {
            pendingBack(0L, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
            return
        }
        val intent = requireNotNull(pendingBack(end.toEpochMilli(), PendingIntent.FLAG_UPDATE_CURRENT))
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end.toEpochMilli(), intent)
        } catch (_: SecurityException) {
            intent.cancel()
        }
    }

    suspend fun deliverBack(end: Instant) {
        val now = Instant.now()
        val stillPlanned = ReminderPlanner.nextReturn(end.minusSeconds(60), selectedIntervals()) == end
        if (stillPlanned && repository.preferences.snapshot().powerBack && now >= end.minusSeconds(2) && Duration.between(end, now) <= Duration.ofMinutes(2)) {
            AlertNotifications(context).powerBack(end)
        }
        reschedule()
    }

    suspend fun deliver(kind: ReminderKind, outage: Instant) {
        val selected = selectedIntervals()
        val now = Instant.now()
        val planned = ReminderPlanner.plan(outage.minus(kind.lead), selected)
            .firstOrNull { it.outageStart == outage && it.kind == kind }
        if (planned != null && now >= planned.at.minusSeconds(2) && now < outage) {
            if (kind == ReminderKind.CHARGE) {
                val percent = context.getSystemService(BatteryManager::class.java)
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                val threshold = repository.preferences.snapshot().chargeThreshold
                if (percent in 0..100 && ReminderPlanner.shouldCharge(now, outage, percent, threshold)) {
                    AlertNotifications(context).outage(planned, percent)
                }
            } else if (Duration.between(planned.at, now) <= Duration.ofMinutes(2)) {
                AlertNotifications(context).outage(planned, null)
            }
        }
        reschedule()
    }

    private suspend fun selectedIntervals(): List<OutageInterval> {
        val queue = repository.preferences.snapshot().queue ?: return emptyList()
        return repository.scheduleNow(LocalDate.now(outageZone)).filter { it.queue == queue }
            .flatMap { it.intervals }
    }

    private fun pendingEdge(flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 931, Intent(context, OutageAlarmReceiver::class.java).setAction(ACTION_EDGE), flags or PendingIntent.FLAG_IMMUTABLE)

    private fun pendingBack(end: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 930, Intent(context, OutageAlarmReceiver::class.java).setAction(ACTION_BACK).putExtra(EXTRA_START, end),
            flags or PendingIntent.FLAG_IMMUTABLE)

    private fun pending(kind: ReminderKind, reminder: OutageReminder?, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 920 + kind.ordinal, Intent(context, OutageAlarmReceiver::class.java)
            .setAction(ACTION).putExtra(EXTRA_KIND, kind.name)
            .putExtra(EXTRA_START, reminder?.outageStart?.toEpochMilli() ?: 0L),
            flags or PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACTION = "ua.olex.alerts.OUTAGE"
        const val ACTION_BACK = "ua.olex.alerts.OUTAGE_BACK"
        const val ACTION_EDGE = "ua.olex.alerts.OUTAGE_EDGE"
        const val EXTRA_KIND = "kind"
        const val EXTRA_START = "start"
        private val lock = Mutex()
    }
}

class OutageAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val outgoing = goAsync()
        val application = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val alarms = OutageAlarms(application)
                if (action == OutageAlarms.ACTION) {
                    val kind = ReminderKind.entries.firstOrNull { it.name == intent.getStringExtra(OutageAlarms.EXTRA_KIND) }
                    val start = intent.getLongExtra(OutageAlarms.EXTRA_START, 0)
                    if (kind != null && start > 0) alarms.deliver(kind, Instant.ofEpochMilli(start))
                } else if (action == OutageAlarms.ACTION_EDGE) {
                    alarms.deliverEdge()
                } else if (action == OutageAlarms.ACTION_BACK) {
                    val end = intent.getLongExtra(OutageAlarms.EXTRA_START, 0)
                    if (end > 0) alarms.deliverBack(Instant.ofEpochMilli(end))
                } else if (action == ClassAlarms.ACTION) {
                    val start = intent.getLongExtra(OutageAlarms.EXTRA_START, 0)
                    if (start > 0) ClassAlarms(application).deliver(Instant.ofEpochMilli(start))
                } else {
                    if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                        AlertPolling.restoreMode(application)
                    }
                    alarms.reschedule()
                    ClassAlarms(application).reschedule()
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                android.util.Log.w("OutageAlarms", "alarm not delivered", error)
            } finally {
                outgoing.finish()
            }
        }
    }
}
