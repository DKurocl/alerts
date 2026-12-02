package ua.olex.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.olex.alerts.model.OutlookModel
import ua.olex.alerts.model.outageZone
import ua.olex.family.Surfaces
import ua.olex.family.UiTokens
import java.time.Duration
import java.time.LocalDate

/** A text size that ignores the system font scale, for the labels of a chart that has a fixed height. */
@Composable
internal fun fixedSp(size: Float): androidx.compose.ui.unit.TextUnit = (size / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp

