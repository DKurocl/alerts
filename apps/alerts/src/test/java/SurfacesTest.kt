package ua.olex.alerts

import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.FrameLayout
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import java.io.File
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SurfacesTest {
    private val queue = QueueId(1, 2)
    private val now = Instant.parse("2026-11-30T09:00:00Z") // 11:00 in Kyiv
    private val date = LocalDate.of(2026, 11, 30)
    private fun rows(times: String) = listOf(QueueSchedule(date, queue, ManualSchedule.parseRanges(date, times, OutageKind.PLANNED), now, false))
    /** A reading with raion detail: the owner's raion under alert for ACTIVE, only a neighbouring raion for PARTIAL. */
    private fun air(state: AirAlertState, checked: Instant = now.minusSeconds(30)) = AirSnapshot(mapOf(HOME_OBLAST to state), checked,
        when (state) { AirAlertState.ACTIVE -> mapOf("3/Хмельницький район" to null); AirAlertState.PARTIAL -> mapOf("3/Шепетівський район" to null); else -> emptyMap() })
    private fun content(state: AirAlertState?, mode: PollMode = PollMode.LIVE, q: QueueId? = queue, schedule: List<QueueSchedule> = rows("12:00-14:00"), checked: Instant = now.minusSeconds(30)) =
        AlertSurfaces.content(state?.let { air(it, checked) }, mode, q, schedule, now)

    @Test fun aYellowLevelAtHomeSaysSo() {
        val yellow = AirSnapshot(mapOf(HOME_OBLAST to AirAlertState.PARTIAL), now.minusSeconds(30), mapOf("3/Хмельницький район" to null),
            levels = mapOf("3/Хмельницький район" to ua.olex.alerts.model.AirAlertLevel.YELLOW))
        assertEquals("Air alert · Yellow level", AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now).state)
    }

    @Test fun anAlertIsAnAlertWithItsToneAndWords() {
        val c = content(AirAlertState.ACTIVE)
        assertEquals(Tone.ALERT, c.tone); assertEquals("Air alert", c.state)
        assertEquals(Tone.PARTIAL, content(AirAlertState.PARTIAL).tone); assertEquals("Alert nearby", content(AirAlertState.PARTIAL).state)
        // Without raion detail a partial oblast may include the owner's raion, so it is the full alert.
        assertEquals(Tone.ALERT, AlertSurfaces.content(AirSnapshot(mapOf(HOME_OBLAST to AirAlertState.PARTIAL), now.minusSeconds(30)), PollMode.LIVE, queue, rows("12:00-14:00"), now).tone)
        assertEquals(Tone.CALM, content(AirAlertState.NO_ALERT_REPORTED).tone); assertEquals("No alert", content(AirAlertState.NO_ALERT_REPORTED).state)
    }

    @Test fun withoutATokenOrAnAnswerNothingLooksCalm() {
        assertEquals("No data yet", content(null).state); assertEquals(Tone.UNKNOWN, content(AirAlertState.UNKNOWN).tone)
    }

    @Test fun anOldAnswerSaysWhenItWasChecked() {
        assertEquals("", content(AirAlertState.NO_ALERT_REPORTED).checked)
        assertEquals("Checked 10:00", content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(3600)).checked)
        assertEquals("Last known: no alert", content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(3600)).state)
        assertEquals("", content(AirAlertState.NO_ALERT_REPORTED, mode = PollMode.SAVER, checked = now.minusSeconds(600)).checked)
    }

    @Test fun powerAndTheNextOutageUseClockTimes() {
        val c = content(AirAlertState.NO_ALERT_REPORTED)
        assertEquals("Power on", c.power); assertEquals("Next outage 14:00-16:00".replace("14:00-16:00", "12:00-14:00"), c.next)
        val during = content(AirAlertState.NO_ALERT_REPORTED, schedule = rows("10:00-12:30"))
        assertEquals("Off 12:00", c.compactDetail)
        assertEquals("On 12:30", during.compactDetail)
        assertEquals("Power off until 12:30", during.power); assertEquals("", during.next)
        assertEquals("Choose your subqueue", content(AirAlertState.ACTIVE, q = null).power)
        assertEquals("No schedule yet", content(AirAlertState.ACTIVE, schedule = emptyList()).power)
    }

    @Test fun theTileSubtitleCarriesStateAndNextOutage() {
        assertEquals("Next outage 12:00-14:00", content(AirAlertState.NO_ALERT_REPORTED).tileSubtitle)
        assertEquals("No schedule yet", content(AirAlertState.ACTIVE, schedule = emptyList()).tileSubtitle)
        assertTrue(content(AirAlertState.ACTIVE).description.startsWith("Khmelnytskyi oblast. Air alert"))
    }

    @Test @Config(qualifiers = "w412dp-h915dp-notnight-xhdpi")
    fun lightWidgets() = renderWidgets("light")

    @Test @Config(qualifiers = "w412dp-h915dp-night-xhdpi")
    fun darkWidgets() = renderWidgets("dark")

    private fun renderWidgets(theme: String) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        val map = context.assets.open("map.txt").bufferedReader().use { ua.olex.alerts.model.UkraineMap.parse(it.readText()) }
        for (local in listOf(false, true)) {
            val view = CivilMapWidget.views(context, map, air(AirAlertState.ACTIVE), local).apply(context, FrameLayout(context))
            view.measure(View.MeasureSpec.makeMeasureSpec(520, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 520, 360)
            val bitmap = Bitmap.createBitmap(520, 360, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "widget-map-${if (local) "home" else "country"}-$theme.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val cases = mapOf("calm" to content(AirAlertState.NO_ALERT_REPORTED), "alert" to content(AirAlertState.ACTIVE, schedule = rows("10:00-12:30")),
            "partial" to content(AirAlertState.PARTIAL), "unknown" to content(null, checked = now), "stale" to content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(7200)))
        for ((name, c) in cases) for (compact in listOf(false, true)) {
            val view = AlertWidget.views(context, c, compact).apply(context, FrameLayout(context))
            val w = (context.resources.displayMetrics.density * 200).toInt(); val h = (context.resources.displayMetrics.density * (if (compact) 64 else 110)).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "widget-$name${if (compact) "-compact" else ""}-$theme.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
