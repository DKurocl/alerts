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

    @Test fun singleWidgetShowsOnlyASameDayStartForThisDistrict() {
        fun since(time: Instant, key: String = "3/Хмельницький район", age: Long = 0L): String? {
            val local = air(AirAlertState.ACTIVE).copy(activeRaions = mapOf(key to time))
            return AlertSurfaces.content(local, PollMode.LIVE, null, emptyList(), now.plusSeconds(age)).alertSince
        }
        assertEquals("10:50", since(now.minusSeconds(600)))
        assertEquals(null, since(now.minusSeconds(600), "3/Шепетівський район"))
        assertEquals(null, since(now.minusSeconds(600), age = 3600))
        assertEquals(null, since(now.plusSeconds(300)))
        assertEquals(null, since(now.minusSeconds(86400)))
    }

    @Test fun comparisonUsesOnlyTheSelectedKyivDay() {
        val start = rows("00:00-02:00").single().intervals.single()
        val late = rows("23:00-23:30").single().intervals.single()
        assertEquals(listOf(OutageKind.PLANNED to "00:00-02:00", OutageKind.POSSIBLE to "23:00-24:00"),
            comparisonTimes(date, listOf(late.copy(kind = OutageKind.POSSIBLE, end = late.end.plusSeconds(7200)),
                start.copy(start = start.start.minusSeconds(7200)))))
        assertTrue(comparisonTimes(date.plusDays(1), listOf(start, late)).isEmpty())
    }

    @Test fun aYellowLevelAtHomeSaysSo() {
        val yellow = AirSnapshot(mapOf(HOME_OBLAST to AirAlertState.PARTIAL), now.minusSeconds(30), mapOf("3/Хмельницький район" to null),
            levels = mapOf("3/Хмельницький район" to ua.olex.alerts.model.AirAlertLevel.YELLOW))
        val local = AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now)
        assertEquals("Air alert · Yellow level", local.state)
        assertEquals("Air alert", local.widgetTitle)
        assertTrue(local.description.contains("Yellow level"))
        assertEquals(Tone.YELLOW, local.tone)
        assertTrue(local.tone.localAlert)
        assertTrue(!Tone.PARTIAL.localAlert)
        val cached = AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now.plusSeconds(3600))
        assertEquals(Tone.UNKNOWN, cached.tone)
        assertEquals("Last: air alert", cached.widgetTitle)
        assertEquals("Stale", cached.singleLabel)
        assertEquals("Alert", local.singleLabel)
        assertEquals("No data", content(null).singleLabel)
        assertEquals("Nearby", content(AirAlertState.PARTIAL).singleLabel)
        assertEquals("Alert", content(AirAlertState.ACTIVE).singleLabel)
        assertEquals("No alert", content(AirAlertState.NO_ALERT_REPORTED).singleLabel)
        assertEquals(cached.checked, cached.widgetFooter)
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

    @Test fun failedReadMasksEvenRecentCalmUntilRecovery() {
        val calm = air(AirAlertState.NO_ALERT_REPORTED)
        val failed = AlertSurfaces.content(calm, PollMode.LIVE, queue, emptyList(), now, readFailed = true)
        assertEquals(Tone.UNKNOWN, failed.tone)
        assertEquals("Stale", failed.singleLabel)
        assertEquals("Last: no alert", failed.widgetTitle)
        assertEquals(failed.checked, failed.tileSubtitle)
        assertEquals(Tone.CALM, AlertSurfaces.content(calm, PollMode.LIVE, queue, emptyList(), now).tone)
    }

    @Test fun anOldAnswerSaysWhenItWasChecked() {
        assertEquals("", content(AirAlertState.NO_ALERT_REPORTED).checked)
        assertEquals("Checked 10:00", content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(3600)).checked)
        assertEquals("Last known: no alert", content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(3600)).state)
        assertEquals("", content(AirAlertState.NO_ALERT_REPORTED, mode = PollMode.SAVER, checked = now.minusSeconds(600)).checked)
    }

    @Test fun powerAndTheNextOutageUseClockTimes() {
        val c = content(AirAlertState.NO_ALERT_REPORTED)
        assertEquals("No planned outage now", c.power); assertEquals("Next planned 12:00-14:00", c.next)
        val during = content(AirAlertState.NO_ALERT_REPORTED, schedule = rows("10:00-12:30"))
        assertEquals("Planned 12:00", c.compactDetail)
        assertEquals("Plan ends 12:30", during.compactDetail)
        assertEquals("Planned outage to 12:30", during.power); assertEquals("", during.next)
        assertEquals("Choose your subqueue", content(AirAlertState.ACTIVE, q = null).power)
        assertEquals("No schedule yet", content(AirAlertState.ACTIVE, schedule = emptyList()).power)
    }

    @Test fun possibleOutageNowComesBeforeTheNextPlannedTimeOnASmallWidget() {
        val later = rows("12:00-14:00")
        val possible = rows("10:00-11:30").single().intervals.single().copy(kind = ua.olex.alerts.model.OutageKind.POSSIBLE)
        val reading = content(AirAlertState.NO_ALERT_REPORTED, schedule = later.map { it.copy(intervals = it.intervals + possible) })
        assertEquals("Possible outage", reading.compactDetail)
        assertEquals("Next planned 12:00-14:00", reading.next)
    }

    @Test fun theTileSubtitleCarriesStateAndNextOutage() {
        assertEquals("Planned 12:00", content(AirAlertState.NO_ALERT_REPORTED).tileSubtitle)
        assertEquals("No queue", content(AirAlertState.ACTIVE, q = null).tileSubtitle)
        assertEquals("Plan ends 12:30", content(AirAlertState.ACTIVE, schedule = rows("10:00-12:30")).tileSubtitle)
        assertEquals("Checked 10:00", content(AirAlertState.ACTIVE, checked = now.minusSeconds(3600)).tileSubtitle)
        assertEquals("No schedule", content(AirAlertState.ACTIVE, schedule = emptyList()).tileSubtitle)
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
        val yellow = air(AirAlertState.ACTIVE).copy(levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.YELLOW))
        val cases = mapOf("yellow" to AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now), "calm" to content(AirAlertState.NO_ALERT_REPORTED), "alert" to content(AirAlertState.ACTIVE, schedule = rows("10:00-12:30")),
            "partial" to content(AirAlertState.PARTIAL), "unknown" to content(null, checked = now), "stale" to content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(7200)))
        for ((name, c) in cases) for ((variant, width, height) in listOf(
            Triple("", 200, 110), Triple("-compact", 200, 64), Triple("-narrow", 110, 40), Triple("-single", 56, 56), Triple("-pixel", 68, 106), Triple("-minimum", 64, 96), Triple("-slim", 54, 84), Triple("-tiny", 40, 40))) {
            val single = variant in listOf("-single", "-pixel", "-minimum", "-slim", "-tiny")
            val sample = if (c.tone.localAlert) c.copy(alertSince = "10:39") else c
            val view = AlertWidget.views(context, sample, variant.isNotEmpty(), variant == "-narrow",
                single = single, tall = height >= 84, roomy = height >= 96, tiny = variant == "-tiny").apply(context, FrameLayout(context))
            val w = (context.resources.displayMetrics.density * width).toInt()
            val h = (context.resources.displayMetrics.density * height).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
            if (single) {
                val label = view.findViewById<android.widget.TextView>(R.id.widget_state)
                val time = view.findViewById<View>(R.id.widget_since)
                assertTrue(label.bottom <= h && view.findViewById<View>(R.id.widget_icon).top >= 0)
                assertEquals(height >= 96 && c.tone.localAlert, time.visibility == View.VISIBLE)
                if (time.visibility == View.VISIBLE) {
                    assertTrue(time.bottom <= h - 5 * context.resources.displayMetrics.density)
                    assertEquals("Since 10:39", (time as android.widget.TextView).text.toString())
                }
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "widget-$name$variant-$theme.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
