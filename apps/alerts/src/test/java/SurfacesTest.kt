package ua.olex.alerts

import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.FrameLayout
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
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

    private fun geometry(): MapGeometry {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return MapGeometry(CivilMapGeometry.outlines(context.assets), emptyList())
    }

    @Test fun partialOblastWithoutNamedRaionsDoesNotGiveAFalseAllClear() {
        val map = geometry().map
        val home = "3/Хмельницький район"
        val partial = air(AirAlertState.PARTIAL)
        for (rows in listOf(null, emptyMap<String, Instant?>(), mapOf("14/Бучанський район" to now))) {
            val sample = partial.copy(activeRaions = rows)
            assertEquals(AirAlertState.PARTIAL, sample.stateOf(home))
            val card = mapCard(map, sample, now)
            assertTrue(card.legend.any { it.partial })
            val rings = (map.oblasts + map.raions).filter { it.uid == HOME_OBLAST }.map { it.xs }.toSet()
            val shown = card.shapes.filter { it.xs in rings }
            assertTrue(shown.isNotEmpty())
            assertTrue(shown.filter { it.raion || rows == null }.all { it.state == AirAlertState.PARTIAL })
        }
        assertEquals(AirAlertState.NO_ALERT_REPORTED, partial.stateOf(home))
        assertEquals(AirAlertState.ACTIVE, partial.stateOf("3/Шепетівський район"))
        assertEquals(AirAlertState.ACTIVE, air(AirAlertState.ACTIVE).copy(activeRaions = emptyMap()).stateOf(home))
        assertEquals(AirAlertState.UNKNOWN, air(AirAlertState.UNKNOWN).stateOf(home))
    }

    @Test fun partialWithoutANamedDistrictStaysRegionalOnTheWidget() {
        val regional = air(AirAlertState.PARTIAL).copy(activeRaions = emptyMap())
        fun display(sample: AirSnapshot, failed: Boolean = false) =
            AlertSurfaces.content(sample, PollMode.LIVE, queue, emptyList(), now, readFailed = failed)
        assertEquals("Alert in the oblast", display(regional).state)
        assertEquals("Oblast", display(regional).singleLabel)
        val yellow = regional.copy(activeRaions = null, levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.YELLOW))
        assertEquals(Tone.YELLOW, display(yellow).tone)
        assertEquals("Alert in the oblast", display(yellow).widgetTitle)
        assertTrue(display(yellow).singleDescription.startsWith("Alert in the oblast"))
        assertEquals("Alert nearby", display(air(AirAlertState.PARTIAL)).state)
        assertEquals(Tone.UNKNOWN, display(regional, failed = true).tone)
        assertEquals(Tone.UNKNOWN, display(regional.copy(checkedAt = now.minusSeconds(241))).tone)
    }

    @Test fun sharedMapAndWidgetAgreeAboutAgeAndFailedRefreshes() {
        val map = geometry().map
        val sample = air(AirAlertState.NO_ALERT_REPORTED).copy(states = oblastNames.keys.associateWith { AirAlertState.NO_ALERT_REPORTED })
        for (mode in listOf(PollMode.LIVE, PollMode.SAVER)) {
            val limit = if (mode == PollMode.SAVER) 1200L else 240L
            for (age in listOf(-121L, -120L, 0L, 600L, limit, limit + 1)) {
                for (failed in listOf(false, true)) {
                    val reading = sample.copy(checkedAt = now.minusSeconds(age))
                    val cached = failed || age !in -120L..limit
                    val card = mapCard(map, reading, now, cached = failed, mode = mode)
                    assertEquals(cached, card.subtitle.contains("Cached"))
                    assertEquals(!cached, card.subtitle.startsWith("No alerts reported"))
                    val widget = AlertSurfaces.content(reading, mode, queue, emptyList(), now, readFailed = failed)
                    assertEquals(cached, widget.tone == Tone.UNKNOWN)
                }
            }
        }
    }

    @Test fun settlementNamesTryBothSidesThenAboveAndBelowWithoutMovingTheDot() {
        val anchor = Rect(90f, 90f, 110f, 110f)
        val size = IntSize(40, 12)
        val occupied = mutableListOf(anchor)
        fun next() = townLabelBox(anchor, size) { label -> occupied.none { it.overlaps(label) } }
        val right = requireNotNull(next())
        assertEquals(anchor.right, right.left)
        occupied.add(right)
        val left = requireNotNull(next())
        assertEquals(anchor.left, left.right)
        occupied.add(left)
        val above = requireNotNull(next())
        assertEquals(anchor.top, above.bottom)
        occupied.add(above)
        val below = requireNotNull(next())
        assertEquals(anchor.bottom, below.top)
        occupied.add(below)
        assertEquals(null, next())
    }

    @Test fun mapPanningReusesOnlyACompleteUnscaledWindowOfTheSameReading() {
        val g = geometry()
        val reading = air(AirAlertState.ACTIVE)
        val region = reading.activeRaions!!.keys.single()
        for (size in listOf(IntSize(996, 1401), IntSize(996, 1670), IntSize(1500, 700), IntSize(1600, 2000))) {
            val view = g.homeViewport(size, region)
            val buffer = g.panWindow(view)
            assertTrue(buffer.size.width >= size.width && buffer.size.height >= size.height)
            assertTrue(buffer.size.width.toLong() * buffer.size.height <= MAX_MAP_PIXELS)
            assertEquals(view.zoom, buffer.zoom)
            val key = BackdropKey(g, reading, view, buffer)
            assertTrue(key.matches(g, reading, view))
            val first = view.copy(origin = buffer.origin)
            val last = first.copy(origin = first.origin - Offset(
                (buffer.size.width - size.width).toFloat(), (buffer.size.height - size.height).toFloat()))
            assertTrue(key.matches(g, reading, first))
            assertTrue(key.matches(g, reading, last))
            assertTrue(!key.matches(g, reading, first.copy(origin = first.origin + Offset(1f, 0f))))
            assertTrue(!key.matches(g, reading, last.copy(origin = last.origin - Offset(0f, 1f))))
            assertTrue(!key.matches(g, reading, first.copy(zoom = view.zoom + 0.1f)))
            assertTrue(!key.matches(g, reading.copy(activeRaions = null), last))
        }
    }

    @Test fun mapBackgroundTracksPaintButIgnoresCheckTimes() {
        val g = geometry()
        val reading = air(AirAlertState.PARTIAL)
        val region = reading.activeRaions!!.keys.single()
        val view = g.homeViewport(androidx.compose.ui.unit.IntSize(996, 1401), region)
        val key = BackdropKey(g, reading, view)
        fun matches(next: AirSnapshot) = key.matches(g, next, view)
        assertTrue(matches(reading.copy(checkedAt = now, activeRaions = mapOf(region to now))))
        assertTrue(!matches(reading.copy(activeRaions = mapOf("other" to null))))
        assertTrue(!matches(reading.copy(levels = mapOf(region to ua.olex.alerts.model.AirAlertLevel.YELLOW))))
        assertTrue(!matches(reading.copy(states = mapOf(HOME_OBLAST to AirAlertState.ACTIVE))))
        val unknown = BackdropKey(g, reading.copy(activeRaions = null), view)
        assertTrue(!unknown.matches(g, reading.copy(activeRaions = emptyMap()), view))
    }

    @Test fun mapBackgroundRequiresExactViewportAndGeometry() {
        val g = geometry()
        val reading = air(AirAlertState.ACTIVE)
        val size = androidx.compose.ui.unit.IntSize(996, 1401)
        val region = reading.activeRaions!!.keys.single()
        val view = g.homeViewport(size, region)
        val key = BackdropKey(g, reading, view)
        assertTrue(key.matches(g, reading, g.homeViewport(size, region)))
        assertTrue(!key.matches(g, reading, view.copy(size = androidx.compose.ui.unit.IntSize(996, 1400))))
        assertTrue(!key.matches(g, reading, view.copy(origin = view.origin + androidx.compose.ui.geometry.Offset(0.25f, 0f))))
        assertTrue(!key.matches(g, reading, view.copy(zoom = view.zoom + 0.01f)))
        assertTrue(!key.matches(g, reading, g.homeViewport(size, "missing")))
        assertTrue(!key.matches(geometry(), reading, view))
    }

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

    @Test fun widgetLinksHaveExplicitDestinationsAndRequestAnUpdate() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (tab in listOf(Tab.NOW, Tab.MAP)) {
            val entry = AlertWidget.openIntent(context, tab)
            assertEquals(MainActivity::class.java.name, entry.component?.className)
            assertEquals(tab.name, entry.getStringExtra("tab"))
            assertTrue(entry.getBooleanExtra(AlertWidget.FROM_WIDGET, false))
            assertTrue(entry.flags and android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
            assertTrue(entry.flags and android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        }
    }

    @Test fun singleWidgetShowsOnlyTheMostUsefulTime() {
        val calm = AirAlertState.NO_ALERT_REPORTED
        assertEquals("Off 12:00", content(calm).detailLine())
        assertEquals("To 12:30", content(calm, schedule = rows("10:00-12:30")).detailLine())
        assertEquals(null, content(calm, q = null).detailLine())
        assertEquals(null, content(calm, schedule = emptyList()).detailLine())
        val tomorrow = date.plusDays(1)
        val nextDay = QueueSchedule(tomorrow, queue, ManualSchedule.parseRanges(tomorrow, "01:00-02:00", OutageKind.PLANNED), now, false)
        assertEquals(null, content(calm, schedule = rows("06:00-07:00") + nextDay).detailLine())
        assertEquals(null, content(AirAlertState.ACTIVE).detailLine())
        assertEquals("1 raion", content(AirAlertState.PARTIAL).detailLine())
        assertEquals(null, content(null).detailLine())
        val expired = content(calm, checked = now.minusSeconds(3600))
        assertEquals("Last 10:00", expired.detailLine())
        assertEquals(null, expired.singlePower)
        assertTrue(expired.singleDescription.contains("Checked 10:00"))
        assertEquals("29 Nov", content(calm, checked = now.minusSeconds(86400)).detailLine())
        assertEquals(null, content(calm, checked = now.plusSeconds(7200)).detailLine())
        assertEquals("Last 10:00", content(calm, q = null, checked = now.minusSeconds(3600)).detailLine())
    }

    @Test fun nearbyCountsAreLocalAndExplicitLevelsNeverComeFromColourAlone() {
        val local = air(AirAlertState.ACTIVE)
        val red = local.copy(levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.RED))
        fun render(snapshot: AirSnapshot) = AlertSurfaces.content(snapshot, PollMode.LIVE, null, emptyList(), now)
        assertEquals("Air alert", render(local).singleLabel)
        assertEquals("Red alert", render(red).singleLabel)
        val other = air(AirAlertState.PARTIAL).copy(activeRaions = mapOf(
            "3/Шепетівський район" to null, "3/Кам'янець-Подільський район" to null, "9/Elsewhere" to null))
        assertEquals("2 raions", render(other).detailLine())
        assertTrue(render(other).singleDescription.contains("2 raions"))
        assertEquals("Last 10:00", render(other.copy(checkedAt = now.minusSeconds(3600))).detailLine())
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
        assertEquals("Yellow alert", local.widgetTitle)
        assertTrue(local.description.contains("Yellow level"))
        assertEquals(Tone.YELLOW, local.tone)
        assertTrue(local.tone.localAlert)
        assertTrue(!Tone.PARTIAL.localAlert)
        val cached = AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now.plusSeconds(3600))
        assertEquals(Tone.UNKNOWN, cached.tone)
        assertEquals("Last: air alert", cached.widgetTitle)
        assertEquals("Unknown", cached.singleLabel)
        assertEquals("Yellow alert", local.singleLabel)
        assertEquals("No data", content(null).singleLabel)
        assertEquals("Nearby", content(AirAlertState.PARTIAL).singleLabel)
        assertEquals("Air alert", content(AirAlertState.ACTIVE).singleLabel)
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
        assertEquals("Unknown", failed.singleLabel)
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
        assertEquals(null, reading.detailLine())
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

    @Test @Config(qualifiers = "w412dp-h915dp-notnight-xhdpi")
    fun cachedWidgetsFollowLauncherThemeWithoutAnotherUpdate() {
        val base = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sample = content(AirAlertState.ACTIVE)
        val small = AlertWidget.views(base, sample, single = true, tall = true, roomy = true)
        val large = AlertWidget.views(base, sample)
        val map = CivilMapWidget.views(base, CivilMapGeometry.outlines(base.assets), air(AirAlertState.ACTIVE), false)
        for (theme in listOf("+night", "+notnight")) {
            org.robolectric.RuntimeEnvironment.setQualifiers(theme)
            val host = FrameLayout(base)
            val one = small.apply(base, host)
            assertEquals(base.getColor(R.color.single_alert_surface), one.backgroundTintList!!.defaultColor)
            assertEquals(base.getColor(R.color.single_alert_label),
                one.findViewById<android.widget.TextView>(R.id.widget_state).currentTextColor)
            assertEquals(base.getColor(R.color.widget_alert_text), large.apply(base, host)
                .findViewById<android.widget.TextView>(R.id.widget_state).currentTextColor)
            val scheme = SharePalette.of(base).scheme
            val picture = map.apply(base, host)
            assertEquals(MapColors(scheme).water.toArgb(), picture.backgroundTintList!!.defaultColor)
            assertEquals(scheme.onSurface.toArgb(), picture.findViewById<android.widget.TextView>(R.id.map_title).currentTextColor)
            assertTrue(picture.findViewById<android.widget.ImageView>(R.id.map_picture).drawable != null)
        }
    }

    @Test fun homeWidgetReapplyClearsAnOldClockAndRestoresOtherStates() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun tile(sample: SurfaceContent) = AlertWidget.views(context, sample, single = true, tall = true, roomy = true)
        val warning = content(AirAlertState.ACTIVE).copy(alertSince = "07:42")
        val view = tile(warning).apply(context, FrameLayout(context))
        val primary = view.findViewById<android.widget.TextView>(R.id.widget_state)
        val secondary = view.findViewById<View>(R.id.widget_detail)
        assertEquals("07:42", primary.text.toString())
        tile(warning.copy(alertSince = null)).reapply(context, view)
        assertEquals(View.GONE, primary.visibility)
        assertTrue(primary.text.isEmpty())
        assertEquals(View.GONE, secondary.visibility)
        tile(content(AirAlertState.NO_ALERT_REPORTED)).reapply(context, view)
        assertEquals(View.VISIBLE, secondary.visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_bolt).visibility)
        tile(content(null)).reapply(context, view)
        assertEquals(View.VISIBLE, primary.visibility)
        assertEquals("No data", primary.text.toString())
        assertEquals(View.GONE, secondary.visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_bolt).visibility)
    }

    @Test fun reusingLauncherViewsRestoresNormalTextAndInsets() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val old = content(AirAlertState.ACTIVE)
        val fresh = content(AirAlertState.NO_ALERT_REPORTED)
        val parent = FrameLayout(context)
        for (single in listOf(true, false)) {
            val current = AlertWidget.views(context, old, compact = !single, narrow = !single, single = single).apply(context, parent)
            val update = AlertWidget.views(context, fresh, compact = !single, single = single, tall = single)
            update.reapply(context, current)
            val reference = update.apply(context, parent)
            assertEquals(reference.paddingLeft, current.paddingLeft)
            assertEquals(reference.paddingTop, current.paddingTop)
            assertEquals(View.VISIBLE, current.findViewById<View>(R.id.widget_icon).visibility)
            for (id in listOf(R.id.widget_state, if (single) R.id.widget_since else R.id.widget_power)) {
                val text = current.findViewById<android.widget.TextView>(id)
                assertEquals(reference.findViewById<android.widget.TextView>(id).currentTextColor, text.currentTextColor)
            }
        }
    }

    // Fixed 1x1 cell in the owner's launcher. The screenshot is 1150 by 2560;
    // match its visible bounds in pixels, independently of the other host fallback tests.
    @Test @Config(qualifiers = "w448dp-h998dp-night-411dpi")
    fun pixelHomeCellMatchesTheTallLauncherReference() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val folder = File("build/reports/ui-previews").apply { mkdirs() }
        val density = context.resources.displayMetrics.density
        val width = 175
        val height = 273
        assertTrue(kotlin.math.abs(width / density - 68f) < 1f)
        assertTrue(kotlin.math.abs(height / density - 106f) < 1f)
        val active = content(AirAlertState.ACTIVE).copy(alertSince = "02:48")
        val calm = content(AirAlertState.NO_ALERT_REPORTED)
        val samples = mapOf(
            "yellow" to active.copy(tone = Tone.YELLOW),
            "red" to active.copy(level = ua.olex.alerts.model.AirAlertLevel.RED),
            "untimed" to active.copy(alertSince = null),
            "calm" to calm,
            "ending" to content(AirAlertState.NO_ALERT_REPORTED, schedule = rows("10:00-12:30")),
            "stale" to content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(7200)),
            "partial" to content(AirAlertState.PARTIAL),
            "unknown" to content(null),
        )
        for ((key, sample) in samples) {
            val view = AlertWidget.views(context, sample, single = true, tall = true, roomy = true)
                .apply(context, FrameLayout(context))
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            val visible = listOf(R.id.widget_icon, R.id.widget_state, R.id.widget_detail)
                .map { view.findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }
            assertTrue(visible.zipWithNext().all { (a, b) -> a.bottom <= b.top })
            assertTrue(kotlin.math.abs(visible.first().top + visible.last().bottom - height) <= 1)
            if (sample.tone.localAlert) assertEquals(if (sample.alertSince == null) 1 else 2, visible.size)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            folder.resolve("pixel-1x1-$key.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test fun largeTextWidgets() = renderWidgets("large", 2f)

    private fun renderWidgets(theme: String, scale: Float = 1f) {
        val base = ApplicationProvider.getApplicationContext<android.content.Context>()
        val context = if (scale == 1f) base else base.createConfigurationContext(
            android.content.res.Configuration(base.resources.configuration).apply { fontScale = scale })
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        val map = context.assets.open("map.txt").bufferedReader().use { ua.olex.alerts.model.UkraineMap.parse(it.readText()) }
        for (local in listOf(false, true)) {
            val sample = CivilMapWidget.preview(context, map, local).apply(context, FrameLayout(context))
            assertEquals("Preview", sample.findViewById<android.widget.TextView>(R.id.map_time).text.toString())
            assertTrue(sample.findViewById<android.widget.ImageView>(R.id.map_picture).drawable != null)
            val view = CivilMapWidget.views(context, map, air(AirAlertState.ACTIVE), local).apply(context, FrameLayout(context))
            view.measure(View.MeasureSpec.makeMeasureSpec(520, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 520, 360)
            val dp = context.resources.displayMetrics.density
            for (id in listOf(R.id.map_title, R.id.map_time)) {
                val line = view.findViewById<android.widget.TextView>(id)
                assertEquals(1, line.lineCount)
                assertTrue(line.paint.measureText(line.text.toString()) <= line.width + 1f)
            }
            assertTrue(view.findViewById<View>(R.id.map_picture).height >= 360 - 68 * dp)
            val bitmap = Bitmap.createBitmap(520, 360, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "widget-map-${if (local) "home" else "country"}-$theme.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val yellow = air(AirAlertState.ACTIVE).copy(levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.YELLOW))
        val red = air(AirAlertState.ACTIVE).copy(levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.RED))
        val cases = mapOf("red" to AlertSurfaces.content(red, PollMode.LIVE, queue, rows("12:00-14:00"), now),
            "ending" to content(AirAlertState.NO_ALERT_REPORTED, schedule = rows("10:00-12:30")),
            "yellow" to AlertSurfaces.content(yellow, PollMode.LIVE, queue, rows("12:00-14:00"), now), "calm" to content(AirAlertState.NO_ALERT_REPORTED), "alert" to content(AirAlertState.ACTIVE, schedule = rows("10:00-12:30")),
            "partial" to content(AirAlertState.PARTIAL), "unknown" to content(null, checked = now), "stale" to content(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(7200)))
        for ((name, c) in cases) for ((variant, width, height) in listOf(
            Triple("", 200, 110), Triple("-compact", 200, 64), Triple("-narrow", 110, 40), Triple("-single", 56, 56), Triple("-pixel", 68, 106), Triple("-minimum", 62, 96), Triple("-slim", 54, 84), Triple("-short", 54, 72), Triple("-tiny", 40, 40))) {
            val single = variant in listOf("-single", "-pixel", "-minimum", "-slim", "-short", "-tiny")
            val sample = if (c.tone.localAlert) c.copy(alertSince = "10:39") else c
            val view = AlertWidget.views(context, sample, variant.isNotEmpty(), variant == "-narrow",
                single = single, tall = height >= 72, roomy = height >= 96, shortCell = variant == "-short", tiny = variant == "-tiny").apply(context, FrameLayout(context))
            val w = (context.resources.displayMetrics.density * width).toInt()
            val h = (context.resources.displayMetrics.density * height).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
            if (single) {
                val label = view.findViewById<android.widget.TextView>(R.id.widget_state)
                val time = view.findViewById<android.widget.TextView>(R.id.widget_since)
                val detail = view.findViewById<View>(R.id.widget_detail)
                val icon = view.findViewById<View>(R.id.widget_icon)
                assertTrue(icon.top >= 0 && icon.bottom <= h)
                val iconOnly = variant == "-tiny"
                val powerOnly = height >= 72 && sample.tone == Tone.CALM && sample.singlePower != null
                assertEquals(!iconOnly && !powerOnly, label.visibility == View.VISIBLE)
                if (iconOnly) {
                    assertTrue(kotlin.math.abs(h - icon.top - icon.bottom) <= 1)
                } else if (!powerOnly) {
                    assertTrue(label.top >= icon.bottom && label.bottom <= h)
                    if (width == height) assertTrue(label.left >= 6 * context.resources.displayMetrics.density)
                    assertEquals(if (sample.tone.localAlert) "10:39" else sample.singleLabel, label.text.toString())
                    assertTrue("$name$variant: " + label.text, label.paint.measureText(label.text.toString()) <= label.width + 1f)
                }
                if (sample.tone.localAlert) {
                    assertTrue(view.contentDescription.toString().contains(sample.singleLabel))
                    assertTrue(view.contentDescription.toString().contains("Since 10:39"))
                }
                assertEquals(height >= 72 && !sample.tone.localAlert && sample.detailLine() != null, detail.visibility == View.VISIBLE)
                assertTrue(view.contentDescription.toString().contains("Tap to refresh"))
                if (detail.visibility == View.VISIBLE) {
                    assertTrue(detail.top >= (if (powerOnly) icon.bottom else label.bottom) && detail.bottom <= h - 5 * context.resources.displayMetrics.density)
                    assertEquals(sample.detailLine(), time.text.toString())
                    val bolt = view.findViewById<android.widget.ImageView>(R.id.widget_bolt)
                    assertEquals(c.tone == Tone.CALM, bolt.visibility == View.VISIBLE)
                    if (c.tone == Tone.CALM) assertTrue(bolt.drawable != null)
                    assertTrue("$name$variant: " + time.text, time.paint.measureText(time.text.toString()) <= time.width + 1f)
                }
            }
            if (!single) {
                val ids = listOf(R.id.widget_state, R.id.widget_power, R.id.widget_next)
                for (id in ids) {
                    val text = view.findViewById<android.widget.TextView>(id) ?: continue
                    if (text.text.isBlank()) continue
                    val key = "$name$variant $theme " + text.text
                    assertTrue(key, text.layout.height <= text.height + 1)
                    if (text.maxLines == 1) assertTrue(key, text.paint.measureText(text.text.toString()) <= text.width + 1f)
                }
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "widget-$name$variant-$theme.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
