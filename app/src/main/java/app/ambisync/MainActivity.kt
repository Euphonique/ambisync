package app.ambisync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.ambisync.service.SyncService
import app.ambisync.ui.AmbiSyncApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.refresh()
        setContent { AmbiSyncApp() }
        // Opening the app brings a sync back that should be running (e.g. after it was killed).
        SyncService.startIfEnabled(this)
    }
}
