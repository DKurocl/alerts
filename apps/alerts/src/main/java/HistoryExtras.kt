package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp

/** A text size that ignores the system font scale, for the labels of a chart that has a fixed height. */
@Composable
internal fun fixedSp(size: Float): androidx.compose.ui.unit.TextUnit = (size / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp
