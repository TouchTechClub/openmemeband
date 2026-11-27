package club.touchtech.openmemeband.ui.lists

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.EmergencySetup
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.granted
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.band.BandType
import club.touchtech.openmemeband.ui.band.CapacityChip
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.ListPhase
import club.touchtech.openmemeband.ui.band.ListStateCard
import club.touchtech.openmemeband.ui.band.rememberConnectAction
import club.touchtech.openmemeband.ui.band.rememberListPhase
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Emergency SOS: the band's switch and up to three contacts it calls when the button is pressed
 * three times. Read from the band first; a change rewrites only the switch and the contacts.
 */
@Composable
fun SosContactsScreen(vm: SosViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val read by vm.state.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, read != null)
    val connect = rememberConnectAction(setup)
    val perms = rememberPermissionFlow()
    var typing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<BandContact?>(null) }
    CollectBandMessages(vm.messages)
    LaunchedEffect(Unit) { vm.refresh() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) vm.addPicked(uri)
    }
    val pick = { picker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
    PermissionSheets(perms) { _, ok -> if (ok) pick() }

    val s = read?.setup
    PushedScreen(
        title = stringResource(R.string.sos_title),
        onBack = { navigator.back() },
        actions = {
            if (s != null) CapacityChip(stringResource(R.string.sos_capacity, s.contacts.size, EmergencySos.MAX_CONTACTS))
        },
    ) {
        when {
            phase != ListPhase.READY || read == null -> item {
                ListStateCard(stringResource(R.string.sos_title), phase, onConnect = connect) {
                    vm.refresh()
                    retry()
                }
            }
            s == null -> item {
                BandCard(stringResource(R.string.sos_title)) {
                    BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.sos_not_offered), stringResource(R.string.sos_not_offered_sub), null) {}
                }
            }
            else -> {
                item {
                    RowGroup {
                        row {
                            SwitchListRow(
                                stringResource(R.string.sos_switch),
                                stringResource(R.string.sos_switch_sub),
                                checked = s.sosOn,
                                icon = R.drawable.ic_shield,
                            ) { on ->
                                if (on && s.contacts.isEmpty() && !s.callEmergencyServices) vm.needContact() else vm.setOn(on)
                            }
                        }
                    }
                }
                item { SectionTitle(stringResource(R.string.sos_contacts)) }
                item {
                    if (s.contacts.isEmpty()) {
                        Footnote(stringResource(R.string.sos_no_contacts))
                    } else {
                        RowGroup {
                            s.contacts.forEachIndexed { i, contact ->
                                row {
                                    ListRow(
                                        title = contact.name.ifBlank { contact.number },
                                        subtitle = if (i == 0) stringResource(R.string.sos_first, contact.number) else contact.number,
                                        leading = { IconTile(R.drawable.ic_phone) },
                                        trailing = { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.sos_remove)) { removing = contact } },
                                    )
                                }
                            }
                        }
                    }
                }
                if (s.contacts.size < EmergencySos.MAX_CONTACTS) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(
                                stringResource(R.string.sos_pick),
                                onClick = { if (context.granted(Manifest.permission.READ_CONTACTS)) pick() else perms.ask(Perm.CONTACTS) },
                                icon = R.drawable.ic_contacts,
                            )
                            PillButton(stringResource(R.string.sos_type), onClick = { typing = true }, style = PillStyle.OUTLINED, icon = R.drawable.ic_add)
                        }
                    }
                }
                item { Footnote(stringResource(R.string.sos_order_note)) }
                bandOnlyRows(s)
            }
        }
    }

    if (typing) {
        TypeContactSheet(onAdd = {
            typing = false
            vm.add(it)
        }, onDismiss = { typing = false })
    }
    removing?.let { contact ->
        ConfirmDialog(
            question = stringResource(R.string.sos_remove_q, contact.name.ifBlank { contact.number }),
            confirm = stringResource(R.string.sos_remove),
            onConfirm = {
                removing = null
                vm.remove(contact)
            },
            onDismiss = { removing = null },
        )
    }
}

/** What else the band reports about SOS, shown but not changed here. */
private fun androidx.compose.foundation.lazy.LazyListScope.bandOnlyRows(s: EmergencySetup) {
    val fall = s.fallDetection
    val sms = s.textWithLocation
    if (fall == 0 && sms == 0 && !s.callEmergencyServices) return
    item { SectionTitle(stringResource(R.string.sos_on_band)) }
    item {
        RowGroup {
            if (fall != 0) row { ListRow(stringResource(R.string.sos_fall), stringResource(if (fall == 1) R.string.sos_value_on else R.string.sos_value_off)) }
            if (sms != 0) {
                row {
                    ListRow(
                        stringResource(R.string.sos_text_location),
                        stringResource(if (sms == 1) R.string.sos_text_location_on else R.string.sos_value_off),
                    )
                }
            }
            if (s.callEmergencyServices) row { ListRow(stringResource(R.string.sos_services), stringResource(R.string.sos_value_on)) }
        }
    }
    item { Footnote(stringResource(R.string.sos_on_band_note)) }
}

@Composable
private fun TypeContactSheet(onAdd: (BandContact) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    val clean = EmergencySos.cleanNumber(number)
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.sos_type_title), style = BandType.sheetTitle, color = Omb.colors.text)
        FilledField(stringResource(R.string.sos_name), name, { name = it.take(NAME_MAX) }, capitalization = KeyboardCapitalization.Words)
        FilledField(stringResource(R.string.sos_number), number, { number = it.take(NUMBER_MAX) }, keyboardType = KeyboardType.Phone, capitalization = KeyboardCapitalization.None)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDismiss, large = true, style = PillStyle.TEXT)
            PillButton(stringResource(R.string.sos_add), { onAdd(BandContact(name.trim(), clean)) }, large = true, enabled = clean.count { it.isDigit() } >= 3)
        }
    }
}

private const val NAME_MAX = 40
private const val NUMBER_MAX = 24
