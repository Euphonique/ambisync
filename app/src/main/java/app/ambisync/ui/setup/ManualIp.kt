package app.ambisync.ui.setup

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.net.SubnetScan
import app.ambisync.tr

/**
 * Last resort when a device is not found automatically: enter its IP address (shown in the Hue
 * app). OK on the field opens the TV keyboard.
 */
@Composable
fun ManualIp(hint: String, button: String = tr("Mit IP verbinden", "Connect by IP"), onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val buttonFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    fun submit() {
        if (SubnetScan.isValidIpv4(text)) { invalid = false; onSubmit(text.trim()) } else invalid = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(190.dp)
                    .border(
                        width = if (focused) 3.dp else 1.dp,
                        color = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (text.isEmpty()) Text("192.168.1.20", color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' }.take(15); invalid = false },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    // "Done" only closes the keyboard and moves on to the button; the address is
                    // checked when the button is pressed (an empty field must never trap the user).
                    keyboardActions = KeyboardActions(onDone = {
                        keyboard?.hide()
                        runCatching { buttonFocus.requestFocus() }
                    }),
                    modifier = Modifier.onFocusChanged { focused = it.isFocused },
                )
            }
            OutlinedButton(onClick = { submit() }, modifier = androidx.compose.ui.Modifier.focusRequester(buttonFocus)) { Text(button, maxLines = 1, softWrap = false) }
        }
        if (invalid) {
            Text(tr("Bitte eine IP-Adresse wie 192.168.1.20 eingeben.", "Please enter an IP address like 192.168.1.20."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
