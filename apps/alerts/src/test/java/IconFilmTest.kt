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

    @Test fun film() {
        var tab by mutableStateOf(0)
        val items = listOf(ua.olex.family.NavItem("Now", "notifications"), ua.olex.family.NavItem("Map", "radar"), ua.olex.family.NavItem("Power", "emoji_objects"),
            ua.olex.family.NavItem("Classes", "school"), ua.olex.family.NavItem("History", "bar_chart"))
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

