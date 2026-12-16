package ua.olex.alerts

import android.app.AlarmManager
import android.app.Application
import android.content.ComponentName
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.outageZone
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PollingTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun modeSwitchesBetweenOnePeriodicWorkerAndTheForegroundService() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val work = WorkManager.getInstance(context)
        AlertPolling.applyMode(context, PollMode.SAVER)
        AlertPolling.applyMode(context, PollMode.SAVER)
        val name = "alerts-saver"
        val saver = work.getWorkInfosForUniqueWork(name).get(5, TimeUnit.SECONDS)
        assertEquals(1, saver.count { !it.state.isFinished })

        while (shadowOf(context).nextStoppedService != null) Unit
        AlertPolling.applyMode(context, PollMode.LIVE)
        val live = ComponentName(context, LiveAlertService::class.java)
        assertEquals(live, shadowOf(context).nextStartedService.component)
        assertEquals(WorkInfo.State.CANCELLED, work.getWorkInfoById(saver.single().id)
            .get(5, TimeUnit.SECONDS)?.state)

        AlertPolling.applyMode(context, PollMode.OFF)
        assertEquals(null, shadowOf(context).nextStoppedService)
    }

    @Test fun scheduleNoticesKeepSeparateDatesAndRollForwardAtMidnight() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val notices = AlertNotifications(context)
        val today = java.time.LocalDate.of(2026, 11, 30)
        val tomorrow = today.plusDays(1)
        for (date in listOf(today, tomorrow)) {
            notices.schedule(date, today, ua.olex.alerts.model.ScheduleChange.PUBLISHED, "1.2", emptyList())
        }
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun intent(id: Int) = shadowOf(manager.activeNotifications.single { it.id == id }.notification.contentIntent).savedIntent
        assertEquals(EntryPoint(Tab.SCHEDULE), intent(820).alertEntry(today))
        assertEquals(EntryPoint(Tab.SCHEDULE, 1), intent(821).alertEntry(today))
        assertEquals(EntryPoint(Tab.SCHEDULE), intent(821).alertEntry(tomorrow))
        assertEquals(null, android.content.Intent().putExtra("tab", "missing").alertEntry(today))
    }

    @Test fun recoveredAlertDoesNotInventAStartTimeAndTestLeavesItInPlace() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val notifications = AlertNotifications(context)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val active = ua.olex.alerts.model.AirAlertState.ACTIVE
        notifications.air(null, active, false, "Home", emptyList(), recentBaseline = false)
        notifications.test(false)
        val real = manager.activeNotifications.single { it.id == 801 }.notification
        assertEquals("Air alert in effect", real.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertFalse(real.extras.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(manager.activeNotifications.any { it.id == 803 })
        notifications.air(active, ua.olex.alerts.model.AirAlertState.NO_ALERT_REPORTED, false, "Home", emptyList(), recentBaseline = false)
        val clear = manager.activeNotifications.single { it.id == 801 }.notification
        assertEquals("All clear", clear.extras.getString(android.app.Notification.EXTRA_TITLE))
    }

    @Test fun outageRemindersReplaceEachOtherAndLeaveWhenTheOutageStarts() {
        // The owner's ask: no pile of "outage in 10 minutes" once the power is already off.
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val notices = AlertNotifications(context)
        val start = Instant.parse("2026-12-10T12:00:00Z")
        val reminder = { kind: ua.olex.alerts.model.ReminderKind -> ua.olex.alerts.model.OutageReminder(start, kind, start.minus(kind.lead)) }
        notices.outage(reminder(ua.olex.alerts.model.ReminderKind.CHARGE), 40, now = start.minusSeconds(7200))
        notices.outage(reminder(ua.olex.alerts.model.ReminderKind.THIRTY_MINUTES), null, now = start.minusSeconds(1800))
        notices.outage(reminder(ua.olex.alerts.model.ReminderKind.TEN_MINUTES), null, now = start.minusSeconds(600))
        val shown = manager.activeNotifications.filter { it.notification.channelId == "outage_reminders" }
        assertEquals(1, shown.size)
        val notice = shown.single().notification
        assertEquals("Planned outage at 14:00", notice.extras.getString(android.app.Notification.EXTRA_TITLE))
        // Gone by itself at the start, and counting down to it meanwhile.
        assertEquals(600_000L, notice.timeoutAfter)
        assertTrue(notice.extras.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(start.toEpochMilli(), notice.`when`)
        // A schedule that drops the outage takes the reminder with it; one that keeps it does not.
        notices.outageCheck(setOf(start), now = start.minusSeconds(300))
        assertEquals(1, manager.activeNotifications.count { it.id == AlertNotifications.OUTAGE_ID })
        notices.outageCheck(emptySet(), now = start.minusSeconds(300))
        assertEquals(0, manager.activeNotifications.count { it.id == AlertNotifications.OUTAGE_ID })
        // And once the outage has begun, a late check removes it too.
        notices.outage(reminder(ua.olex.alerts.model.ReminderKind.TEN_MINUTES), null, now = start.minusSeconds(600))
        notices.outageCheck(setOf(start), now = start)
        assertEquals(0, manager.activeNotifications.count { it.id == AlertNotifications.OUTAGE_ID })
    }

    @Test fun comparisonUsesSilentChannelForOnsetAndClear() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val prefs = QuietComparison.store(context)
        prefs.edit().putBoolean("enabled", true).apply()
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val alerts = AlertNotifications(context)
        val active = ua.olex.alerts.model.AirAlertState.ACTIVE
        val clear = ua.olex.alerts.model.AirAlertState.NO_ALERT_REPORTED
        alerts.air(clear, active, true, "Home", emptyList())
        assertEquals(QuietComparison.CHANNEL, manager.activeNotifications.single().notification.channelId)
        alerts.air(active, clear, true, "Home", emptyList())
        val channel = manager.getNotificationChannel(QuietComparison.CHANNEL)
        assertEquals(null, channel.sound)
        assertFalse(channel.shouldVibrate())
        assertEquals(2, org.json.JSONArray(prefs.getString("entries", "[]")).length())
    }

    @Test fun exactAlarmsFollowTheSelectedQueueAndPermission() = runBlocking {
        val platform = context.getSystemService(AlarmManager::class.java)
        val shadow = shadowOf(platform)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val repository = AlertsRepository.Provider.get(context)
        val queue = QueueId(2, 2)
        repository.preferences.setQueue(queue)
        val tomorrow = LocalDate.now(outageZone).plusDays(1)
        val start = tomorrow.atTime(12, 0).atZone(outageZone).toInstant()
        repository.saveManual(tomorrow, queue, listOf(OutageInterval(start, start.plusSeconds(3600), OutageKind.PLANNED)))
        assertTrue(start > Instant.now())

        OutageAlarms(context).reschedule()
        // The three reminders before the outage, the redraw of the widget when it starts, and the notice that it should be over.
        assertEquals(listOf(7200L, 1800L, 600L).map { start.minusSeconds(it).toEpochMilli() } + start.toEpochMilli() + start.plusSeconds(3600).toEpochMilli(),
            shadow.scheduledAlarms.map { it.triggerAtTime }.sorted())
        repository.preferences.setPowerBack(false)
        OutageAlarms(context).reschedule()
        assertEquals(4, shadow.scheduledAlarms.size)
        repository.preferences.setPowerBack(true)
        OutageAlarms(context).reschedule()
        assertEquals(5, shadow.scheduledAlarms.size)
        repository.clearManual(tomorrow, queue)
        OutageAlarms(context).reschedule()
        assertTrue(shadow.scheduledAlarms.isEmpty())

        repository.saveManual(tomorrow, queue, listOf(OutageInterval(start, start.plusSeconds(3600), OutageKind.PLANNED)))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(platform.canScheduleExactAlarms())
        OutageAlarms(context).reschedule()
        // Without the permission only the widget redraw stays, on the system's own timing.
        assertEquals(1, shadow.scheduledAlarms.size)
    }
}
