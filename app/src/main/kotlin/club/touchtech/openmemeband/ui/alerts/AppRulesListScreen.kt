package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav

/** Searchable list of allowed apps and any with custom rules; tapping one opens its rule editor. */
@Composable
fun AppRulesListScreen(viewModel: FeaturesViewModel = viewModel()) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val rulePackages = remember(s.allowedApps, s.appRules) { (s.allowedApps + s.appRules.keys).toList() }
    val labels = remember(rulePackages, LocalConfiguration.current.locales) { rulePackages.associateWith { context.appLabel(it) } }
    var query by rememberSaveable { mutableStateOf("") }

    val needle = query.trim()
    val shown = rulePackages
        .sortedBy { labels[it].orEmpty().lowercase() }
        .filter { pkg ->
            query.isBlank() || labels[pkg].orEmpty().contains(needle, ignoreCase = true) || pkg.contains(needle, ignoreCase = true)
        }
    val (custom, defaults) = shown.partition { !s.ruleFor(it).isDefault }

    PushedScreen(stringResource(R.string.alerts_app_rules), onBack = { navigator.back() }) {
        if (rulePackages.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Footnote(stringResource(R.string.alerts_rules_list_empty))
                    PillButton(stringResource(R.string.feat_choose_apps), { navigator.push(Route.AppPicker) })
                }
            }
            return@PushedScreen
        }
        if (rulePackages.size > SEARCH_THRESHOLD) {
            item { SearchField(query, { query = it }, stringResource(R.string.alerts_rules_list_search)) }
        }
        if (custom.isEmpty() && defaults.isEmpty()) {
            item { Footnote(stringResource(R.string.alerts_picker_none)) }
        }
        listOf(R.string.alerts_rules_list_custom to custom, R.string.alerts_rules_list_default to defaults).forEach { (title, pkgs) ->
            if (pkgs.isNotEmpty()) {
                item {
                    SectionBlock(stringResource(title)) {
                        pkgs.forEach { pkg ->
                            row {
                                ListRow(
                                    title = labels[pkg] ?: pkg,
                                    subtitle = ruleSummary(s.ruleFor(pkg)),
                                    onClick = { navigator.push(Route.AppRules(pkg)) },
                                    leading = { AppIcon(pkg, 36.dp, CircleShape) },
                                    trailing = { Chevron() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val SEARCH_THRESHOLD = 6
