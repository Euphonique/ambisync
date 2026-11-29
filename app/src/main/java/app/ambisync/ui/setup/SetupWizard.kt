package app.ambisync.ui.setup

import app.ambisync.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.ui.sources.SourcesList

/**
 * Steps of the first-run setup. Content is placeholder text for now; each step gets its
 * real implementation in the phase that builds the underlying component.
 */
private enum class SetupStep(val title: String, val description: String, val optional: Boolean = false) {
    Welcome(
        tr("Willkommen", "Welcome"),
        tr("AmbiSync lässt deine Philips-Hue-Lampen die Farben vom Fernsehbild übernehmen – ", "AmbiSync lets your Philips Hue lights take on the colours of the TV picture – ") +
            tr("für TV-Apps wie Plex oder YouTube und für HDMI-Geräte.", "for TV apps like Plex or YouTube and for HDMI devices."),
    ),
    Adb(
        tr("Debugging freigeben", "Allow debugging"),
        tr("AmbiSync nutzt Netzwerk-Debugging (ADB) des Fernsehers, um das Bild abzugreifen. ", "AmbiSync uses the TV's network debugging (ADB) to capture the picture. ") +
            tr("Nach „Verbinden“ erscheint eine Abfrage – bitte „Immer zulassen“ wählen.", "After “Connect” a prompt appears – please choose “Always allow”."),
    ),
    Bridge(
        tr("Hue Bridge koppeln", "Pair Hue Bridge"),
        tr("AmbiSync sucht die Bridge im Netzwerk. Wähle „Kopplung starten“ und drücke dann ", "AmbiSync searches the network for your bridge. Choose “Start pairing” and then press ") +
            tr("innerhalb von 30 Sekunden die runde Link-Taste oben auf der Bridge.", "the round link button on top of the bridge within 30 seconds."),
    ),
    Area(
        tr("Entertainment-Bereich wählen", "Choose entertainment area"),
        tr("Wähle den Entertainment-Bereich, den AmbiSync steuern soll. Die Lampen und ihre Positionen ", "Choose the entertainment area AmbiSync should control. The lights and their positions ") +
            tr("kommen aus der Hue-App; die Position bestimmt, welcher Bildrand eine Lampe steuert. ", "come from the Hue app; the position decides which edge of the picture drives a light. ") +
            tr("Deckenlampen laufen automatisch als ruhiges Raumlicht – die Rolle jeder Lampe kannst du später unter „Bereich“ ändern.", "Ceiling lamps automatically run as calm room light – you can change each lamp's role later under “Area”."),
    ),
    SyncBox(
        "Hue Sync Box (optional)",
        tr("Hast du eine Hue Sync Box, übernimmt sie HDMI-Quellen. AmbiSync schaltet automatisch zwischen ", "If you have a Hue Sync Box, it handles HDMI sources. AmbiSync switches automatically between ") +
            tr("Box und eigener Aufnahme um. Ohne Sync Box synct AmbiSync HDMI selbst.", "the box and its own capture. Without a Sync Box, AmbiSync syncs HDMI itself."),
        optional = true,
    ),
    Sources(
        tr("Quellen", "Sources"),
        tr("Lege fest, wie HDMI-Eingänge, Startbildschirm und TV-Programm synchronisiert werden. Alle Apps stehen auf „Standard“ – das kannst du später unter „Quellen“ ändern.", "Choose how HDMI inputs, the home screen and live TV are synced. All apps use “Standard” – you can change that later under “Sources”."),
    ),
    Remote(
        tr("Fernbedienung", "Remote control"),
        tr(
            "Optional: eine Taste schaltet AmbiSync an und aus, eine andere öffnet das Schnellmenü – auch während Filmen. Gut geeignet sind die Farbtasten.",
            "Optional: one key switches AmbiSync on and off, another opens the quick menu – also during films. The colour keys work well.",
        ),
        optional = true,
    ),
    Done(
        tr("Fertig", "Done"),
        tr("Alles eingerichtet. Du kannst die Einstellungen jederzeit wieder ändern.", "All set. You can change the settings at any time."),
    ),
}

