package ua.olex.alerts

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.outageZone
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlertSurfacesTest {
    private val now = Instant.parse("2026-11-30T09:00:00Z")
    private val queue = QueueId(2, 1)
    private val preferences = AlertSettings(PollMode.LIVE, queue, true, 50, false)
    private val window = OutageInterval(now.plusSeconds(3600), now.plusSeconds(7200), OutageKind.PLANNED)
    private val row = QueueSchedule(now.atZone(outageZone).toLocalDate(), queue, listOf(window), now, false)

    @Test
    fun tileDataHidesStaleOrFailedAirStateAndUsesTheChosenOutageQueue() {
        val snapshot = AirSnapshot(mapOf("3" to AirAlertState.NO_ALERT_REPORTED), now)
        val other = row.copy(queue = QueueId(1, 1), intervals = listOf(
            OutageInterval(now.plusSeconds(60), now.plusSeconds(120), OutageKind.PLANNED),
        ))
        val fresh = ambientData(now, preferences, snapshot, SourceStatus.AVAILABLE, listOf(row, other))
        assertEquals(AirAlertState.NO_ALERT_REPORTED, fresh.currentAir)
        assertEquals(ScheduledPower.NO_SCHEDULED_OUTAGE, fresh.power)
        assertEquals(window.start, fresh.nextOutage)
        assertNull(ambientData(now.plusSeconds(120), preferences, snapshot, SourceStatus.AVAILABLE, listOf(row)).currentAir)
        assertNull(ambientData(now, preferences, snapshot, SourceStatus.UNAUTHORIZED, listOf(row)).currentAir)
        assertNull(ambientData(now, preferences.copy(hasToken = false), snapshot, SourceStatus.AVAILABLE, listOf(row)).air)
    }

    @Test
    fun rendersTimestampedWidgetInBothThemesAndAtLargeFont() {
        val snapshot = AirSnapshot(mapOf("3" to AirAlertState.ACTIVE), now.minusSeconds(300))
        val data = ambientData(now, preferences, snapshot, SourceStatus.UNAVAILABLE, listOf(row))
        val activity = RuntimeEnvironment.getApplication()
        val variants = listOf(Triple("light", false, 1f), Triple("dark", true, 1f), Triple("large-font", false, 2f))
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        variants.forEach { (label, dark, fontScale) ->
            val context = activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                uiMode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                this.fontScale = fontScale
            })
            val view = renderAlertsWidget(context, data).apply(context, FrameLayout(context))
            val air = view.findViewById<TextView>(R.id.widget_air).text.toString()
            assertTrue(air.contains("Air alert reported") && air.contains("10:55"))
            assertTrue(view.findViewById<TextView>(R.id.widget_next).text.contains("12:00"))
            val density = context.resources.displayMetrics.density
            val width = (350 * density).toInt()
            val height = (if (fontScale == 1f) 132 else 190).times(density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            output.resolve("widget-$label.png").outputStream().use { stream ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        }
    }
}
