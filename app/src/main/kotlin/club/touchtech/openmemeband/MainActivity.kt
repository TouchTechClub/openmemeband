package club.touchtech.openmemeband

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.AppShell
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.theme.isAppDark
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // "Add to band QR codes" from another app's share sheet; only once, not again after rotation.
        if (savedInstanceState == null) SharedToApp.take(intent)
        // First run (no band or key yet) opens on Setup; afterwards on Today.
        // A small local read, done once before the first frame so the wrong tab never flashes.
        val needsSetup = runCatching {
            runBlocking { bandManager.settings.settings.first().let { it.band == null || it.authKey == null } }
        }.getOrDefault(true)
        setContent {
            val features: FeaturesViewModel = viewModel()
            val settings by features.settings.collectAsStateWithLifecycle()
            OpenMemeBandTheme(darkTheme = isAppDark(settings.themeMode)) {
                CompositionLocalProvider(LocalUnits provides settings.unitPrefs) {
                    AppShell(startOnSetup = needsSetup)
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        SharedToApp.take(intent)
    }
}
