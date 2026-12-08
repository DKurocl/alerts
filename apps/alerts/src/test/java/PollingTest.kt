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
