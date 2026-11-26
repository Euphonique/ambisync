package app.ambisync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.ambisync.data.AppPrefs
import app.ambisync.ui.main.MainScreen
import app.ambisync.ui.main.Section
import app.ambisync.ui.setup.SetupWizard
import app.ambisync.ui.theme.AmbiSyncTheme

/** Root composable: setup wizard on first start, afterwards the main screen with its menu rail. */
@Composable
fun AmbiSyncApp() {
    val context = LocalContext.current
    val prefs = remember { AppPrefs(context) }
    var inSetup by rememberSaveable { mutableStateOf(!prefs.setupDone) }
    var section by rememberSaveable { mutableStateOf(Section.Status) }
    var calibrating by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = inSetup && prefs.setupDone) { inSetup = false }

    AmbiSyncTheme {
        if (calibrating) {
            app.ambisync.ui.calibration.CalibrationScreen(onClose = { calibrating = false })
        } else if (inSetup) {
            SetupWizard(onFinished = {
                prefs.setupDone = true
                inSetup = false
            })
        } else {
            MainScreen(
                section = section,
                onSectionChanged = { section = it },
                onRunSetup = { inSetup = true },
                onCalibrate = { calibrating = true },
            )
        }
    }
}
