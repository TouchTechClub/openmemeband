package club.touchtech.openmemeband

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import club.touchtech.openmemeband.ui.AppShell
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // First run (no band or key yet) opens on Setup; afterwards on Band.
        // A small local read, done once before the first frame so the wrong tab never flashes.
        val needsSetup = runCatching {
            runBlocking { bandManager.settings.settings.first().let { it.band == null || it.authKey == null } }
        }.getOrDefault(true)
        setContent {
            OpenMemeBandTheme {
                AppShell(startOnSetup = needsSetup)
            }
        }
    }
}
