package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun DisplayLockScreen() { val n = nav; PlaceholderScreen("Display & lock", { n.back() }) }
