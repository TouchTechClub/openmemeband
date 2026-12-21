package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.nav.SettingsPage

/** One Settings sub-page, pushed over Settings. */
@Composable
fun SettingsSubScreen(page: SettingsPage) {
    when (page) {
        SettingsPage.HEALTH_TRACKING -> HealthTrackingPage()
        SettingsPage.CONNECTION -> ConnectionPage()
        SettingsPage.DATA_BACKUPS -> DataBackupsPage()
        SettingsPage.UPDATES -> UpdatesPage()
        SettingsPage.DEVELOPER -> DeveloperPage()
        SettingsPage.HEART_RATE -> HeartRatePage()
        SettingsPage.SLEEP_TRACKING -> SleepTrackingPage()
        SettingsPage.BLOOD_OXYGEN -> BloodOxygenPage()
        SettingsPage.STRESS -> StressPage()
        SettingsPage.PROFILE -> ProfilePage()
        SettingsPage.HEALTH_CONNECT -> HealthConnectPage()
        SettingsPage.SYNCED_DATA -> SyncedDataPage()
        SettingsPage.IMPORT_MI_FITNESS -> ImportMiFitnessPage()
        SettingsPage.INSPECTOR -> InspectorPage()
        SettingsPage.WORKOUT_PROBE -> WorkoutProbePage()
    }
}
