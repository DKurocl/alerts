package ua.olex.alerts

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import ua.olex.alerts.model.ScheduleChange
import android.media.RingtoneManager
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageReminder
import ua.olex.alerts.model.ReminderKind
import ua.olex.alerts.model.outageZone
import java.time.format.DateTimeFormatter
import java.util.Locale

internal class AlertNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val opensApp = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun live(): Notification {
        manager.createNotificationChannel(NotificationChannel(LIVE_CHANNEL, "Live monitoring", NotificationManager.IMPORTANCE_LOW))
        return notification(LIVE_CHANNEL, "Alerts is monitoring", "Checking air alerts and outage schedules")
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }

    fun air(previous: AirAlertState?, current: AirAlertState, alarmStream: Boolean) {
        if (previous == null || previous == AirAlertState.UNKNOWN) return
        val wasAlert = previous == AirAlertState.ACTIVE || previous == AirAlertState.PARTIAL
        val isAlert = current == AirAlertState.ACTIVE || current == AirAlertState.PARTIAL
        if (wasAlert == isAlert || current == AirAlertState.UNKNOWN) return
        if (isAlert) alertStarted(current == AirAlertState.PARTIAL, alarmStream, test = false) else allClear()
    }

    /** The real alert notification, on the real channel, marked as a test: it proves the sound and the Live Update work. */
    fun test(alarmStream: Boolean) = alertStarted(partial = false, alarmStream = alarmStream, test = true)

    private fun alertStarted(partial: Boolean, alarmStream: Boolean, test: Boolean) {
        val channelId = if (alarmStream) "air_alarm" else "air_alerts"
        val channel = NotificationChannel(channelId, if (alarmStream) "Air alerts (alarm sound)" else "Air alerts",
            NotificationManager.IMPORTANCE_HIGH)
        if (alarmStream) channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        manager.createNotificationChannel(channel)
        val where = if (partial) "Some districts of Khmelnytska oblast" else "Khmelnytska oblast"
        val shelters = PendingIntent.getActivity(context, 1,
            Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode("укриття")}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        // While the alert lasts it is a Live Update: pinned, with a running timer, and a chip in the Pixel status bar.
        val builder = notification(channelId, if (test) "Test: air alert reported" else "Air alert reported",
            if (test) "This is how an alert arrives. Nothing is happening." else "$where. Go to a shelter.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setWhen(System.currentTimeMillis()).setUsesChronometer(true)
            .addAction(Notification.Action.Builder(null, "Shelters nearby", shelters).build())
        if (test) builder.setTimeoutAfter(60_000) else builder.setOngoing(true).setAutoCancel(false)
        if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) builder.setShortCriticalText("Alert").setRequestPromotedOngoing(true)
        notifyIfAllowed(AIR_ID, builder.build())
    }

    /** The all-clear replaces the pinned alert on a quieter channel, so it never wakes anyone at alarm volume. */
    private fun allClear() {
        manager.createNotificationChannel(NotificationChannel(CLEAR_CHANNEL, "All clear", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(AIR_ID, notification(CLEAR_CHANNEL, "All clear", "Air alert no longer reported in Khmelnytska oblast")
            .setTimeoutAfter(3 * 60 * 60 * 1000L).build())
    }

    /** Air data has not refreshed for a while: say so, rather than let a calm screen be trusted. */
    fun stale(since: java.time.Instant?) {
        manager.createNotificationChannel(NotificationChannel(STALE_CHANNEL, "Monitoring problems", NotificationManager.IMPORTANCE_DEFAULT))
        val text = since?.let { "No fresh data since ${timeFormat.format(it.atZone(outageZone))}. Alerts may not arrive." }
            ?: "No fresh data. Alerts may not arrive."
        notifyIfAllowed(STALE_ID, notification(STALE_CHANNEL, "Air alert data is out of date", text)
            .setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_ERROR).build())
    }

    fun staleResolved() = manager.cancel(STALE_ID)

    fun schedule(date: java.time.LocalDate, today: java.time.LocalDate, change: ScheduleChange, queue: String, windows: List<String>) {
        manager.createNotificationChannel(NotificationChannel(SCHEDULE_CHANNEL, "Schedule changes", NotificationManager.IMPORTANCE_DEFAULT))
        val day = if (date == today) "Today's" else "Tomorrow's"
        val title = if (change == ScheduleChange.PUBLISHED) "$day schedule is out" else "$day schedule changed"
        val text = "Subqueue $queue: " + (windows.joinToString(", ").ifEmpty { "no outages planned" })
        notifyIfAllowed(SCHEDULE_ID + if (date == today) 0 else 1, notification(SCHEDULE_CHANNEL, title, text)
            .setStyle(Notification.BigTextStyle().bigText(text)).build())
    }

    /** One quiet notice per neighbouring oblast that has just gone into alert. */
    fun neighbours(uids: List<String>) {
        manager.createNotificationChannel(NotificationChannel(NEIGHBOUR_CHANNEL, "Neighbouring oblasts", NotificationManager.IMPORTANCE_DEFAULT))
        for (uid in uids) {
            val name = oblastNames[uid] ?: continue
            notifyIfAllowed(NEIGHBOUR_ID + (uid.toIntOrNull() ?: 0), notification(NEIGHBOUR_CHANNEL, "Air alert in $name oblast", "Neighbouring Khmelnytska oblast. Not yet reported here.")
                .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(2 * 60 * 60 * 1000L).build())
        }
    }

    fun outage(reminder: OutageReminder, battery: Int?) {
        val channel = "outage_reminders"
        manager.createNotificationChannel(NotificationChannel(channel, "Outage reminders", NotificationManager.IMPORTANCE_HIGH))
        val time = timeFormat.format(reminder.outageStart.atZone(outageZone))
        val title = when (reminder.kind) {
            ReminderKind.CHARGE -> "Charge now"
            ReminderKind.THIRTY_MINUTES -> "Outage in 30 minutes"
            ReminderKind.TEN_MINUTES -> "Outage in 10 minutes"
        }
        val detail = if (battery == null) "Scheduled outage at $time" else "Outage at $time, battery $battery%."
        notifyIfAllowed(OUTAGE_ID + reminder.kind.ordinal, notification(channel, title, detail).build())
    }

    /** Ten minutes before a class: what, where, and whether an air alert is on right now. */
    fun classSoon(slot: ua.olex.alerts.model.ClassSlot, alert: Boolean) {
        manager.createNotificationChannel(NotificationChannel(CLASS_CHANNEL, "Classes", NotificationManager.IMPORTANCE_DEFAULT))
        val lesson = slot.lesson
        val time = timeFormat.format(slot.start.atZone(outageZone))
        val where = if (lesson.room.isEmpty()) "room not announced" else "room ${lesson.room}"
        val text = "${lesson.kind.label}, $where, ${lesson.teacher}" + if (alert) ". Air alert in the oblast now" else ""
        notifyIfAllowed(CLASS_ID, notification(CLASS_CHANNEL, "$time ${lesson.subject}", text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_REMINDER)
            .setTimeoutAfter(java.time.Duration.between(java.time.Instant.now(), slot.end).toMillis().coerceAtLeast(60_000)).build())
    }

    private fun notification(channel: String, title: String, text: String): Notification.Builder =
        Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status_alert)
            .setContentTitle(title).setContentText(text).setContentIntent(opensApp).setAutoCancel(true)

    private fun notifyIfAllowed(id: Int, notice: Notification) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(id, notice)
        }
    }

    companion object {
        const val LIVE_ID = 800
        private const val LIVE_CHANNEL = "live_monitoring"
        private const val AIR_ID = 801
        private const val NEIGHBOUR_ID = 830
        private const val STALE_ID = 802
        private const val SCHEDULE_ID = 820
        private const val CLEAR_CHANNEL = "all_clear"
        private const val STALE_CHANNEL = "monitoring_problems"
        private const val SCHEDULE_CHANNEL = "schedule_changes"
        private const val NEIGHBOUR_CHANNEL = "neighbour_alerts"
        private const val OUTAGE_ID = 810
        private const val CLASS_ID = 840
        private const val CLASS_CHANNEL = "classes"
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    }
}
