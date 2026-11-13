package club.touchtech.openmemeband

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import club.touchtech.openmemeband.ui.setup.SetupScreen
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OpenMemeBandTheme {
                SetupScreen()
            }
        }
    }
}
