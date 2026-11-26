package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

/** Setup: choose the band and add its key. [asRoot]: shown instead of the tabs (first run). */
@Composable
fun SetupFlowScreen(asRoot: Boolean) { val n = nav; PlaceholderScreen("Setup", if (asRoot) null else ({ n.back() })) }
