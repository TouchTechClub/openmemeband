package club.touchtech.openmemeband.ui.trends

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.InfoSection
import club.touchtech.openmemeband.ui.components.OmbInfoDialog

/** The extra metrics that carry a plain-language "what it is / how to look at it" info dialog. */
enum class MetricInfo(
    @DrawableRes val icon: Int,
    @StringRes val title: Int,
    @StringRes val whatItIs: Int,
    @StringRes val howToRead: Int,
) {
    HRV(R.drawable.ic_monitor_heart, R.string.trends_hrv_title, R.string.info_hrv_what, R.string.info_hrv_how),
    FITNESS_STATE(R.drawable.ic_sprint, R.string.trends_fitness_state_title, R.string.info_fitness_state_what, R.string.info_fitness_state_how),
    BAND_HRV(R.drawable.ic_monitor_heart, R.string.sleep_band_hrv, R.string.info_band_hrv_what, R.string.info_band_hrv_how),
    FORM(R.drawable.ic_nav_trends, R.string.trends_form_title, R.string.info_form_what, R.string.info_form_how),
    READINESS(R.drawable.ic_self_improvement, R.string.readiness_title, R.string.info_readiness_what, R.string.info_readiness_how),
    LOAD(R.drawable.ic_fitness_center, R.string.trends_load_info_title, R.string.info_load_what, R.string.info_load_how),
    VITALITY(R.drawable.ic_bolt, R.string.trends_vitality_info_title, R.string.info_vitality_what, R.string.info_vitality_how),
    RECOVERY(R.drawable.ic_battery_charging, R.string.trends_recovery, R.string.info_recovery_what, R.string.info_recovery_how),
    VO2(R.drawable.ic_monitor_heart, R.string.trends_vo2, R.string.info_vo2_what, R.string.info_vo2_how),
    SLEEP_REGULARITY(R.drawable.ic_schedule, R.string.sleep_regularity_info_title, R.string.info_sleep_regularity_what, R.string.info_sleep_regularity_how),
}

@Composable
fun MetricInfoDialog(info: MetricInfo, onDismiss: () -> Unit) {
    OmbInfoDialog(
        icon = info.icon,
        title = stringResource(info.title),
        sections = listOf(
            InfoSection(stringResource(R.string.info_heading_what), stringResource(info.whatItIs)),
            InfoSection(stringResource(R.string.info_heading_how), stringResource(info.howToRead)),
        ),
        onDismiss = onDismiss,
    )
}
