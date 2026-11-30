package ua.olex.alerts

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertHistory
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AirAlertPeriod
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.family.FamilyTheme
import ua.olex.family.FamilyNavBar
import ua.olex.family.LocalInline
import java.io.File
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    @get:Rule val compose = createComposeRule()
    private val queue = QueueId(1, 2)
    private val date = LocalDate.of(2026, 11, 30)
    private val now = Instant.parse("2026-11-30T09:00:00Z")
    private val settings = AlertSettings(PollMode.OFF, queue, false, 50, false)
    private val published = QueueSchedule(
        date, queue,
        ManualSchedule.parseRanges(date, "12:00-14:00; 19:00-22:00", OutageKind.PLANNED) +
            ManualSchedule.parseRanges(date, "17:00-18:00", OutageKind.POSSIBLE),
        now, false,
    )
    private val data = ScheduleState(now, settings, listOf(published), SourceStatus.AVAILABLE, false, ReminderAccess())
    private val actions = ScheduleActions({}, {}, { _, _, _ -> null }, { _, _ -> }, {}, {}, {}, {})

    @Test
    fun rendersOutagePagesAndKeyStates() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val pages = listOf(
            Page("schedule", ScheduleRoute.SCHEDULE, data, "Alerts"),
            Page("no-queue", ScheduleRoute.SCHEDULE, data.copy(settings = settings.copy(queue = null)), "Alerts"),
            Page("offline", ScheduleRoute.SCHEDULE, data.copy(source = SourceStatus.UNAVAILABLE), "Alerts"),
            Page("queue", ScheduleRoute.QUEUE, data, "Outage subqueue"),
            Page("editor", ScheduleRoute.EDIT, data, "Manual schedule"),
            Page("reminders", ScheduleRoute.REMINDERS, data, "Outage reminders"),
        )
        val variants = listOf(
            Variant("light", dark = false, fontScale = 1f),
            Variant("dark", dark = true, fontScale = 1f),
            Variant("large-font", dark = false, fontScale = 2f),
        )
        val index = mutableIntStateOf(0)
        compose.setContent {
            val page = pages[index.intValue / variants.size]
            val variant = variants[index.intValue % variants.size]
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, variant.fontScale), LocalInline provides true) {
                FamilyTheme(dark = variant.dark) {
                    key(page.name) { ScheduleApp(page.state, actions, initialRoute = page.route) }
                }
            }
        }
        pages.forEachIndexed { pageIndex, page ->
            variants.forEachIndexed { variantIndex, variant ->
                compose.runOnIdle { index.intValue = pageIndex * variants.size + variantIndex }
                compose.onNodeWithText(page.heading).assertIsDisplayed()
                val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
                output.resolve("${page.name}-${variant.name}.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
    }

    @Test
    fun showsAnOutageContinuingPastMidnightOnTomorrow() {
        val overnight = published.copy(intervals =
            ManualSchedule.parseRanges(date, "23:00-01:00", OutageKind.PLANNED))
        compose.setContent { FamilyTheme { ScheduleApp(data.copy(rows = listOf(overnight)), actions) } }
        compose.onNodeWithText("Tomorrow").performClick()
        compose.onNodeWithText("00:00-01:00").assertIsDisplayed()
    }

    @Test
    fun choosesAQueueThenSavesAManualWindowForTomorrow() {
        val state = mutableStateOf(data.copy(settings = settings.copy(queue = null)))
        var saved: Triple<LocalDate, QueueId, String>? = null
        val interactions = ScheduleActions(
            {}, { state.value = state.value.copy(settings = settings.copy(queue = it)) },
            { day, queue, times -> saved = Triple(day, queue, times); null },
            { _, _ -> }, {}, {}, {}, {},
        )
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme { ScheduleApp(state.value, interactions) }
            }
        }
        compose.onNodeWithText("Outage subqueue").performClick()
        compose.onNodeWithText(queue.toString()).performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Tomorrow").performClick()
        compose.onNodeWithText("Enter schedule manually").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("23:00-24:00")
        compose.onNodeWithText("Save schedule").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(Triple(date.plusDays(1), queue, "23:00-24:00"), saved) }
    }

    @Test
    fun rendersAirAlertScreens() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val base = AirScreenState(now, settings.copy(hasToken = true), SourceStatus.AVAILABLE,
            AirSnapshot(mapOf("3" to AirAlertState.ACTIVE), now), false, false, false)
        val noToken = base.copy(settings = settings, source = SourceStatus.NO_TOKEN, snapshot = null)
        val stale = base.copy(snapshot = AirSnapshot(mapOf("3" to AirAlertState.NO_ALERT_REPORTED), now.minusSeconds(121)))
        val history = AlertHistory(listOf(
            AirAlertPeriod("1", "3", "3", now.minusSeconds(7200), now.minusSeconds(3600), null),
            AirAlertPeriod("2", "3", "84", now.minusSeconds(4500), now.minusSeconds(1800), null),
        ), now)
        val pages = listOf(
            AirPage("air-active", AirRoute.STATUS, base, "Air alert reported"),
            AirPage("air-stale", AirRoute.STATUS, stale, "Current status unavailable"),
            AirPage("air-token-missing", AirRoute.STATUS, noToken, "Current status unavailable"),
            AirPage("air-token-editor", AirRoute.TOKEN, noToken, "API token"),
            AirPage("air-mode", AirRoute.MODE, base, "Monitoring mode"),
            AirPage("air-history", AirRoute.HISTORY, base.copy(history = history), "Air alert history"),
            AirPage("air-map", AirRoute.MAP, base, "Air alert map"),
            AirPage("air-settings", AirRoute.SETTINGS, base, "Alert settings"),
        )
        val variants = listOf(Variant("light", false, 1f), Variant("dark", true, 1f), Variant("large-font", false, 2f))
        val index = mutableIntStateOf(0)
        val airActions = AirScreenActions({}, {}, {}, {}, {}, {})
        compose.setContent {
            val page = pages[index.intValue / variants.size]
            val variant = variants[index.intValue % variants.size]
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, variant.fontScale), LocalInline provides true) {
                FamilyTheme(dark = variant.dark) {
                    key(page.name) {
                        AirAlertsScreen(page.state, airActions, {}, initialRoute = page.route,
                            bottomBar = { FamilyNavBar(AlertsTab.items, 0, {}) })
                    }
                }
            }
        }
        pages.forEachIndexed { pageIndex, page ->
            variants.forEachIndexed { variantIndex, variant ->
                compose.runOnIdle { index.intValue = pageIndex * variants.size + variantIndex }
                compose.onNodeWithText(page.heading).assertIsDisplayed()
                val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
                output.resolve("${page.name}-${variant.name}.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
    }

    @Test
    fun hidesQuietStatusWhenTheLastReportIsStaleOrTheSourceFails() {
        val quiet = AirScreenState(now, settings.copy(hasToken = true), SourceStatus.AVAILABLE,
            AirSnapshot(mapOf("3" to AirAlertState.NO_ALERT_REPORTED), now), true, false, false)
        assertEquals(AirAlertState.NO_ALERT_REPORTED, currentAirStatus(quiet))
        assertEquals(null, currentAirStatus(quiet.copy(now = now.plusSeconds(120))))
        assertEquals(null, currentAirStatus(quiet.copy(now = now.minusSeconds(1))))
        assertEquals(null, currentAirStatus(quiet.copy(source = SourceStatus.UNAVAILABLE)))
        assertEquals(null, currentAirStatus(quiet.copy(source = SourceStatus.RATE_LIMITED)))
        assertEquals(null, currentAirStatus(quiet.copy(source = SourceStatus.UNAUTHORIZED)))
        assertEquals(null, currentAirStatus(quiet.copy(settings = settings)))
    }

    @Test
    fun choosesAKnownRegionOnTheOfflineMap() {
        val regions = RuntimeEnvironment.getApplication().assets.readAirMap().regions
        assertEquals(27, regions.size)
        assertTrue(regions.all { it.rings.isNotEmpty() && it.rings.all { ring -> ring.size >= 3 } })
        val mapState = AirScreenState(now, settings.copy(hasToken = true), SourceStatus.AVAILABLE,
            AirSnapshot(mapOf("29" to AirAlertState.PARTIAL), now), false, false, false)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme { AirMapScreen(mapState, onBack = {}) }
            }
        }
        compose.onNodeWithText("Choose region").performClick()
        compose.onNodeWithText("Autonomous Republic of Crimea").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Partial air alert reported").assertIsDisplayed()
    }

    private data class AirPage(val name: String, val route: AirRoute, val state: AirScreenState, val heading: String)
    private data class Variant(val name: String, val dark: Boolean, val fontScale: Float)
    private data class Page(val name: String, val route: ScheduleRoute, val state: ScheduleState, val heading: String)
}
