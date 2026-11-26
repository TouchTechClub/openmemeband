package club.touchtech.openmemeband.ui.workouts

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.components.PlaceholderScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.SettingsPage

@Composable
fun WorkoutDetailScreen(start: Long) { val n = nav; PlaceholderScreen("Workout", { n.back() }) }
