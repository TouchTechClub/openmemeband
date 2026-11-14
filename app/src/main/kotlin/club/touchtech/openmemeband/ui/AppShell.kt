package club.touchtech.openmemeband.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.features.AlertsTab
import club.touchtech.openmemeband.ui.features.HealthTab
import club.touchtech.openmemeband.ui.features.WeatherMusicTab
import club.touchtech.openmemeband.ui.features.bandExtras
import club.touchtech.openmemeband.ui.setup.BandTab
import club.touchtech.openmemeband.ui.setup.SetupTab
import club.touchtech.openmemeband.ui.setup.ShareLogsButton

private enum class Tab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    BAND(R.string.tab_band, R.drawable.ic_tab_band),
    ALERTS(R.string.tab_alerts, R.drawable.ic_tab_alerts),
    HEALTH(R.string.tab_health, R.drawable.ic_tab_health),
    WEATHER(R.string.tab_weather, R.drawable.ic_tab_weather),
    SETUP(R.string.tab_setup, R.drawable.ic_tab_setup),
}

/** Five tabs; "Share logs" sits in the top bar of every one so a test report is always two taps away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(startOnSetup: Boolean) {
    var selected by rememberSaveable { mutableIntStateOf(if (startOnSetup) Tab.SETUP.ordinal else Tab.BAND.ordinal) }
    val tab = Tab.entries[selected]
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (tab == Tab.BAND) R.string.app_name else tab.label)) },
                actions = { ShareLogsButton() },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == tab,
                        onClick = { selected = t.ordinal },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(stringResource(t.label)) },
                    )
                }
            }
        },
    ) { padding ->
        when (tab) {
            Tab.BAND -> BandTab(padding) { state -> bandExtras(state) }
            Tab.ALERTS -> AlertsTab(padding)
            Tab.HEALTH -> HealthTab(padding)
            Tab.WEATHER -> WeatherMusicTab(padding)
            Tab.SETUP -> SetupTab(padding)
        }
    }
}
