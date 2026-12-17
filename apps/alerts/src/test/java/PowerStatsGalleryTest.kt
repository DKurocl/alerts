package ua.olex.alerts

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.family.FamilyTheme
import ua.olex.family.LocalInline
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** The whole statistics page on a screen tall enough to show it, so no card is ever left unseen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h2700dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PowerStatsGalleryTest {
    @get:Rule val compose = createComposeRule()
    private val queue = QueueId(1, 2)
    private val date = LocalDate.of(2026, 11, 30)
    private val now = Instant.parse("2026-11-30T09:00:00Z")
    private val shapes = listOf("06:00-08:00; 14:00-18:00; 21:00-23:00", "no outages", "08:00-10:00; 13:00-17:00; 20:00-23:00", "10:00-13:00; 17:00-20:00",
        "11:00-14:00; 18:00-22:00", "08:00-11:00; 14:00-18:00; 23:00-24:00", "06:00-08:00; 18:00-21:00", "02:00-06:00; 14:00-18:00; 22:00-24:00")
    private val archive = (0..42).flatMap { d -> val day = date.minusDays(d.toLong()); QueueId.all.mapIndexed { i, q ->
        QueueSchedule(day, q, ManualSchedule.parseRanges(day, shapes[(i + d / 2) % shapes.size], OutageKind.PLANNED), now, false) } }
    private val state = ScheduleState(now, AlertSettings(PollMode.OFF, queue, false, 50, false), ua.olex.family.Load.Ready(emptyList()), SourceStatus.AVAILABLE, false, ReminderAccess(true, false), ua.olex.family.Load.Ready(archive))

    @Test
    fun rendersTheWholePage() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val dark = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme(dark = dark.value) { PowerStatsPage(state) {} } } }
        listOf("light" to false, "dark" to true).forEach { (name, isDark) ->
            compose.runOnIdle { dark.value = isDark }
            compose.waitForIdle()
            output.resolve("power-stats-full-$name.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
