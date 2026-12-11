package club.touchtech.openmemeband.ui.lists

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.ui.alerts.Chevron
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Just what the entry rows on the Band tab and Alerts screen need for their subtitles. */
class ListsEntryViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    val cycle = hub.cycle.data
    val sos = hub.sos.state

    /** Emergency SOS shows only once the band has answered its read, now or in an earlier session. */
    val sosVisible = hub.sos.visible
}

/** The Band tab's "Cycle tracking" row. */
@Composable
fun CycleBandRow(vm: ListsEntryViewModel = viewModel()) {
    val navigator = nav
    val data by vm.cycle.collectAsStateWithLifecycle()
    val sub = stringResource(if (data.enabled) R.string.cycle_row_on else R.string.cycle_row_off)
    NavRow(stringResource(R.string.cycle_title), sub, R.drawable.ic_water_drop, Omb.colors.roseContainer, Omb.colors.onRoseContainer) { navigator.push(Route.Cycle) }
}

/** The Alerts & calls screen's "Emergency SOS" row (styled like its Favourite contacts row). */
@Composable
fun SosAlertsRow(vm: ListsEntryViewModel = viewModel()) {
    val navigator = nav
    val read by vm.sos.collectAsStateWithLifecycle()
    val setup = read?.setup
    val sub = when {
        setup == null -> stringResource(R.string.sos_row_sub)
        !setup.sosOn -> stringResource(R.string.sos_value_off)
        else -> "${stringResource(R.string.sos_value_on)} · ${stringResource(R.string.sos_capacity, setup.contacts.size, EmergencySos.MAX_CONTACTS)}"
    }
    ListRow(
        title = stringResource(R.string.sos_title),
        subtitle = sub,
        onClick = { navigator.push(Route.SosContacts) },
        leading = { IconTile(R.drawable.ic_shield, Omb.colors.roseContainer, Omb.colors.onRoseContainer) },
        trailing = { Chevron() },
    )
}
