package club.touchtech.openmemeband.ui.trends

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun SleepScreen() { val n = nav; PlaceholderScreen("Sleep", { n.back() }) }
