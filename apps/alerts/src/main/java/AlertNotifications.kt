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
        val channelId = if (alarmStream) "air_alarm" else "air_alerts"
        val channel = NotificationChannel(channelId, if (alarmStream) "Air alerts (alarm sound)" else "Air alerts",
            NotificationManager.IMPORTANCE_HIGH)
        if (alarmStream) channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        manager.createNotificationChannel(channel)
        notifyIfAllowed(AIR_ID, notification(channelId,
            if (isAlert) "Air alert reported" else "Air alert no longer reported",
            "Khmelnytska oblast").setCategory(Notification.CATEGORY_ALARM).build())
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
        private const val OUTAGE_ID = 810
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    }
}
