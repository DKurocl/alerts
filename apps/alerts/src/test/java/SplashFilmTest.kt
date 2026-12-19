package ua.olex.alerts

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AnimatedVectorDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Frames of the splash bell, 40 ms apart, on the light and the dark splash surface, to judge its gesture by eye. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SplashFilmTest {
    @Test fun film() {
        android.animation.ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 1f)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cell = 216
        val count = 28
        val sheet = Bitmap.createBitmap(cell * count / 2, cell * 4, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        listOf(Color.rgb(0xFE, 0xF7, 0xFF), Color.rgb(0x14, 0x12, 0x18)).forEachIndexed { row, bg ->
            val bell = context.getDrawable(R.drawable.splash_bell) as AnimatedVectorDrawable
            bell.setBounds(0, 0, cell, cell)
            // Drive the bell's own AnimatorSet by hand so each frame is an exact time, not a guess at the looper.
            AnimatedVectorDrawable::class.java.getDeclaredMethod("forceAnimationOnUI").apply { isAccessible = true }.invoke(bell)
            bell.start()
            val ui = AnimatedVectorDrawable::class.java.getDeclaredField("mAnimatorSet").apply { isAccessible = true }.get(bell)
            val set = ui.javaClass.getDeclaredField("mSet").apply { isAccessible = true }.get(ui) as android.animation.AnimatorSet
            set.pause()
            check(set.totalDuration == 424L)
            val sample = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888)
            val snapshots = mutableSetOf<Int>()
            for (f in 0 until count) {
                set.setCurrentPlayTime(minOf(f * 16L, set.totalDuration))
                sample.eraseColor(bg)
                bell.draw(Canvas(sample))
                val pixels = IntArray(cell * cell)
                sample.getPixels(pixels, 0, cell, 0, 0, cell, cell)
                snapshots.add(pixels.contentHashCode())
                val x = (f % (count / 2)) * cell; val y = (row * 2 + f / (count / 2)) * cell
                c.drawBitmap(sample, x.toFloat(), y.toFloat(), null)
            }
            check(snapshots.size >= 20) { "Launch bell lost motion: ${snapshots.size} unique frames" }
        }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-splash-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
