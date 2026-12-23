package ua.olex.alerts

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.model.BatteryLog
import ua.olex.alerts.model.BatterySample

/** What must not go on costing requests or storage when no one looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundCostTest {
    // The repository is one per process and Robolectric gives every test a new app: start each with its own.
    @Before fun freshRepository() =
        AlertsRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    /**
     * A real activity, so that Compose runs under the window's own recomposer and is stopped the way Android stops it. Compose times its
     * delays by the real clock, not Robolectric's, so the interval here is 20 ms.
     */
    @Test fun theScreensRefreshStopsInTheBackgroundAndGoesOnWhenTheAppReturns() {
        var plain = 0
        var onScreen = 0
        val main = shadowOf(Looper.getMainLooper())
        fun pass(until: () -> Boolean) {
            val limit = System.nanoTime() + 10_000_000_000
            while (!until()) { assertTrue("ten seconds passed", System.nanoTime() < limit); main.idle(); Thread.sleep(2) }
        }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            LaunchedEffect(Unit) { while (true) { plain++; delay(20) } }
            RefreshOnScreen(true, every = 20) { onScreen++ }
        }
        pass { plain >= 5 && onScreen >= 5 }
        activity.pause().stop()
        main.idle()
        val plainThen = plain
        val onScreenThen = onScreen
        pass { plain >= plainThen + 20 }
        println("COST background, 20 intervals: ${plain - plainThen} reads from a plain effect, ${onScreen - onScreenThen} from RefreshOnScreen")
        assertEquals("a plain effect goes on without the screen, this one must not", onScreenThen, onScreen)
        activity.restart().start().resume()
        pass { onScreen > onScreenThen }
        activity.pause().stop().destroy()
    }

    private val quarter = 900_000L
    private fun sample(at: Long) = BatterySample(at, 4_000_000L - at % 1_000, 80, "PUSH", plugged = false, interactive = false)

    @Test fun aBatteryReadingRewritesItsDayAndTheOldSingleNoteStaysReadable() = runBlocking {
        val repository = AlertsRepository.Provider.get(RuntimeEnvironment.getApplication())
        val start = 20_000L * 86_400_000
        // Two weeks as the previous version stored them: one note, rewritten at every reading.
        val old = (0 until 14 * 96).fold(BatteryLog()) { log, i -> log.add(sample(start + i * quarter)) }
        repository.putNote("battery", BatteryStore.encode(old))
        val next = start + 14 * 96 * quarter
        BatteryStore.append(repository, sample(next))
        BatteryStore.append(repository, sample(next + quarter))
        val log = BatteryStore.flow(repository).first()
        assertEquals("the newest two weeks, old and new together", old.samples.drop(2) + sample(next) + sample(next + quarter), log.samples)
        assertEquals("the old note is left as it was", BatteryStore.encode(old), repository.note("battery"))

        val whole = BatteryStore.encode(old).length
        val day = (0 until 96).fold(BatteryLog()) { l, i -> l.add(sample(next + i * quarter)) }
        val mean = (1..96).sumOf { BatteryStore.encode(BatteryLog(day.samples.take(it))).length } / 96
        println("COST battery log, bytes per reading: whole $whole, day on average $mean")
        assertTrue(mean * 20 < whole)
    }

    @Test fun batteryNotesOlderThanTwoWeeksGoAndOtherNotesStay() = runBlocking {
        val repository = AlertsRepository.Provider.get(RuntimeEnvironment.getApplication())
        repository.putNote("battery", BatteryStore.encode(BatteryLog(listOf(sample(1_000)))))
        repository.putNote("battery_other", "kept")
        // Notes carry the time they were written, which is now: a reading fifteen days ahead finds them too old.
        BatteryStore.append(repository, sample(System.currentTimeMillis() + 15L * 86_400_000))
        assertEquals(null, repository.note("battery"))
        assertEquals("kept", repository.note("battery_other"))
        assertEquals(1, BatteryStore.flow(repository).first().samples.size)
    }
}
