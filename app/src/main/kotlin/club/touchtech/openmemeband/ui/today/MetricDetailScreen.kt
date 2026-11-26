package club.touchtech.openmemeband.ui.today

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun MetricDetailScreen(metric: Metric) { val n = nav; PlaceholderScreen(metric.name, { n.back() }) }
