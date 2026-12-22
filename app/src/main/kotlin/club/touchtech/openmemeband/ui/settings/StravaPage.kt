package club.touchtech.openmemeband.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.StravaSync
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Strava at a glance for the Settings list: connected, set up but signed out, or not set up. */
@Composable
internal fun StravaHubRow(health: HealthViewModel) {
    val navigator = nav
    val s by health.strava.collectAsStateWithLifecycle()
    val sub = when {
        s.busy -> stringResource(R.string.strava_status_busy)
        s.connected && s.autoUpload -> stringResource(R.string.strava_status_auto, lastExportLine(s.lastMillis))
        s.connected -> stringResource(R.string.strava_status_manual)
        s.hasApp -> stringResource(R.string.strava_status_signed_out)
        else -> stringResource(R.string.strava_status_setup)
    }
    SettingsNavRow(
        stringResource(R.string.strava_title),
        sub,
        icon = R.drawable.ic_cloud,
        iconContainer = if (s.connected) Omb.colors.sunContainer else Omb.colors.surface,
        iconContent = if (s.connected) Omb.colors.onSunContainer else Omb.colors.textSecondary,
    ) { navigator.push(Route.SettingsSub(SettingsPage.STRAVA)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StravaPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val s by health.strava.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }

    PushedScreen(stringResource(R.string.strava_title), onBack = { navigator.back() }) {
        when {
            !s.hasApp || editing -> {
                item {
                    StravaAppForm(
                        initialId = s.clientId.orEmpty(),
                        canCancel = s.hasApp,
                        onOpenStrava = { context.openSafely(Intent(Intent.ACTION_VIEW, Uri.parse(StravaSync.API_SETTINGS_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                        onSave = { id, secret ->
                            health.saveStravaApp(id, secret)
                            editing = false
                        },
                        onCancel = { editing = false },
                    )
                }
                item { Footnote(stringResource(R.string.strava_why_own_app)) }
            }
            !s.connected -> {
                item {
                    SettingsCard(stringResource(R.string.strava_connect_title)) {
                        BodyNote(stringResource(R.string.strava_connect_body, s.clientId.orEmpty()))
                        s.lastResult?.let { BodyNote(it) }
                        if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                        PillButton(
                            stringResource(R.string.strava_connect),
                            { health.stravaAuthorizeIntent()?.let(context::openSafely) },
                            Modifier.fillMaxWidth(),
                            large = true,
                            enabled = !s.busy,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.strava_change_app), { editing = true }, style = PillStyle.TEXT)
                            PillButton(stringResource(R.string.strava_forget_app), health::forgetStravaApp, style = PillStyle.TEXT)
                        }
                    }
                }
                item { Footnote(stringResource(R.string.strava_privacy)) }
            }
            else -> {
                settingsSection(R.string.strava_section_account) {
                    row {
                        SettingsNavRow(
                            s.athlete?.let { stringResource(R.string.strava_connected_as, it) } ?: stringResource(R.string.strava_connected),
                            pluralStringResource(R.plurals.strava_sent_count, s.uploaded.size, s.uploaded.size),
                            icon = R.drawable.ic_open_in_new,
                            iconContainer = Omb.colors.sunContainer,
                            iconContent = Omb.colors.onSunContainer,
                        ) { context.openSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.strava.com/dashboard")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    row {
                        SettingsSwitchRow(
                            stringResource(R.string.strava_auto),
                            stringResource(R.string.strava_auto_sub),
                            checked = s.autoUpload,
                            icon = R.drawable.ic_sync,
                            iconContainer = Omb.colors.mintContainer,
                            iconContent = Omb.colors.onMintContainer,
                        ) { health.setStravaAutoUpload(it) }
                    }
                }
                item {
                    SettingsCard(null) {
                        Text(lastExportLine(s.lastMillis), style = Omb.text.rowTitle, color = Omb.colors.text)
                        s.lastResult?.let { BodyNote(it) }
                        if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                        BodyNote(stringResource(R.string.strava_older_note))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.strava_disconnect), health::disconnectStrava, style = PillStyle.TONAL, enabled = !s.busy)
                            PillButton(stringResource(R.string.strava_change_app), { editing = true }, style = PillStyle.TEXT, enabled = !s.busy)
                        }
                    }
                }
                item { Footnote(stringResource(R.string.strava_privacy)) }
            }
        }
    }
}

/** The two values from the user's Strava API app. The secret is never kept in saved UI state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StravaAppForm(
    initialId: String,
    canCancel: Boolean,
    onOpenStrava: () -> Unit,
    onSave: (String, String) -> Unit,
    onCancel: () -> Unit,
) {
    var clientId by rememberSaveable { mutableStateOf(initialId) }
    val secret = remember { TextFieldState() }
    SettingsCard(stringResource(R.string.strava_setup_title)) {
        BodyNote(stringResource(R.string.strava_setup_step1, StravaSync.CALLBACK_DOMAIN))
        PillButton(stringResource(R.string.strava_open_api_settings), onOpenStrava, style = PillStyle.TONAL, icon = R.drawable.ic_open_in_new)
        BodyNote(stringResource(R.string.strava_setup_step2))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = clientId,
                onValueChange = { clientId = it.filter(Char::isDigit).take(12) },
                label = { Text(stringResource(R.string.strava_client_id)) },
                singleLine = true,
                shape = OmbShapes.small,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedSecureTextField(
                state = secret,
                label = { Text(stringResource(R.string.strava_client_secret)) },
                textObfuscationMode = TextObfuscationMode.RevealLastTyped,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                shape = OmbShapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(R.string.strava_save_app),
                {
                    val value = secret.text.toString()
                    secret.clearText()
                    onSave(clientId, value)
                },
                enabled = clientId.isNotBlank() && secret.text.isNotBlank(),
            )
            if (canCancel) {
                PillButton(stringResource(R.string.cancel), { secret.clearText(); onCancel() }, style = PillStyle.TEXT)
            }
        }
    }
}
