package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** [clock] with its AM/PM marker smaller, on the side the language puts it; the marker sits [markerLift] above the bottom. */
@Composable
internal fun ClockFigure(clock: ClockText, style: TextStyle, markerStyle: TextStyle, color: Color, markerLift: Dp, markerColor: Color = color) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val marker = @Composable {
            if (clock.amPm != null) {
                Text(clock.amPm, style = markerStyle, color = markerColor, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = markerLift))
            }
        }
        if (clock.markerFirst) marker()
        Text(clock.time, style = style, color = color, maxLines = 1, softWrap = false)
        if (!clock.markerFirst) marker()
    }
}
