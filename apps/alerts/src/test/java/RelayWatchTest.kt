package ua.olex.alerts

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.olex.alerts.data.RelayHealth
import ua.olex.alerts.data.parseRelayHealth
import java.io.File
import java.time.Instant

/**
 * Each failure from what the phone reads to the notification it shows. The health files are what relay/civil_push.py writes when
 * relay/test_relay_problems.py breaks the relay's parts, compared there with these same files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RelayWatchTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager get() = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val shown get() = manager.activeNotifications.map { it.notification }
    private fun title(notice: Notification) = notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun text(notice: Notification) = notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    private val start: Instant = Instant.ofEpochMilli(1_800_000_000_000)
    private val dead = RelayHealth(alerts = false, outages = false)
    private var memory = RelayMemory()

    @Before fun clean() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        memory = RelayMemory()
    }

    private fun file(name: String) = File("../../testdata/relay/$name").readText()

    /** A health file read five seconds after the relay wrote it. */
    private fun read(name: String): RelayHealth {
        val text = file(name)
        return parseRelayHealth(text, Instant.ofEpochMilli(org.json.JSONObject(text).getLong("generated") + 5_000))
    }

    /** One look at [health], with the memory going through its stored form as it does between two checks. */
    private fun look(health: RelayHealth, minute: Long, confirmed: Boolean = false) {
        val now = start.plusSeconds(minute * 60)
        val step = RelayMemory.decode(memory.downSince?.toEpochMilli()?.toString(), memory.encodeTold()).next(health, confirmed, now)
        memory = step.memory
        step.post(AlertNotifications(context), now)
    }

    @Test fun aDeadServerIsToldAfterTwoChecksOnceAndItsReturnSilently() {
        look(read("health-ok.json"), 0)
        look(dead, 15)
        assertTrue("one failed check can be a blip", shown.isEmpty())
        look(dead, 30)
        assertEquals("Server push is not answering", title(shown.single()))
        assertEquals("monitoring_problems", shown.single().channelId)
        manager.cancelAll()
        look(dead, 45)
        look(dead, 60)
        assertTrue("a dismissed notice does not come back for the same outage", shown.isEmpty())
        look(read("health-ok.json"), 75)
        assertEquals("Server push is working again", title(shown.single()))
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(shown.single().channelId).importance)
        look(read("health-ok.json"), 90)
        assertEquals(1, shown.size)
    }

    @Test fun aBlipBetweenTwoGoodChecksIsNotTold() {
        look(dead, 0)
        look(read("health-ok.json"), 15)
        look(dead, 30)
        assertTrue(shown.isEmpty())
    }

    @Test fun theWatchOnGitHubNeedsOnlyThisPhonesOwnFailedLook() {
        look(read("health-ok.json"), 0, confirmed = true)
        assertTrue("the server answers this phone: nothing is wrong here", shown.isEmpty())
        look(dead, 1, confirmed = true)
        assertEquals("Server push is not answering", title(shown.single()))
    }

    @Test fun telegramRefusingIsToldAtOnceWithItsNumbers() {
        look(read("health-telegram.json"), 0)
        assertEquals("Telegram refuses the server", title(shown.single()))
        assertTrue(text(shown.single()).contains("12 of 92 sources answer"))
        manager.cancelAll()
        look(read("health-telegram.json"), 15)
        assertTrue(shown.isEmpty())
        look(read("health-ok.json"), 30)
        assertEquals("Telegram answers the server again", title(shown.single()))
    }

    @Test fun aStoppedMapAndSilentAlertSourcesHaveNoticesOfTheirOwn() {
        look(read("health-map.json"), 0)
        assertEquals("Target map stopped updating", title(shown.single()))
        look(read("health-alerts.json"), 1)
        assertEquals(setOf("Target map is updating again", "Server gets no alert data"), shown.map(::title).toSet())
    }

    @Test fun aServerThatDiesDuringAnotherProblemDoesNotEndIt() {
        look(read("health-telegram.json"), 0)
        look(dead, 15)
        look(dead, 30)
        assertEquals(setOf("Telegram refuses the server", "Server push is not answering"), shown.map(::title).toSet())
        look(read("health-telegram.json"), 45)
        assertEquals(setOf("Telegram refuses the server", "Server push is working again"), shown.map(::title).toSet())
    }

    @Test fun anOldFileOrAnOlderRelaySaysNothingOfProblems() {
        val late = parseRelayHealth(file("health-telegram.json"), Instant.ofEpochMilli(1_800_000_720_000).plusSeconds(600))
        assertEquals(null, late.problems)
        assertEquals(false, late.alerts)
        val older = parseRelayHealth("""{"version":1,"generated":1800000000000,"sources":{"public":1800000000000}}""", start)
        assertEquals(RelayHealth(alerts = true, outages = false), older)
        look(older, 0)
        assertTrue(shown.isEmpty())
    }

    @Test fun aTestPushIsAnswered() {
        AlertNotifications(context).relayTest(healthy = true)
        assertEquals("Test: server monitoring works", title(shown.single()))
    }
}
