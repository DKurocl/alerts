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
    private fun destination(tab: Tab, date: java.time.LocalDate? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            // Intent extras are ignored for PendingIntent identity. Keep both schedule dates independently tappable.
            action = "${context.packageName}.OPEN.${tab.name}." + (date?.toString() ?: "")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("tab", tab.name)
            if (date != null) putExtra("date", date.toString())
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun live(): Notification {
        manager.createNotificationChannel(NotificationChannel(LIVE_CHANNEL, "Live monitoring", NotificationManager.IMPORTANCE_LOW))
        return notification(LIVE_CHANNEL, "Alerts is monitoring", "Checking air alerts and outage schedules")
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }

    /** [nearby] lists affected districts outside the home district. */
    fun air(previous: AirAlertState?, current: AirAlertState, alarmStream: Boolean, where: String, nearby: List<String>,
            recentBaseline: Boolean = true, monitoring: Boolean = true, previousNearby: List<String> = nearby, since: java.time.Instant? = null) {
        if (current == AirAlertState.UNKNOWN) return
        // A pinned alert can outlive its alert without an all-clear: the readings were cleared (a token saved or removed) or the home
        // raion changed, so the last reading no longer says "alert here". Take the pin down; there is no all-clear to announce.
        if (current != AirAlertState.ACTIVE && previous != AirAlertState.ACTIVE && pinnedAlertShown()) manager.cancel(AIR_ID)
        if (previous == AirAlertState.PARTIAL && current != AirAlertState.PARTIAL) manager.cancel(NEARBY_RAION_ID)
        if (previous == null || previous == AirAlertState.UNKNOWN) {
            if (monitoring && current == AirAlertState.ACTIVE) alertStarted(where, alarmStream, test = false, inEffect = true, since = since)
            if (monitoring && current == AirAlertState.PARTIAL) nearbyStarted(nearby)
            return
        }
        val wasMine = previous == AirAlertState.ACTIVE
        val isMine = current == AirAlertState.ACTIVE
        if (!wasMine && isMine) alertStarted(where, alarmStream, test = false, inEffect = !recentBaseline, since = since)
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

    private fun nearbyStarted(raions: List<String>, updateOnly: Boolean = false) {
        manager.createNotificationChannel(NotificationChannel(NEARBY_CHANNEL, "Alerts nearby", NotificationManager.IMPORTANCE_DEFAULT))
        val names = raions.joinToString(", ") { it.raionShort() }.ifEmpty { "another raion" }
        notifyIfAllowed(NEARBY_RAION_ID, notification(NEARBY_CHANNEL, "Air alert nearby", "$names. No alert reported in your raion.")
            .setContentIntent(destination(Tab.MAP))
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

    private fun pinnedAlertShown(): Boolean =
        manager.activeNotifications.any { it.id == AIR_ID && it.notification.flags and Notification.FLAG_ONGOING_EVENT != 0 }

    /**
     * [since] is when the source says the alert began, when it says. The timer counts from then, not from when this phone noticed,
     * and an alert found late ("in effect") still gets its timer.
     */
    private fun alertStarted(where: String, alarmStream: Boolean, test: Boolean, inEffect: Boolean = false, since: java.time.Instant? = null) {
        val now = System.currentTimeMillis()
        val start = if (test) null else alertStart(since, now)
        val channelId = airChannel(alarmStream)
        val shelters = PendingIntent.getActivity(context, 1,
            Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode("укриття")}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        // While the alert lasts it is a Live Update: pinned, with a running timer, and a chip in the Pixel status bar.
        val builder = notification(channelId, if (test) "Test: air alert reported" else if (inEffect) "Air alert in effect" else "Air alert reported",
            if (test) "This is a test of your alert sound and notification." else "Alert in $where. Go to a shelter.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setWhen(start ?: now).setUsesChronometer(!inEffect || start != null)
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

    /** One notice for each thing that is wrong with the relay ([RelayWatch] decides when). */
    fun relayProblem(name: String, problem: ua.olex.alerts.data.RelayProblem) {
        val since = "Since ${timeFormat.format(problem.since.atZone(outageZone))}"
        val (title, text) = when (name) {
            RelayWatch.SERVER -> "Server push is not answering" to "$since. Alerts are still checked every 15 minutes; Live checks every 30 seconds."
            RelayWatch.ALERTS -> "Server gets no alert data" to "$since. Alerts are still checked every 15 minutes; Live checks every 30 seconds."
            RelayWatch.MAP -> "Target map stopped updating" to "$since. Air alerts are not affected."
            else -> {
                val answering = problem.answering ?: 0
                val channels = problem.channels ?: 0
                when {
                    answering * 2 >= channels -> "No new posts from Telegram" to "The server has seen none from any channel for over an hour. The target map may miss targets. Air alerts are not affected."
                    (problem.refused ?: 0) > 0 -> "Telegram refuses the server" to "$since. $answering of $channels sources answer, so the target map may miss targets. Air alerts are not affected."
                    else -> "Telegram channels do not answer" to "$since. $answering of $channels sources answer, so the target map may miss targets. Air alerts are not affected."
                }
            }
        }
        manager.createNotificationChannel(NotificationChannel(STALE_CHANNEL, "Monitoring problems", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(relayId(name), notification(STALE_CHANNEL, title, text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_ERROR).build())
    }

    /** The problem's notice gives way to a silent one that goes by itself after an hour. */
    fun relayRecovered(name: String, since: java.time.Instant, now: java.time.Instant) {
        manager.createNotificationChannel(NotificationChannel(RECOVERED_CHANNEL, "Monitoring restored", NotificationManager.IMPORTANCE_LOW))
        val title = when (name) {
            RelayWatch.SERVER -> "Server push is working again"
            RelayWatch.ALERTS -> "Server gets alert data again"
            RelayWatch.MAP -> "Target map is updating again"
            else -> "Telegram answers the server again"
        }
        manager.cancel(relayId(name))
        notifyIfAllowed(relayId(name), notification(RECOVERED_CHANNEL, title,
            "The problem lasted from ${timeFormat.format(since.atZone(outageZone))} to about ${timeFormat.format(now.atZone(outageZone))}.")
            .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(60 * 60 * 1000L).build())
    }

    fun relayClear() = RelayWatch.NAMES.forEach { manager.cancel(relayId(it)) }

    /** The answer to a test run of the Relay watch workflow: its push reached this phone. */
    fun relayTest(healthy: Boolean) {
        manager.createNotificationChannel(NotificationChannel(STALE_CHANNEL, "Monitoring problems", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(RELAY_TEST_ID, notification(STALE_CHANNEL, "Test: server monitoring works",
            if (healthy) "The server answers now." else "The server does not answer this phone now.").setTimeoutAfter(10 * 60 * 1000L).build())
    }

    private fun relayId(name: String) = RELAY_ID + RelayWatch.NAMES.indexOf(name)

    fun schedule(date: java.time.LocalDate, today: java.time.LocalDate, change: ScheduleChange, queue: String, windows: List<String>) {
        manager.createNotificationChannel(NotificationChannel(SCHEDULE_CHANNEL, "Schedule changes", NotificationManager.IMPORTANCE_DEFAULT))
        // The notice lives until its day is over, so another day's is named by its weekday: "Tomorrow's" would be wrong after midnight.
        val day = if (date == today) "Today's" else date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + "'s"
        val title = if (change == ScheduleChange.PUBLISHED) "$day schedule is out" else "$day schedule changed"
        val text = "Subqueue $queue: " + (windows.joinToString(", ").ifEmpty { "no outages planned" })
        val over = date.plusDays(1).atStartOfDay(outageZone).toInstant()
        notifyIfAllowed(SCHEDULE_ID + if (date == today) 0 else 1, notification(SCHEDULE_CHANNEL, title, text)
            .setContentIntent(destination(Tab.SCHEDULE, date))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setTimeoutAfter(java.time.Duration.between(java.time.Instant.now(), over).toMillis().coerceAtLeast(60_000)).build())
    }

    /** One quiet notice per neighbouring oblast that has just gone into alert. */
    fun neighbours(uids: List<String>) {
        manager.createNotificationChannel(NotificationChannel(NEIGHBOUR_CHANNEL, "Neighbouring oblasts", NotificationManager.IMPORTANCE_DEFAULT))
        for (uid in uids) {
            val name = oblastNames[uid] ?: continue
            notifyIfAllowed(NEIGHBOUR_ID + (uid.toIntOrNull() ?: 0), notification(NEIGHBOUR_CHANNEL, "Air alert in $name oblast", "Neighbouring Khmelnytskyi oblast. Not yet reported here.")
            .setContentIntent(destination(Tab.MAP))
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
        // Delivery may be delayed. A fixed clock time remains correct while the system counts down.
        val title = if (reminder.kind == ReminderKind.CHARGE) "Charge now" else "Planned outage at $time"
        val detail = when {
            reminder.kind == ReminderKind.CHARGE -> "Planned outage at $time" + (battery?.let { " · Battery $it%" } ?: "")
            battery != null -> "Battery $battery%"
            else -> "Outage schedule"
        }
        val left = java.time.Duration.between(now, reminder.outageStart)
        if (left.isNegative || left.isZero) return
        // Each new outage supersedes the previous restoration notice.
        manager.cancel(POWER_BACK_ID)
        for (kind in 1..2) manager.cancel(OUTAGE_ID + kind)
        notifyIfAllowed(OUTAGE_ID, notification(channel, title, detail)
            .setContentIntent(destination(Tab.SCHEDULE, reminder.outageStart.atZone(outageZone).toLocalDate()))
            .setWhen(reminder.outageStart.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(left.toMillis()).setCategory(Notification.CATEGORY_REMINDER)
            .addExtras(android.os.Bundle().apply { putLong(EXTRA_OUTAGE_START, reminder.outageStart.toEpochMilli()) }).build())
    }

    fun outageCheck(planned: Set<java.time.Instant>, now: java.time.Instant = java.time.Instant.now()) {
        val notice = manager.activeNotifications.firstOrNull { it.id == OUTAGE_ID } ?: return
        val start = java.time.Instant.ofEpochMilli(notice.notification.extras.getLong(EXTRA_OUTAGE_START, 0L))
        if (start.toEpochMilli() == 0L || !now.isBefore(start) || start !in planned) manager.cancel(OUTAGE_ID)
    }

    /** Request a Live Update on Android 16+ and dismiss it when the outage ends. */
    fun powerOff(start: java.time.Instant, end: java.time.Instant, now: java.time.Instant = java.time.Instant.now()) {
        val channel = "power_off"
        manager.createNotificationChannel(NotificationChannel(channel, "Scheduled outages", NotificationManager.IMPORTANCE_LOW))
        val left = java.time.Duration.between(now, end)
        if (left.isNegative || left.isZero) return
        val total = java.time.Duration.between(start, end).toMinutes().toInt().coerceAtLeast(1)
        val done = java.time.Duration.between(start, now).toMinutes().toInt().coerceIn(0, total)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status_alert).setContentTitle("Scheduled outage")
            .setContentText("Scheduled to end at ${timeFormat.format(end.atZone(outageZone))}")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(destination(Tab.SCHEDULE)).setCategory(Notification.CATEGORY_STATUS)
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
        notifyIfAllowed(POWER_BACK_ID, notification(channel, "Scheduled outage ended", "Planned until ${timeFormat.format(end.atZone(outageZone))}. Power may return later.")
            .setContentIntent(destination(Tab.SCHEDULE))
            .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(60 * 60 * 1000L).build())
    }

    /** A notice about the grid from Ukrenergo, on a channel of its own so it can be silenced without touching alerts. */
    fun grid(channel: String, id: Int, title: String, text: String) {
        manager.createNotificationChannel(NotificationChannel(channel, if (channel == "grid_schedules") "Grid schedules" else "Grid emergencies", NotificationManager.IMPORTANCE_DEFAULT))
        notifyIfAllowed(id, notification(channel, title, text)
            .setContentIntent(destination(Tab.SCHEDULE)).setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(12 * 60 * 60 * 1000L).build())
    }

    /** Ten minutes before a class: what, where, and whether an air alert is on right now. */
    fun classSoon(slot: ua.olex.alerts.model.ClassSlot, alert: Boolean, overlap: String? = null) {
        manager.createNotificationChannel(NotificationChannel(CLASS_CHANNEL, "Classes", NotificationManager.IMPORTANCE_DEFAULT))
        val lesson = slot.lesson
        val time = timeFormat.format(slot.start.atZone(outageZone))
        val where = if (lesson.room.isEmpty()) "room not announced" else "room ${lesson.room}"
        val text = "${lesson.kind.label}, $where, ${lesson.displayTeacher}" +
            (if (alert) ". Air alert in the oblast now" else "") + overlap?.let { "\n$it" }.orEmpty()
        notifyIfAllowed(CLASS_ID, notification(CLASS_CHANNEL, "$time ${lesson.displaySubject}", text)
            .setContentIntent(destination(Tab.CLASSES))
            .setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_REMINDER)
            .setTimeoutAfter(java.time.Duration.between(java.time.Instant.now(), slot.end).toMillis().coerceAtLeast(60_000)).build())
    }

    private fun notification(channel: String, title: String, text: String): Notification.Builder =
        Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status_alert)
            .setContentTitle(title).setContentText(text).setContentIntent(destination(Tab.NOW)).setAutoCancel(true)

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
                val quiet = notification(channel.id, title, detail).setContentIntent(notice.contentIntent).setWhen(now).setShowWhen(true)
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
        /** 804 to 807, one for each of [RelayWatch.NAMES]. */
        private const val RELAY_ID = 804
        private const val RELAY_TEST_ID = 808
        private const val RECOVERED_CHANNEL = "monitoring_restored"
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
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    }
}

/** The source's start of an alert, when it is believable: not in the future, and less than a day ago. */
internal fun alertStart(since: java.time.Instant?, nowMillis: Long): Long? =
    since?.toEpochMilli()?.takeIf { nowMillis - it in 0 until 86_400_000L }
