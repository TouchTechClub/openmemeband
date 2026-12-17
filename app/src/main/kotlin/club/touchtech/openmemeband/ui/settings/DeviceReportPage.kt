package club.touchtech.openmemeband.ui.settings

import android.content.ClipData
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.DeviceReportExport
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * The device report: a short, privacy-safe Markdown summary of the saved band to copy or share into
 * a GitHub issue. Rebuilt whenever the link connects or drops, so it shows live values when it can.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeviceReportPage() {
    val navigator = nav
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    var report by remember { mutableStateOf<DeviceReportExport.Report?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(connected) {
        runCatching { DeviceReportExport.build(context) }
            .onSuccess {
                report = it
                failed = false
            }
            .onFailure {
                LogBook.w("Device report failed", it)
                failed = true
            }
    }

    PushedScreen(stringResource(R.string.device_report_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.device_report_intro)) }
        item {
            RowGroup {
                row {
                    ListRow(
                        stringResource(R.string.device_report_safe_title),
                        stringResource(R.string.device_report_safe_body),
                        leading = { IconTile(R.drawable.ic_shield_check, container = Omb.colors.mintContainer, content = Omb.colors.onMintContainer) },
                    )
                }
                if (report?.connected == false) {
                    row {
                        ListRow(
                            stringResource(R.string.device_report_offline_title),
                            stringResource(R.string.device_report_offline_body),
                            leading = { IconTile(R.drawable.ic_history, container = Omb.colors.sunContainer, content = Omb.colors.onSunContainer) },
                        )
                    }
                }
            }
        }
        item {
            val text = report?.text
            SettingsCard(stringResource(R.string.device_report_card)) {
                when {
                    text != null -> SelectionContainer {
                        Text(text, style = Omb.text.meta.copy(fontFamily = FontFamily.Monospace), color = Omb.colors.text)
                    }
                    failed -> BodyNote(stringResource(R.string.device_report_failed), error = true)
                    else -> BodyNote(stringResource(R.string.device_report_building))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        stringResource(R.string.device_report_copy),
                        {
                            if (text == null) return@PillButton
                            scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(resources.getString(R.string.device_report_title), text)))
                                // Android 13 and later confirm copies themselves.
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbar.showSnackbar(resources.getString(R.string.device_report_copied))
                            }
                        },
                        enabled = text != null,
                        icon = R.drawable.ic_content_copy,
                    )
                    PillButton(
                        stringResource(R.string.device_report_share),
                        { text?.let { DeviceReportExport.share(context, it) } },
                        style = PillStyle.TONAL,
                        enabled = text != null,
                        icon = R.drawable.ic_ios_share,
                    )
                }
            }
        }
        item {
            Footnote(stringResource(R.string.device_report_paste_hint))
        }
        item {
            PillButton(
                stringResource(R.string.device_report_open_issue),
                {
                    context.openSafely(Intent(Intent.ACTION_VIEW, DeviceReportExport.ISSUE_URL.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                style = PillStyle.TEXT,
                icon = R.drawable.ic_open_in_new,
            )
        }
    }
}
