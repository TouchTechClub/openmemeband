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
import club.touchtech.openmemeband.protocol.features.NightModeSettings
import club.touchtech.openmemeband.ui.alerts.TimeField
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Night mode (dims the screen): Off / Scheduled, and the window when scheduled. "Sunset to
 * sunrise" is offered only when the band is already set to it: that mode needs the phone's
 * location, which this app doesn't send. Each change is written at once through [onSave].
 */
@Composable
internal fun NightModeCard(night: NightModeSettings, onSave: (NightModeSettings) -> Unit) {
    val c = Omb.colors
    var picking by remember { mutableStateOf<Boolean?>(null) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(stringResource(R.string.bandsettings_night_title), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.onPrimaryContainer)
            Text(stringResource(R.string.bandsettings_night_sub), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        val options = buildList {
            add(NightModeSettings.OFF to R.string.bandsettings_night_off)
            if (night.mode == NightModeSettings.SUNSET) add(NightModeSettings.SUNSET to R.string.bandsettings_night_sunset)
            add(NightModeSettings.SCHEDULED to R.string.bandsettings_night_scheduled)
        }
        Row(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(c.surface).padding(4.dp)) {
            options.forEach { (mode, label) ->
                val on = mode == night.mode
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (on) c.primary else c.surface)
                        .clickable(role = Role.RadioButton) { if (!on) onSave(night.copy(mode = mode)) },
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
        when (night.mode) {
            NightModeSettings.SCHEDULED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField(stringResource(R.string.set_from), clockText(night.start.hour * 60 + night.start.minute), Modifier.weight(1f)) { picking = true }
                TimeField(stringResource(R.string.set_until), clockText(night.end.hour * 60 + night.end.minute), Modifier.weight(1f)) { picking = false }
            }
            NightModeSettings.SUNSET -> Text(stringResource(R.string.bandsettings_night_sunset_note), style = Omb.text.rowSub, color = c.onPrimaryContainer)
            NightModeSettings.OFF -> Unit
            else -> Text(stringResource(R.string.bandsettings_night_unknown, night.mode), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }

    val start = picking ?: return
    val t = if (start) night.start else night.end
    TimePickerDialog(
        minute = t.hour * 60 + t.minute,
        onPick = { m ->
            picking = null
            val picked = DayTime(m / 60, m % 60)
            if (picked != t) onSave(if (start) night.copy(start = picked) else night.copy(end = picked))
        },
        onDismiss = { picking = null },
    )
}
