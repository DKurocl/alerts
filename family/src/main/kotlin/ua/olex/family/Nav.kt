package ua.olex.family

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** One destination: a label and the icon that morphs for it (see [MorphIcons]). */
data class NavItem(val label: String, val icon: MorphIcon) {
    constructor(label: String, iconName: String) : this(label, MorphIcons.of(iconName))
}

/**
 * The bottom bar, as Google Clock draws it on the owner's Pixel (measured frame by frame, 120 Hz; numbers in references/google-motion.md):
 *  - 64 dp of bar plus the gesture inset; a 56 x 32 dp pill 6 dp from the top; 24 dp Material Symbols Outlined icon; an 11 sp label;
 *  - on the tap the ink of both tabs (icon fill, icon and label colour) changes in one frame; no haptic;
 *  - about 28 ms later the new pill shows at the icon's width, fades in over 40 ms and grows sideways to 56 dp by about 170 ms;
 *    the old pill fades in about 40 ms, narrowing only a tenth; pills never slide;
 *  - the platform ripple (with its sparkle) spreads in the full 56 x 32 pill shape, over the pill as it grows; no grey underlay;
 *  - a few icons then make one calm move of their own ([MorphIcons]); interruptible, no jumps when tabs are switched quickly.
 * [floating] draws the same bar as a floating pill instead of a full-width bar.
 */
@Composable
fun FamilyNavBar(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, floating: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val tabs: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEachIndexed { i, item -> NavTab(item, selected == i, { onSelect(i) }, Modifier.weight(1f)) }
        }
    }
    if (floating) Surface(shape = RoundedCornerShape(36.dp), color = cs.surfaceContainerHigh, shadowElevation = 4.dp,
        modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) { tabs() }
    else Surface(color = cs.surfaceContainer) { Column { tabs(); Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) } }
}

@Composable
private fun NavTab(item: NavItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    // No haptic on a tab change: Google's bars give none.
    val clickNow by rememberUpdatedState(onClick)
    val still = LocalPowerSave.current
    val press = remember { MutableInteractionSource() }
    // The pill's width (0 = the icon's own width, 1 = 56 dp) and its opacity, each on its own clock.
    val width = remember { Animatable(if (selected) 1f else 0f) }
    val alpha = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected) {
        if (still) { width.snapTo(if (selected) 1f else 0f); alpha.snapTo(if (selected) 1f else 0f); return@LaunchedEffect }
        if (selected) {
            // Measured frame by frame on Clock (120 Hz): the ink changes at once; about 28 ms later the new pill shows at about the icon's width
            // and full height, fades in over 40 ms while it grows sideways to 56 dp, done at about 170 ms (a least-squares fit gives a spring of
            // stiffness 2200, damping 1.2, from 12 dp, 30 ms late).
            // The effect starts a frame after the ink changes and an animation shows its first step a frame after it starts, so 12 ms here
            // lands the first visible pill at about +26 ms on a 120 Hz screen, as on Clock.
            width.snapTo(0f); alpha.snapTo(0f)
            delay(12)
            launch { alpha.animateTo(1f, tween(40, easing = LinearEasing)) }
            width.animateTo(1f, spring(dampingRatio = 1.2f, stiffness = 2200f))
        } else {
            // The old pill keeps its width for about 20 ms (6 ms here plus the effect's own frame), then fades in about 40 ms, narrowing only a tenth.
            delay(6)
            alpha.animateTo(0f, tween(40, easing = LinearEasing))
            width.snapTo(0f)
        }
    }
    // The ink of the chosen tab changes in the first frame; only the pill and the icon take time.
    val ink = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant
    Column(modifier.fillMaxHeight().semantics { this.selected = selected }
        .clickable(interactionSource = press, indication = null, role = Role.Tab) { clickNow() }.padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Top) {
        // The platform's own ripple (with its sparkle on Android 12 and later), clipped to the full 56 x 32 pill even while the pill is still
        // growing, as on Clock; there is no grey underlay before the choice.
        Box(Modifier.size(width = 56.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).indication(press, if (still) null else ripple(color = cs.onSurface)),
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(width = 56.dp, height = 32.dp)) {
                val a = alpha.value
                if (a > 0.001f) {
                    val open = size.width * (0.22f + 0.78f * width.value.coerceIn(0f, 1.05f))
                    val w = if (selected) open else open * (0.9f + 0.1f * a)
                    // The corners stay round whatever the width: a narrow pill is an upright capsule.
                    drawRoundRect(cs.secondaryContainer.copy(alpha = a), topLeft = Offset((size.width - w) / 2f, 0f), size = Size(w, size.height),
                        cornerRadius = CornerRadius(minOf(w, size.height) / 2f))
                }
            }
            // The icon fills at once; a few then make one calm move of their own (see MorphIcons).
            MorphSymbol(item.icon, selected, size = 24.dp, color = ink)
        }
        // Measured on Clock: the pill 6 dp from the bar's top, the label's baseline 52.3 dp from it.
        Spacer(Modifier.height(2.7.dp))
        // Five destinations fit only with a label that does not grow with the system font past one and a fifth.
        val density = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, minOf(density.fontScale, 1.2f))) {
            Text(item.label, style = navLabel(), color = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

/*
 * The bar's label, fitted to Clock's five labels in the owner's recording (3 px per dp): Google Sans Flex at 11 sp, weight about 450,
 * optical size 11, a hair of tracking (0.17 sp). Material's labelMedium (12 sp, 0.5 sp tracking) drew every label about 13 % wider.
 */
private val navLabelFamily by lazy {
    androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.google_sans_flex, weight = androidx.compose.ui.text.font.FontWeight(450),
        variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(450),
            androidx.compose.ui.text.font.FontVariation.Setting("opsz", 11f), androidx.compose.ui.text.font.FontVariation.Setting("ROND", 0f))))
}

@Composable
private fun navLabel() = MaterialTheme.typography.labelMedium.copy(fontFamily = navLabelFamily, fontWeight = androidx.compose.ui.text.font.FontWeight(450),
    fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp), letterSpacing = androidx.compose.ui.unit.TextUnit(0.17f, androidx.compose.ui.unit.TextUnitType.Sp))
