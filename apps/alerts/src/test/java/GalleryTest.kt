package ua.olex.alerts

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.family.FamilyTheme
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun rendersShell() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val variants = listOf(
            Variant("light", dark = false, fontScale = 1f),
            Variant("dark", dark = true, fontScale = 1f),
            Variant("large-font", dark = false, fontScale = 2f),
        )
        val index = mutableIntStateOf(0)
        compose.setContent {
            val variant = variants[index.intValue]
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, variant.fontScale)) {
                FamilyTheme(dark = variant.dark) { AlertsShell() }
            }
        }
        variants.forEachIndexed { variantIndex, variant ->
            compose.runOnIdle { index.intValue = variantIndex }
            compose.onNodeWithText("Alerts").assertIsDisplayed()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            output.resolve("shell-${variant.name}.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    private data class Variant(val name: String, val dark: Boolean, val fontScale: Float)
}
