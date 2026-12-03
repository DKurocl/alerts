package ua.olex.family

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.view.animation.PathInterpolator
import android.window.SplashScreenView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import java.time.Duration
import java.time.Instant

/** How far the app has come up after the splash (0 hidden, 1 shown). Read in the draw phase by [Modifier.splashReveal]. */
class RevealState(start: Float = 0f) {
    var value by mutableFloatStateOf(start)
}

/** Brings the page in as the splash leaves: it grows from 94 % to full size while it fades in (fade through). */
fun Modifier.splashReveal(state: RevealState): Modifier = graphicsLayer {
    val t = state.value
    alpha = (t * 1.4f).coerceAtMost(1f)
    val s = 0.94f + 0.06f * t
    scaleX = s; scaleY = s
}

/**
 * From the splash into the app, the same in every app of the family: Android shows the app's splash
 * icon and plays its gesture to the end; then the icon grows by 12 % as it fades (it passes through
 * the screen towards the reader) and the splash fades a beat later, both as ViewPropertyAnimators on
 * the RenderThread so they keep the screen's full rate while the main thread builds the page; the
 * page grows in under them from 94 % from 90 ms over 360 ms. Nothing flies sideways and no plate lingers.
 *
 * Call [install] in onCreate before setContent with the [RevealState] that the root wraps with
 * [splashReveal]. Without the splash (a warm start) [RevealState] is simply set to 1.
 */
object SplashHandoff {
    fun install(activity: Activity, reveal: RevealState) {
        activity.splashScreen.setOnExitAnimationListener { splash ->
            if (!ValueAnimator.areAnimatorsEnabled()) { reveal.value = 1f; splash.remove(); return@setOnExitAnimationListener }
            val end = splash.iconAnimationStart?.plus(splash.iconAnimationDuration ?: Duration.ZERO)
            val wait = end?.let { (it.toEpochMilli() - Instant.now().toEpochMilli()).coerceIn(0, 900) } ?: 0
            splash.postDelayed({ handOver(splash, reveal) }, wait)
        }
    }

    private fun handOver(splash: SplashScreenView, reveal: RevealState) {
        val accelerate = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
        val decelerate = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        splash.iconView?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.alpha(0f)?.setDuration(180)?.setInterpolator(accelerate)?.start()
        splash.animate().alpha(0f).setStartDelay(40).setDuration(220).setInterpolator(decelerate).withEndAction { splash.remove() }.start()
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 90; duration = 360; interpolator = decelerate
            addUpdateListener { reveal.value = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { reveal.value = 1f } })
            start()
        }
    }
}
