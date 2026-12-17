package ua.olex.family

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

const val SUMMARY_PASS_MS = 1000

/**
 * A pending summary only. Weather capture at 13.2 to 14.8 s shows one full-width period per second.
 * Both lines share a wavelength. The shorter one begins a third of a period ahead.
 */
@Composable
fun SummaryLines(label: String, modifier: Modifier = Modifier, animate: Boolean = true) {
    val phase = if (animate && !decorationOff) {
        rememberInfiniteTransition(label = "Summary").animateFloat(0f, 1f,
            infiniteRepeatable(tween(SUMMARY_PASS_MS, easing = LinearEasing)), label = "Summary sweep")
    } else null
    val blue = if (LocalFamilyDark.current) Color(0xFF435E84) else Color(0xFFA4C7F3)
    val violet = if (LocalFamilyDark.current) Color(0xFF73669A) else Color(0xFFD2C8FB)
    val colors = listOf(violet, blue, violet)
    Canvas(modifier.fillMaxWidth().height(44.dp).semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }) {
        if (size.width <= 0f) return@Canvas
        val shift = phase?.value ?: 0f
        for (row in 0..1) {
            val x = size.width * (shift - row / 3f)
            drawRoundRect(
                brush = Brush.horizontalGradient(colors, startX = x, endX = x + size.width, tileMode = TileMode.Repeated),
                topLeft = Offset(0f, row * 24.dp.toPx()),
                size = Size(size.width * (if (row == 0) 1f else .6f), 20.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }
}
