package club.touchtech.openmemeband.ui.alerts

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun QuickRepliesScreen() { val n = nav; PlaceholderScreen("Quick SMS replies", { n.back() }) }
