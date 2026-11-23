package club.touchtech.openmemeband.ui.features

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FacesAppsCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val faces by viewModel.faces.collectAsStateWithLifecycle()
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val job by viewModel.fileJob.collectAsStateWithLifecycle()
    var confirmFace by remember { mutableStateOf<WatchFace?>(null) }
    var confirmApp by remember { mutableStateOf<BandApp?>(null) }
    val working = job is FileJob.Working

    val pickFace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::installFace) }
    val pickApp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::installApp) }

    SectionCard(stringResource(R.string.fa_title)) {
        if (!connected) {
            NoteText(stringResource(R.string.fa_connect_first))
            return@SectionCard
        }
        when (val j = job) {
            is FileJob.Working -> {
                Text(j.step, style = MaterialTheme.typography.bodyMedium)
                val p = j.progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is FileJob.Done -> ResultRow(j.message, error = false, onClear = viewModel::clearFileResult)
            is FileJob.Failed -> ResultRow(j.message, error = true, onClear = viewModel::clearFileResult)
            FileJob.Idle -> Unit
        }

        Text(stringResource(R.string.fa_faces), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        val f = faces
        when {
            f == null -> NoteText(stringResource(R.string.fa_loading))
            f.isEmpty() -> NoteText(stringResource(R.string.fa_none))
            else -> f.forEach { face ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(face.name.ifBlank { face.id }, style = MaterialTheme.typography.bodyLarge)
                        if (face.current) {
                            Text(stringResource(R.string.fa_current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (!face.current) TextButton(onClick = { viewModel.setFace(face) }, enabled = !working) { Text(stringResource(R.string.fa_use)) }
                    if (face.canRemove && !face.current) {
                        TextButton(onClick = { confirmFace = face }, enabled = !working) { Text(stringResource(R.string.alarms_delete)) }
                    }
                }
            }
        }

        Text(stringResource(R.string.fa_apps), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        val a = apps
        when {
            a == null -> NoteText(stringResource(R.string.fa_loading))
            a.isEmpty() -> NoteText(stringResource(R.string.fa_none))
            else -> a.forEach { app ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            app.packageName + (app.versionCode?.let { " · v$it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (app.canRemove) TextButton(onClick = { confirmApp = app }, enabled = !working) { Text(stringResource(R.string.fa_remove)) }
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            FilledTonalButton(onClick = { pickFace.launch(arrayOf("*/*")) }, enabled = !working) { Text(stringResource(R.string.fa_install_face)) }
            FilledTonalButton(onClick = { pickApp.launch(arrayOf("*/*")) }, enabled = !working) { Text(stringResource(R.string.fa_install_app)) }
        }
        NoteText(stringResource(R.string.fa_note))
    }

    confirmFace?.let { face ->
        Confirm(stringResource(R.string.fa_delete_face_q, face.name.ifBlank { face.id }), onYes = { viewModel.deleteFace(face); confirmFace = null }) { confirmFace = null }
    }
    confirmApp?.let { app ->
        Confirm(stringResource(R.string.fa_remove_app_q, app.name), onYes = { viewModel.uninstallApp(app); confirmApp = null }) { confirmApp = null }
    }
}

@Composable
private fun ResultRow(message: String, error: Boolean, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClear) { Text(stringResource(R.string.ok)) }
    }
}

@Composable
private fun Confirm(question: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        text = { Text(question) },
        confirmButton = { TextButton(onClick = onYes) { Text(stringResource(R.string.alarms_delete)) } },
        dismissButton = { TextButton(onClick = onNo) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Talks to the probe band app: open it, message it, and show what comes back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BandAppTestCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val lines by viewModel.probeLines.collectAsStateWithLifecycle()
    val running by viewModel.probeRunning.collectAsStateWithLifecycle()
    SectionCard(stringResource(R.string.probe_title)) {
        if (!connected) {
            NoteText(stringResource(R.string.probe_connect_first))
            return@SectionCard
        }
        if (apps?.none { it.packageName == BandAppLink.PROBE } != false) {
            NoteText(stringResource(R.string.probe_missing))
            return@SectionCard
        }
        if (running) Text(stringResource(R.string.probe_running), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { viewModel.openProbe() }) { Text(stringResource(R.string.probe_open)) }
            FilledTonalButton(onClick = { viewModel.sendProbeTest() }) { Text(stringResource(R.string.probe_send)) }
            TextButton(onClick = { viewModel.endProbe() }) { Text(stringResource(R.string.probe_end)) }
            TextButton(onClick = { viewModel.clearProbe() }) { Text(stringResource(R.string.probe_clear)) }
        }
        if (lines.isEmpty()) NoteText(stringResource(R.string.probe_none))
        lines.forEach { line ->
            Text(
                "${line.time}  ${line.text}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = if (line.fromBand) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        NoteText(stringResource(R.string.probe_note))
    }
}

/** Whether Google Maps directions reach the Navigate band app, and its two switches. */
@Composable
fun NavigationCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val nav by viewModel.navigation.collectAsStateWithLifecycle()
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val installed = apps?.any { it.packageName == MapsNavigation.NAV_APP } == true
    SectionCard(stringResource(R.string.nav_title)) {
        when {
            !installed -> NoteText(stringResource(R.string.nav_missing))
            !s.navOn -> NoteText(stringResource(R.string.nav_off))
            nav.active && connected -> Text(stringResource(R.string.nav_active), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            else -> Text(stringResource(if (s.navAutoOpen) R.string.nav_ready else R.string.nav_ready_manual), style = MaterialTheme.typography.bodyMedium)
        }
        SwitchRow(stringResource(R.string.nav_send), null, checked = s.navOn) { on -> viewModel.update { it.copy(navOn = on) } }
        SwitchRow(stringResource(R.string.nav_auto_open), stringResource(R.string.nav_auto_open_sub), checked = s.navAutoOpen, enabled = s.navOn) { on ->
            viewModel.update { it.copy(navAutoOpen = on) }
        }
        NoteText(stringResource(R.string.nav_note))
    }
}
