package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import android.content.Intent
import android.provider.ContactsContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav

/** The phone's starred contacts as the band's favourites. Shows counts only, never names. */
@Composable
fun FavouriteContactsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    var permTick by remember { mutableIntStateOf(0) }
    val granted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CONTACTS) }
    val on = s.favouritesOn && granted
    val starred by produceState<Int?>(null, resume, permTick, on) { value = if (on) viewModel.starredCount() else null }
    PermissionSheets(perms) { _, ok ->
        permTick++
        if (ok) viewModel.update { it.copy(favouritesOn = true) }
    }

    PushedScreen(stringResource(R.string.alerts_favourites), onBack = { navigator.back() }) {
        item {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.alerts_fav_switch), stringResource(R.string.alerts_fav_switch_sub), checked = on) { want ->
                        if (want && !granted) perms.ask(Perm.CONTACTS) else viewModel.update { it.copy(favouritesOn = want) }
                    }
                }
                val n = starred
                if (on && n != null) {
                    row {
                        ListRow(
                            title = if (n == 0) stringResource(R.string.alerts_favourites_none) else pluralStringResource(R.plurals.alerts_favourites_sent, n, n),
                        )
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.alerts_fav_star_hint)) }
        item {
            PillButton(
                stringResource(R.string.alerts_fav_open_contacts),
                onClick = { context.openSafely(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)) },
                style = PillStyle.OUTLINED,
            )
        }
        item { Footnote(stringResource(R.string.alerts_fav_off_note)) }
    }
}
