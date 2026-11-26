package club.touchtech.openmemeband.ui.alerts

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun AlertsScreen() { val n = nav; PlaceholderScreen("Alerts & calls", { n.back() }) }
