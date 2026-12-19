package ua.olex.alerts

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.family.FamilyTheme
import ua.olex.family.MorphIcons
import ua.olex.family.MorphSymbol
import ua.olex.family.Surfaces
import java.io.File

/** Frames of each tab icon's gesture when it is chosen, one column per icon, 25 ms apart, to judge the motion by eye. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h140dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconFilmTest {
    @get:Rule val compose = createComposeRule()

    @Test fun film() {
        val names = listOf("notifications", "radar", "emoji_objects", "school", "bar_chart")
        var active by mutableStateOf(false)
        compose.setContent {
            FamilyTheme(dark = false) {
                Surface(color = Surfaces.page, modifier = Modifier.fillMaxSize()) {
                    Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        names.forEach { MorphSymbol(MorphIcons.of(it), active, size = 96.dp) }
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.waitForIdle()
        val frames = ArrayList<Bitmap>()
        fun grab() { frames += compose.onRoot().captureToImage().asAndroidBitmap() }
        active = true
        compose.mainClock.advanceTimeByFrame()
        for (i in 0 until 17) { grab(); compose.mainClock.advanceTimeBy(25) }
        compose.mainClock.advanceTimeBy(800); grab()
        // One column per icon, one row per frame: each icon's motion reads top to bottom.
        val cell = 116
        val sheet = Bitmap.createBitmap(cell * names.size, cell * frames.size, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        frames.forEachIndexed { f, b ->
            names.indices.forEach { i -> c.drawBitmap(Bitmap.createBitmap(b, 10 + i * cell, 10, cell - 20, cell - 20), (i * cell).toFloat(), (f * cell).toFloat(), null) }
        }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-icons-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Frames of the Alerts bottom bar while Map is tapped, from Now: the pill opening on its spring, the old one closing, both icons moving. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h120dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavBarFilmTest {
    @get:Rule val compose = createComposeRule()


    @Test fun schoolCordStaysInsideItsDrawingArea() {
        val icon = MorphIcons.of("school")
        val pose = FloatArray(icon.contours.size * 6)
        val path = androidx.compose.ui.graphics.Path()
        for (frame in 0..100) {
            icon.evaluate(icon.on, frame / 100f, pose)
            icon.build(1f, pose, path)
            val bounds = path.getBounds()
            check(bounds.left >= 0f && bounds.right <= 960f) { "Cord clipped at $frame%: $bounds" }
        }
    }

    /** Record the four Alerts destinations with one real Compose frame per sample. */
    @Test fun fourDestinations() {
        var tab by mutableStateOf(0)
        val items = alertsNavItems()
        var dark by mutableStateOf(false)
        compose.setContent {
            FamilyTheme(dark = dark) {
                Surface(color = Surfaces.page, modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                        ua.olex.family.FamilyNavBar(items, tab, { tab = it })
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        val directory = File("build/reports/alerts-motion").apply { mkdirs() }
        compose.waitForIdle()
        fun capture(key: String) {
            directory.resolve("$key.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        // Compare resting frames before injecting any platform ripples. RippleDrawable
        // runs independently of the Compose test clock and can leave a one-level tint.
        compose.mainClock.advanceTimeBy(800)
        capture("reference")
        // A second tap part-way through and a switch away must both settle.
        for (i in listOf(1, 1, 3, 2, 0)) {
            // The film below exercises real presses. Isolate reselect motion from native touch feedback here.
            compose.onNodeWithText(items[i].label).performClick()
            compose.mainClock.advanceTimeBy(96)
            check(tab == i)
        }
        compose.mainClock.advanceTimeBy(800)
        capture("settled")
        val expected = android.graphics.BitmapFactory.decodeFile(directory.resolve("reference.png").path)
        val settled = android.graphics.BitmapFactory.decodeFile(directory.resolve("settled.png").path)
        check(expected.sameAs(settled)) { "Interrupted navigation changed the resting bar" }
        for (theme in listOf("light", "dark")) {
            dark = theme == "dark"
            compose.mainClock.advanceTimeBy(800)
            for (i in listOf(1, 2, 3, 0)) {
                val node = compose.onNodeWithText(items[i].label)
                node.performTouchInput { down(center) }
                compose.mainClock.advanceTimeBy(48)
                node.performTouchInput { up() }
                repeat(47) { frame ->
                    compose.mainClock.advanceTimeByFrame()
                    capture("$theme-$i-$frame")
                }
                check(tab == i)
            }
        }
    }

    @Test fun film() {
        var tab by mutableStateOf(0)
        val items = alertsNavItems()
        compose.setContent { FamilyTheme(dark = false) { Surface(color = Surfaces.page, modifier = Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) { ua.olex.family.FamilyNavBar(items, tab, { tab = it }) } } } }
        compose.mainClock.autoAdvance = false
        compose.waitForIdle()
        val frames = ArrayList<Bitmap>()
        fun grab() { frames += compose.onRoot().captureToImage().asAndroidBitmap() }
        compose.onNodeWithText("Map").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(60)
        compose.onNodeWithText("Map").performTouchInput { up() }
        for (i in 0 until 20) { compose.mainClock.advanceTimeBy(20); grab() }
        val w = frames[0].width; val h = frames[0].height
        val sheet = Bitmap.createBitmap(w, h * frames.size, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        frames.forEachIndexed { i, b -> c.drawBitmap(b, 0f, (i * h).toFloat(), null) }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-nav-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

