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

    /**
     * [previous] and [current] are the home state (see [home]): ACTIVE is the owner's raion or the whole oblast, PARTIAL only other raions.
     * [where] says which ("Khmelnytskyi raion", "Khmelnytskyi oblast"); [nearby] names the other raions under alert.
     */
    fun air(previous: AirAlertState?, current: AirAlertState, alarmStream: Boolean, where: String, nearby: List<String>,
            recentBaseline: Boolean = true, monitoring: Boolean = true, previousNearby: List<String> = nearby) {
        if (current == AirAlertState.UNKNOWN) return
        if (previous == AirAlertState.PARTIAL && current != AirAlertState.PARTIAL) manager.cancel(NEARBY_RAION_ID)
        if (previous == null || previous == AirAlertState.UNKNOWN) {
            if (monitoring && current == AirAlertState.ACTIVE) alertStarted(where, alarmStream, test = false, inEffect = true)
            if (monitoring && current == AirAlertState.PARTIAL) nearbyStarted(nearby)
            return
        }
        val wasMine = previous == AirAlertState.ACTIVE
        val isMine = current == AirAlertState.ACTIVE
        if (!wasMine && isMine) alertStarted(where, alarmStream, test = false, inEffect = !recentBaseline)
        else if (wasMine && !isMine) allClear(where, nearby) // already names any raions still active
        else if (current == AirAlertState.PARTIAL) {
            val newlyActive = nearby.any { it !in previousNearby }
            if (previous != AirAlertState.PARTIAL || newlyActive) nearbyStarted(nearby)
            else if (nearby != previousNearby && manager.activeNotifications.any { it.id == NEARBY_RAION_ID }) {
                // Keep the visible list current without resurrecting a dismissed notice for a removal.
                nearbyStarted(nearby, updateOnly = true)
            }
        }
    }

    /** A quiet notice that another raion of the oblast is under alert while the owner's is not. */
    private fun nearbyStarted(raions: List<String>, updateOnly: Boolean = false) {
        manager.createNotificationChannel(NotificationChannel(NEARBY_CHANNEL, "Alerts nearby", NotificationManager.IMPORTANCE_DEFAULT))
        val names = raions.joinToString(", ") { it.raionShort() }.ifEmpty { "another raion" }
        notifyIfAllowed(NEARBY_RAION_ID, notification(NEARBY_CHANNEL, "Air alert nearby", "$names. No alert reported in your raion.")
            .setOnlyAlertOnce(updateOnly).setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(2 * 60 * 60 * 1000L).build())
    }

    /** The real alert notification, on the real channel, marked as a test: it proves the sound and the Live Update work. */
    fun test(alarmStream: Boolean) = alertStarted("Khmelnytskyi", alarmStream = alarmStream, test = true)

    /** Creates the alert channel (idempotent) and returns its id, so its settings page exists before the first alert: that page is where Do Not Disturb is overridden. */
    fun airChannel(alarmStream: Boolean): String {
        val channelId = if (alarmStream) "air_alarm" else "air_alerts"
        val channel = NotificationChannel(channelId, if (alarmStream) "Air alerts (alarm sound)" else "Air alerts", NotificationManager.IMPORTANCE_HIGH)
        if (alarmStream) channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        manager.createNotificationChannel(channel)
        return channelId
    }

    private fun alertStarted(where: String, alarmStream: Boolean, test: Boolean, inEffect: Boolean = false) {
        val channelId = airChannel(alarmStream)
        val shelters = PendingIntent.getActivity(context, 1,
            Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode("укриття")}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        // While the alert lasts it is a Live Update: pinned, with a running timer, and a chip in the Pixel status bar.
        val builder = notification(channelId, if (test) "Test: air alert reported" else if (inEffect) "Air alert in effect" else "Air alert reported",
            if (test) "This is a test of your alert sound and notification." else "Alert in $where. Go to a shelter.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setWhen(System.currentTimeMillis()).setUsesChronometer(!inEffect)
            .addAction(Notification.Action.Builder(null, "Shelters nearby", shelters).build())
        if (test) builder.setTimeoutAfter(60_000) else builder.setOngoing(true).setAutoCancel(false)
        if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) builder.setShortCriticalText("Alert").setRequestPromotedOngoing(true)
        notifyIfAllowed(if (test) TEST_AIR_ID else AIR_ID, builder.build())
    }

    /** The all-clear replaces the pinned alert on a quieter channel, so it never wakes anyone at alarm volume. */
    private fun allClear(where: String, nearby: List<String>) {
        manager.createNotificationChannel(NotificationChannel(CLEAR_CHANNEL, "All clear", NotificationManager.IMPORTANCE_DEFAULT))
        val rest = if (nearby.isEmpty()) "" else " Still active nearby: " + nearby.joinToString(", ") { it.raionShort() } + "."
        notifyIfAllowed(AIR_ID, notification(CLEAR_CHANNEL, "All clear", "Air alert no longer reported in $where.$rest")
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

    /** Push mode: the relay that sends the alert pushes has not answered since [since]. */
    fun relayDown(since: java.time.Instant) {
        manager.createNotificationChannel(NotificationChannel(STALE_CHANNEL, "Monitoring problems", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(RELAY_ID, notification(STALE_CHANNEL, "Server push is not answering",
            "Since ${timeFormat.format(since.atZone(outageZone))}. Alerts are still checked every 15 minutes; Live checks every 30 seconds.")
            .setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_ERROR).build())
    }

    fun relayBack() = manager.cancel(RELAY_ID)

    fun schedule(date: java.time.LocalDate, today: java.time.LocalDate, change: ScheduleChange, queue: String, windows: List<String>) {
        manager.createNotificationChannel(NotificationChannel(SCHEDULE_CHANNEL, "Schedule changes", NotificationManager.IMPORTANCE_DEFAULT))
        // The notice lives until its day is over, so another day's is named by its weekday: "Tomorrow's" would be wrong after midnight.
        val day = if (date == today) "Today's" else date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + "'s"
        val title = if (change == ScheduleChange.PUBLISHED) "$day schedule is out" else "$day schedule changed"
        val text = "Subqueue $queue: " + (windows.joinToString(", ").ifEmpty { "no outages planned" })
        val over = date.plusDays(1).atStartOfDay(outageZone).toInstant()
        notifyIfAllowed(SCHEDULE_ID + if (date == today) 0 else 1, notification(SCHEDULE_CHANNEL, title, text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setTimeoutAfter(java.time.Duration.between(java.time.Instant.now(), over).toMillis().coerceAtLeast(60_000)).build())
    }

    /** One quiet notice per neighbouring oblast that has just gone into alert. */
    fun neighbours(uids: List<String>) {
        manager.createNotificationChannel(NotificationChannel(NEIGHBOUR_CHANNEL, "Neighbouring oblasts", NotificationManager.IMPORTANCE_DEFAULT))
        for (uid in uids) {
            val name = oblastNames[uid] ?: continue
            notifyIfAllowed(NEIGHBOUR_ID + (uid.toIntOrNull() ?: 0), notification(NEIGHBOUR_CHANNEL, "Air alert in $name oblast", "Neighbouring Khmelnytskyi oblast. Not yet reported here.")
                .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(2 * 60 * 60 * 1000L).build())
        }
    }

    /**
     * One notice per outage that the next reminder replaces (charge, then 30, then 10 minutes), with the time left counting down. It goes by itself
     * when the outage starts, and [outageCheck] removes it sooner if the schedule drops that outage: from the start on, the ongoing outage notice
     * says what is true, and no pile of "in 10 minutes" stays behind.
     */
    fun outage(reminder: OutageReminder, battery: Int?, now: java.time.Instant = java.time.Instant.now()) {
        val channel = "outage_reminders"
        manager.createNotificationChannel(NotificationChannel(channel, "Outage reminders", NotificationManager.IMPORTANCE_HIGH))
        val time = timeFormat.format(reminder.outageStart.atZone(outageZone))
        val title = when (reminder.kind) {
            ReminderKind.CHARGE -> "Charge now"
            ReminderKind.THIRTY_MINUTES -> "Outage in 30 minutes"
            ReminderKind.TEN_MINUTES -> "Outage in 10 minutes"
        }
        val detail = if (battery == null) "Scheduled outage at $time" else "Outage at $time, battery $battery%."
        val left = java.time.Duration.between(now, reminder.outageStart)
        if (left.isNegative || left.isZero) return
        // The notice that the last outage has ended is old news once the next one is on its way; earlier versions kept one notice per kind.
        manager.cancel(POWER_BACK_ID)
        for (kind in 1..2) manager.cancel(OUTAGE_ID + kind)
        notifyIfAllowed(OUTAGE_ID, notification(channel, title, detail)
            .setWhen(reminder.outageStart.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(left.toMillis()).setCategory(Notification.CATEGORY_REMINDER)
            .addExtras(android.os.Bundle().apply { putLong(EXTRA_OUTAGE_START, reminder.outageStart.toEpochMilli()) }).build())
    }

    /** Removes the outage reminder once its outage has started or is no longer among the [planned] starts: it would only mislead. */
    fun outageCheck(planned: Set<java.time.Instant>, now: java.time.Instant = java.time.Instant.now()) {
        val notice = manager.activeNotifications.firstOrNull { it.id == OUTAGE_ID } ?: return
        val start = java.time.Instant.ofEpochMilli(notice.notification.extras.getLong(EXTRA_OUTAGE_START, 0L))
        if (start.toEpochMilli() == 0L || !now.isBefore(start) || start !in planned) manager.cancel(OUTAGE_ID)
    }

    /**
     * While a planned outage runs: one ongoing notice with the time left as a countdown and the outage as a progress bar. On Android 16 and later it is
     * asked to be a Live Update, which puts the countdown in the status bar; it removes itself when the outage ends.
     */
    fun powerOff(start: java.time.Instant, end: java.time.Instant, now: java.time.Instant = java.time.Instant.now()) {
        val channel = "power_off"
        manager.createNotificationChannel(NotificationChannel(channel, "While power is off", NotificationManager.IMPORTANCE_LOW))
        val left = java.time.Duration.between(now, end)
        if (left.isNegative || left.isZero) return
        val total = java.time.Duration.between(start, end).toMinutes().toInt().coerceAtLeast(1)
        val done = java.time.Duration.between(start, now).toMinutes().toInt().coerceIn(0, total)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status_alert).setContentTitle("Scheduled outage")
            .setContentText("Scheduled to end at ${timeFormat.format(end.atZone(outageZone))}")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(opensApp).setCategory(Notification.CATEGORY_STATUS)
            .setWhen(end.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(left.toMillis())
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            builder.setStyle(Notification.ProgressStyle().setProgress(done).setProgressSegments(listOf(Notification.ProgressStyle.Segment(total))))
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(if (left.toMinutes() >= 60) "${left.toHours()}h" else "${left.toMinutes().coerceAtLeast(1)}m")
        }
        notifyIfAllowed(POWER_OFF_ID, builder.build())
    }

    fun powerOffClear() = manager.cancel(POWER_OFF_ID)

    /** The planned outage has ended by the schedule: a quiet notice, gone by itself after an hour or when the next outage's reminder comes. */
    fun powerBack(end: java.time.Instant) {
        val channel = "power_back"
        manager.createNotificationChannel(NotificationChannel(channel, "Power back", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(POWER_BACK_ID, notification(channel, "Power should be back", "The planned outage ended at ${timeFormat.format(end.atZone(outageZone))}.")
            .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(60 * 60 * 1000L).build())
    }

    /** A notice about the grid from Ukrenergo, on a channel of its own so it can be silenced without touching alerts. */
    fun grid(channel: String, id: Int, title: String, text: String) {
        manager.createNotificationChannel(NotificationChannel(channel, if (channel == "grid_schedules") "Grid schedules" else "Grid emergencies", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(id, notification(channel, title, text).setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(12 * 60 * 60 * 1000L).build())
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

    /**
     * A target the relay's monitoring channels place near home (relay/target_push.py): "Jet drone ×2 towards Starokostiantyniv",
     * "38 km from home · 3 sources, high". One notice per target, replaced as it comes closer, gone after ten minutes.
     */
    fun targetNear(data: Map<String, String>) {
        val type = runCatching { ua.olex.alerts.model.ThreatType.valueOf(data["type"].orEmpty()) }.getOrNull() ?: return
        val place = ua.olex.alerts.model.Translit.latin(data["place"].orEmpty())
        val count = data["count"]?.toIntOrNull()?.takeIf { it > 1 }?.let { " ×$it" }.orEmpty()
        val where = if (place.isEmpty()) "" else (if (data["approaching"] == "1") " towards " else " near ") + place
        val km = data["km"]?.toIntOrNull()
        val sources = data["sources"]?.toIntOrNull()?.let { if (it == 1) "1 source" else "$it sources" }
        val level = when (data["confidence"]) { "HIGH" -> "high"; "MEDIUM" -> "medium"; else -> null }
        val text = listOfNotNull(km?.let { if (it <= 5) "Over home" else "$it km from home" }, listOfNotNull(sources, level).joinToString(", ").ifEmpty { null })
            .joinToString(" · ")
        manager.createNotificationChannel(NotificationChannel(TARGET_CHANNEL, "Targets near home", NotificationManager.IMPORTANCE_HIGH))
        val id = TARGET_ID + Math.floorMod(data["id"].orEmpty().hashCode(), 40)
        val updated = data["updated"]?.toLongOrNull() ?: System.currentTimeMillis()
        notifyIfAllowed(id, notification(TARGET_CHANNEL, type.label + count + where, text)
            .setWhen(updated).setShowWhen(true).setTimeoutAfter(10 * 60 * 1000L).setCategory(Notification.CATEGORY_ALARM).build())
    }

    private fun notification(channel: String, title: String, text: String): Notification.Builder =
        Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status_alert)
            .setContentTitle(title).setContentText(text).setContentIntent(opensApp).setAutoCancel(true)

    private fun notifyIfAllowed(id: Int, notice: Notification) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            if (notice.channelId in setOf("air_alarm", "air_alerts", CLEAR_CHANNEL, NEARBY_CHANNEL, NEIGHBOUR_CHANNEL) && QuietComparison.enabled(context)) {
                val channel = NotificationChannel(QuietComparison.CHANNEL, "Quiet air alert comparison", NotificationManager.IMPORTANCE_LOW)
                channel.setSound(null, null)
                channel.enableVibration(false)
                manager.createNotificationChannel(channel)
                if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(channel.id).importance == NotificationManager.IMPORTANCE_NONE) return
                val title = notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
                val detail = notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                val now = System.currentTimeMillis()
                val quiet = notification(channel.id, title, detail).setWhen(now).setShowWhen(true)
                    .setGroup("quiet_civil").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                    .setTimeoutAfter(24 * 60 * 60 * 1000L).build()
                manager.cancel(id)
                manager.notify(id, quiet)
                QuietComparison.record(context, "Alerts posted: $title", now)
                return
            }
            manager.notify(id, notice)
        }
    }

    companion object {
        const val LIVE_ID = 800
        private const val LIVE_CHANNEL = "live_monitoring"
        private const val AIR_ID = 801
        private const val TEST_AIR_ID = 803
        private const val NEIGHBOUR_ID = 9000
        private const val NEARBY_RAION_ID = 835
        private const val NEARBY_CHANNEL = "nearby_raions"
        private const val STALE_ID = 802
        private const val RELAY_ID = 804
        private const val SCHEDULE_ID = 820
        private const val CLEAR_CHANNEL = "all_clear"
        private const val STALE_CHANNEL = "monitoring_problems"
        private const val SCHEDULE_CHANNEL = "schedule_changes"
        private const val NEIGHBOUR_CHANNEL = "neighbour_alerts"
        internal const val OUTAGE_ID = 810
        private const val EXTRA_OUTAGE_START = "ua.olex.alerts.outage_start"
        private const val CLASS_ID = 840
        private const val POWER_BACK_ID = 850
        private const val POWER_OFF_ID = 851
        private const val CLASS_CHANNEL = "classes"
        private const val TARGET_ID = 870
        private const val TARGET_CHANNEL = "targets_near"
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    }
}
