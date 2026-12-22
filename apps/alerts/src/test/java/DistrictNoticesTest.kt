package ua.olex.alerts

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.olex.alerts.model.AirAlertState.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DistrictNoticesTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager get() = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val messages get() = manager.activeNotifications.map { it.notification }
    private val nearby = listOf("Шепетівський район")
    private val south = listOf("Кам'янець-Подільський район")

    @Before fun start() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        QuietComparison.store(context).edit().clear().commit()
    }

    @Test fun nearbyDoesNotSurviveEscalationAndLocalClearOnlyPostsOnce() {
        val notices = AlertNotifications(context)
        notices.air(NO_ALERT_REPORTED, PARTIAL, false, "Home", nearby)
        assertEquals("nearby_raions", messages.single().channelId)
        notices.air(PARTIAL, UNKNOWN, false, "Home", emptyList())
        assertEquals("nearby_raions", messages.single().channelId)
        notices.air(PARTIAL, ACTIVE, false, "Home", nearby)
        assertEquals("air_alerts", messages.single().channelId)
        notices.air(ACTIVE, PARTIAL, false, "Home", nearby)
        assertEquals("all_clear", messages.single().channelId)
        assertTrue(messages.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Still active nearby"))
    }

    @Test fun initialNearbyReplacementRemovalAndEnd() {
        val notices = AlertNotifications(context)
        notices.air(null, PARTIAL, false, "Home", nearby, monitoring = false)
        assertTrue(messages.isEmpty())
        notices.air(null, PARTIAL, false, "Home", nearby)
        val before = messages.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        notices.air(PARTIAL, PARTIAL, false, "Home", south, previousNearby = nearby)
        assertNotEquals(before, messages.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        notices.air(PARTIAL, PARTIAL, false, "Home", south, previousNearby = south + nearby)
        assertTrue(messages.single().flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        notices.air(PARTIAL, NO_ALERT_REPORTED, false, "Home", emptyList())
        assertTrue(messages.isEmpty())
        notices.air(PARTIAL, PARTIAL, false, "Home", south, previousNearby = south + nearby)
        assertTrue(messages.isEmpty())
    }

    @Test fun aLateFoundAlertTimesFromItsStartAndAPinWithoutAnAlertIsTakenDown() {
        val notices = AlertNotifications(context)
        val start = System.currentTimeMillis() - 600_000L
        notices.air(null, ACTIVE, false, "Home", emptyList(), since = java.time.Instant.ofEpochMilli(start))
        val pinned = messages.single()
        assertTrue(pinned.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(start, pinned.`when`)
        // The readings were cleared (a token saved): the next one says no alert here, and there is no all-clear to tell.
        notices.air(null, NO_ALERT_REPORTED, false, "Home", emptyList())
        assertTrue(messages.isEmpty())
    }

    @Test fun anAllClearIsNotTakenDownByTheNextCalmReading() {
        val notices = AlertNotifications(context)
        notices.air(ACTIVE, NO_ALERT_REPORTED, false, "Home", emptyList())
        notices.air(NO_ALERT_REPORTED, NO_ALERT_REPORTED, false, "Home", emptyList())
        assertEquals(1, messages.size)
    }

    @Test fun quietComparisonRecordsOneNearbyStartDespiteRepeatedRefreshes() {
        val notices = AlertNotifications(context)
        QuietComparison.store(context).edit().putBoolean("enabled", true).commit()
        notices.air(NO_ALERT_REPORTED, PARTIAL, false, "Home", nearby)
        notices.air(PARTIAL, PARTIAL, false, "Home", nearby, previousNearby = nearby)
        assertEquals(QuietComparison.CHANNEL, messages.single().channelId)
        assertEquals(1, org.json.JSONArray(QuietComparison.store(context).getString("entries", "[]")).length())
    }
}
