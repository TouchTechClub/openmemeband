package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.ui.alerts.TimeField
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * A card for a band setting with a few [modes], one of which ([scheduled]) runs between two times.
 * [note] explains the current mode. Each change is written at once: [onMode], or [onTime] with
 * true for the start and false for the end.
 */
@Composable
internal fun TimedModeCard(
    title: String,
    subtitle: String,
    modes: List<Pair<Int, Int>>,
    mode: Int,
    scheduled: Int,
    start: DayTime,
    end: DayTime,
    onMode: (Int) -> Unit,
    onTime: (Boolean, DayTime) -> Unit,
    note: String? = null,
) {
    val c = Omb.colors
    var picking by remember { mutableStateOf<Boolean?>(null) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(title, style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.onPrimaryContainer)
            Text(subtitle, style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        Row(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(c.surface).padding(4.dp)) {
            modes.forEach { (value, label) ->
                val on = value == mode
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (on) c.primary else c.surface)
                        .clickable(role = Role.RadioButton) { if (!on) onMode(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(label),
                        style = if (on) Omb.text.chip else Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = if (on) c.onPrimary else c.onPrimaryContainer,
                    )
                }
            }
        }
        if (mode == scheduled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField(stringResource(R.string.set_from), clockText(start.hour * 60 + start.minute), Modifier.weight(1f)) { picking = true }
                TimeField(stringResource(R.string.set_until), clockText(end.hour * 60 + end.minute), Modifier.weight(1f)) { picking = false }
            }
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.onPrimaryContainer)
    }

    val first = picking ?: return
    val t = if (first) start else end
    TimePickerDialog(
        minute = t.hour * 60 + t.minute,
        onPick = { m ->
            picking = null
            val picked = DayTime(m / 60, m % 60)
            if (picked != t) onTime(first, picked)
        },
        onDismiss = { picking = null },
    )
}
