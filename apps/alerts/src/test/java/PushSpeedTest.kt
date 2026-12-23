package ua.olex.alerts

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.PushReport
import ua.olex.alerts.model.PushTrace

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PushSpeedTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager get() = requireNotNull(context.getSystemService(NotificationManager::class.java))

    @Before fun clean() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        context.filesDir.resolve("push-times.log").delete()
    }

    @Test fun aTestNoticeSaysItIsNoAlertStaysSilentAndLeavesARealAlertInPlace() {
        val notices = AlertNotifications(context)
        notices.air(AirAlertState.NO_ALERT_REPORTED, AirAlertState.ACTIVE, false, "Home", emptyList())
        notices.speedTest()
        notices.speedTest()
        val (test, real) = manager.activeNotifications.partition { it.id == 809 }
        assertEquals("Test push, not an alert", test.single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(test.single().notification.channelId).importance)
        assertEquals("Air alert reported", real.single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    /** Stands in for a push's work: one that finishes, or one that waits until it is stopped. */
    class Work(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
        override suspend fun doWork(): Result = PushLog.of(this).let { trace ->
            trace.followed {
                trace.stage(PushTrace.READ, "changed" to false)
                if (inputData.getBoolean("wait", false)) { waiting.complete(Unit); awaitCancellation() }
                Result.success()
            }
        }
    }

    private fun work(arrival: PushArrival, wait: Boolean) =
        TestListenableWorkerBuilder<Work>(context).setInputData(workDataOf(*PushLog.input(arrival), "wait" to wait)).build()

    @Test fun thePhoneAndEveryStageOfTheWorkAreInTheLog() = runBlocking {
        val arrival = PushArrival()
        assertEquals(ListenableWorker.Result.success(), work(arrival, wait = false).doWork())
        // The work can write first: the push itself is noted only after its work is queued.
        PushLog.arrived(context, arrival, listOf("kind" to "test", "n" to 7, "sent" to arrival.wall - 800, "took" to null))
        val log = PushLog.text(context)
        assertFalse("a value the push lacks is left out", "took" in log)
        for (word in listOf("screen=", "asleep=", "dozing=", "saver=", "unrestricted=", "restricted=", "bucket=", "net=", "charging=", "up=")) assertTrue("$word in $log", " $word" in log)
        val trace = PushReport.of(log).traces.single()
        assertEquals(7, trace.number)
        assertEquals(listOf(PushTrace.WORK, PushTrace.READ, PushTrace.END), trace.stages.keys.toList())
        assertTrue(PushLog.export(context, "v1").startsWith("Alerts v1, "))
    }

    @Test fun workThatIsStoppedSaysSo() = runBlocking {
        val arrival = PushArrival()
        waiting = CompletableDeferred()
        val running = launch(Dispatchers.Default) { work(arrival, wait = true).doWork() }
        waiting.await()
        running.cancelAndJoin()
        PushLog.arrived(context, arrival, listOf("kind" to "civil"))
        val stages = PushReport.of(PushLog.text(context)).traces.single().stages
        assertNotNull(stages[PushTrace.STOPPED])
        assertEquals(null, stages[PushTrace.END])
    }

    @Test fun theLogKeepsItsNewestHalfWhenFull() {
        val line = "S 1 again " + "9".repeat(990)
        repeat(270) { PushLog.append(context, "$line$it") }
        val text = PushLog.text(context)
        assertTrue("size " + text.length, text.length in 100_000..270_000)
        assertTrue(text.lineSequence().filter { it.isNotEmpty() }.all { it.startsWith("S 1 again ") })
        assertTrue(text.trimEnd().endsWith("9269"))
    }

    @Test fun withoutARunningTestATestPushDoesNothing() {
        SpeedTest.received(context, RemoteMessage.Builder("t").addData("kind", "speed_test").addData("n", "1").build(), PushArrival())
        assertFalse(SpeedTest.running(context))
        assertEquals("", PushLog.text(context))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    private companion object {
        var waiting = CompletableDeferred<Unit>()
    }
}
