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

    private fun pending(kind: ReminderKind, reminder: OutageReminder?, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 920 + kind.ordinal, Intent(context, OutageAlarmReceiver::class.java)
            .setAction(ACTION).putExtra(EXTRA_KIND, kind.name)
            .putExtra(EXTRA_START, reminder?.outageStart?.toEpochMilli() ?: 0L),
            flags or PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACTION = "ua.olex.alerts.OUTAGE"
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
                } else if (action == ClassAlarms.ACTION) {
                    val start = intent.getLongExtra(OutageAlarms.EXTRA_START, 0)
                    if (start > 0) ClassAlarms(application).deliver(Instant.ofEpochMilli(start))
                } else {
                    alarms.reschedule()
                    ClassAlarms(application).reschedule()
                }
            } finally {
                outgoing.finish()
            }
        }
    }
}