@Composable
fun SetupWizard(onFinished: () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = SetupStep.entries
    val step = steps[index]
    val isLast = index == steps.lastIndex

    Row(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 58.dp, vertical = 40.dp),
    ) {
        StepRail(steps, index, Modifier.width(260.dp).fillMaxHeight())
        Spacer(Modifier.width(48.dp))
        StepContent(
            step = step,
            isFirst = index == 0,
            isLast = isLast,
            onBack = { index-- },
            onNext = { if (isLast) onFinished() else index++ },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun StepRail(steps: List<SetupStep>, current: Int, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(
            tr("Einrichtung", "Setup"),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { i, s ->
            val color = when {
                i == current -> MaterialTheme.colorScheme.primary
                i < current -> MaterialTheme.colorScheme.onBackground
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Spacer(Modifier.width(14.dp))
                Text(s.title, style = MaterialTheme.typography.bodyLarge, color = color)
            }
        }
    }
}

@Composable
private fun StepContent(
    step: SetupStep,
    isFirst: Boolean,
    isLast: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nextFocus = remember { FocusRequester() }
    // Steps with their own action (e.g. "Verbinden") gate the "Weiter" button.
    var canProceed by remember(step) { mutableStateOf(step !in setOf(SetupStep.Adb, SetupStep.Bridge, SetupStep.Area)) }
    var nextHasFocus by remember { mutableStateOf(false) }
    /** Bumped when a step finished its own action (e.g. Sync Box paired): focus "Weiter" again. */
    var focusNext by remember { mutableStateOf(0) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(step, canProceed, focusNext) {
        // Retry until the button really has the focus: when the wizard is opened from the main
        // screen, the old screen is torn down after the first request and takes the focus with it.
        if (!canProceed) return@LaunchedEffect
        // Let the key release of the button that opened the wizard pass first; otherwise the new
        // button gets the focus without its focus highlight.
        kotlinx.coroutines.delay(250)
        // Reset the focus completely, then focus the button again, so it receives a fresh focus
        // event and shows its highlight.
        focusManager.clearFocus(force = true)
        nextHasFocus = false
        repeat(20) {
            withFrameNanos { }
            if (nextHasFocus) return@LaunchedEffect
            runCatching { nextFocus.requestFocus() }
            kotlinx.coroutines.delay(50)
        }
    }

    Column(modifier, verticalArrangement = Arrangement.Center) {
        if (step == SetupStep.Welcome) {
            // The TV banner (logo with frame and lettering) as welcome image.
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(app.ambisync.R.drawable.banner),
                contentDescription = "AmbiSync",
                modifier = Modifier
                    .size(width = 288.dp, height = 162.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.height(16.dp))
        }
        Text(
            step.title,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            step.description,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(640.dp),
        )
        // Step-specific content only gets the space that is left: the buttons below always keep
        // their full size, long lists (areas, sources) scroll instead of squeezing them.
        Column(Modifier.weight(1f, fill = false)) {
            if (step == SetupStep.Adb) {
                Spacer(Modifier.height(24.dp))
                AdbStep(onConnected = { canProceed = true })
            }
            if (step == SetupStep.Bridge) {
                Spacer(Modifier.height(24.dp))
                BridgeStep(onPairedChanged = { canProceed = it }, inWizard = true)
            }
            if (step == SetupStep.Area) {
                Spacer(Modifier.height(20.dp))
                AreaStep(onSelectionChanged = { canProceed = it }, listModifier = Modifier)
            }
            if (step == SetupStep.SyncBox) {
                Spacer(Modifier.height(24.dp))
                SyncBoxStep(onPaired = { focusNext++ })
            }
            if (step == SetupStep.Remote) {
                Spacer(Modifier.height(20.dp))
                RemoteStep()
            }
            if (step == SetupStep.Sources) {
                Spacer(Modifier.height(20.dp))
                SourcesList(Modifier.width(640.dp), showApps = false)
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!isFirst) {
                OutlinedButton(onClick = onBack) { Text(tr("Zurück", "Back")) }
            }
            if (step.optional) {
                OutlinedButton(onClick = onNext) { Text(tr("Überspringen", "Skip")) }
            }
            Button(
                onClick = onNext,
                enabled = canProceed,
                modifier = Modifier
                    .focusRequester(nextFocus)
                    .onFocusChanged { nextHasFocus = it.isFocused },
            ) {
                Text(if (isLast) tr("Los geht's", "Let's go") else tr("Weiter", "Next"))
            }
        }
    }
}
