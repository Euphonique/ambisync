package app.ambisync.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import app.ambisync.data.AppPrefs
import app.ambisync.ui.home.HomeScreen
import app.ambisync.ui.setup.SetupWizard
import app.ambisync.ui.status.StatusScreen
import app.ambisync.ui.sources.SourcesScreen
import app.ambisync.ui.behavior.BehaviorScreen
import app.ambisync.ui.theme.AmbiSyncTheme

private enum class Screen { Setup, Home, Status, Sources, Behavior }

/** Root composable. Navigation is a simple state switch until more screens exist. */
@Composable
fun AmbiSyncApp() {
    val context = LocalContext.current
    val prefs = remember { AppPrefs(context) }
    var screen by rememberSaveable { mutableStateOf(if (prefs.setupDone) Screen.Home else Screen.Setup) }

    BackHandler(enabled = screen != Screen.Home && (screen != Screen.Setup || prefs.setupDone)) {
        screen = Screen.Home
    }

    AmbiSyncTheme {
        when (screen) {
            Screen.Setup -> SetupWizard(onFinished = {
                prefs.setupDone = true
                screen = Screen.Home
            })
            Screen.Home -> HomeScreen(
                onRunSetup = { screen = Screen.Setup },
                onOpenStatus = { screen = Screen.Status },
                onOpenSources = { screen = Screen.Sources },
                onOpenBehavior = { screen = Screen.Behavior },
            )
            Screen.Status -> StatusScreen()
            Screen.Sources -> SourcesScreen()
            Screen.Behavior -> BehaviorScreen()
        }
    }
}
