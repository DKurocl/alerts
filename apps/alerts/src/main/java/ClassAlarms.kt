package ua.olex.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.first
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.data.parseTimetable
import java.time.Duration
import java.time.Instant

/** One exact alarm, ten minutes before the next class; each delivery sets the one after it. */
internal class ClassAlarms(private val context: Context) {
    private val repository = AlertsRepository.Provider.get(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    suspend fun reschedule(now: Instant = Instant.now()) {
        val settings = repository.preferences.snapshot()
        val next = if (settings.classReminders && alarms.canScheduleExactAlarms()) nextAfter(now) else null
        if (next == null) {
            pending(0L, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
            return
        }
        val intent = requireNotNull(pending(next.toEpochMilli(), PendingIntent.FLAG_UPDATE_CURRENT))
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.minus(LEAD).toEpochMilli(), intent)
        } catch (_: SecurityException) {
            intent.cancel()
        }
    }

    suspend fun deliver(start: Instant) {
        val settings = repository.preferences.snapshot()
        val now = Instant.now()
        val slot = parseTimetable(settings.timetableJson).upcoming(now, settings.weekShift, settings.fridayOffset)
        // Only the class this alarm was set for, and only while it has not started yet (a late alarm stays quiet).
        if (settings.classReminders && slot != null && slot.start == start && now < start) {
            val air = repository.currentAir.first()?.takeIf { it.isFresh(now, settings.mode) }
                ?.home(settings.raion, settings.nearbyFull)
            // A failed optional lookup must never swallow the original class reminder.
            val overlap = try {
                if (settings.queue == null) null else classConflict(slot, settings.queue, repository.scheduleNow(slot.date), now)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                null
            }
            AlertNotifications(context).classSoon(slot, air == AirAlertState.ACTIVE, overlap)
        }
        reschedule(maxOf(now, start))
    }

    private suspend fun nextAfter(now: Instant): Instant? {
        val settings = repository.preferences.snapshot()
        return parseTimetable(settings.timetableJson).upcoming(now.plus(LEAD), settings.weekShift, settings.fridayOffset)
            ?.start?.takeIf { it.minus(LEAD) > now }
    }

    private fun pending(start: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 940, Intent(context, OutageAlarmReceiver::class.java)
            .setAction(ACTION).putExtra(OutageAlarms.EXTRA_START, start), flags or PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACTION = "ua.olex.alerts.CLASS"
        val LEAD: Duration = Duration.ofMinutes(10)
    }
}
