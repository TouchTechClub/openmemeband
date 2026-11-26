package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun SettingsSubScreen(page: SettingsPage) { val n = nav; PlaceholderScreen(page.name, { n.back() }) }
