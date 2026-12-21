package de.musicparty

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val PlaybackDevice.icon get() = when (kind) {
    DeviceKind.Phone -> Mark.Phone
    DeviceKind.Computer -> Mark.Computer
    DeviceKind.Speaker -> Mark.Speaker
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceSwitcher(provider: MusicProvider) {
    if (provider !is PlaybackDevices) return
    val current by provider.output.collectAsState()
    var open by remember(provider) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tile()
        .clickable(role = Role.Button, onClickLabel = "Change playback device") { open = true }
        .heightIn(min = 52.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(current.icon, Accent)
        Text(current.name, Modifier.weight(1f), fontWeight = Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Glyph(Mark.Up, Accent)
    }
    if (!open) return

    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<PlaybackDevice>?>(null) }
    var error by remember { mutableStateOf("") }
    var switching by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        error = ""
        devices = attempt({ error = it }) { provider.availableDevices() }
    }
    ModalBottomSheet(onDismissRequest = { open = false }, containerColor = Color(0xFF191C30),
        contentColor = Ink, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Playback device", Modifier.weight(1f), fontSize = 23.sp, fontWeight = Bold)
                IconButton(onClick = { open = false }, modifier = Modifier.semantics { contentDescription = "Close" }) {
                    Glyph(Mark.Close)
                }
            }
            Row(Modifier.fillMaxWidth().clip(Corners).background(Accent.copy(alpha = .09f))
                .border(1.dp, Accent.copy(alpha = .35f), Corners).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(current.icon, Accent, 25.dp)
                Column(Modifier.weight(1f)) {
                    Text(current.name, color = Accent, fontWeight = Bold)
                    Text("Current device", color = Accent, fontSize = 14.sp)
                }
                Glyph(Mark.Check, Accent)
            }
            Label("Available devices", Mist)
            val choices = devices?.filter { it.id != current.id }
            if (switching || choices == null && error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error, color = Accent)
            if (choices?.isEmpty() == true) Text("No other devices found.", color = Mist)
            choices.orEmpty().forEach { device ->
                Row(Modifier.fillMaxWidth().clip(Corners).clickable(enabled = !switching, role = Role.Button) {
                    switching = true
                    error = ""
                    scope.launch {
                        attempt({ error = it }) { provider.switchTo(device) }?.let { open = false }
                        switching = false
                    }
                }.heightIn(min = 56.dp).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(device.icon, Ink, 25.dp)
                    Text(device.name, fontWeight = Bold)
                }
            }
            if (!switching && (devices != null || error.isNotEmpty())) {
                Action("Refresh devices", plain = true) { devices = null; refresh++ }
            }
        }
    }
}
