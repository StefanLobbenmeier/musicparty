package de.musicparty

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch

@Composable
internal fun Scanner(
    services: PartyServices,
    pending: (String?) -> Unit,
    connected: () -> Boolean,
    activatePlayback: () -> Unit,
    play: (Song) -> Unit,
) {
    var frame by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lastCode by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun lookup(value: String) {
        if (busy) return
        val id = services.scannedId(value)
        if (id == null) {
            message = "Unsupported code. Try a Spotify track link."
            return
        }
        busy = true
        pending(id)
        message = "Finding track…"
        scope.launch {
            val song = attempt({ message = it }) {
                services.resolve(id) ?: error("Track unavailable. Try another code.")
            }
            if (song != null) play(song) else {
                if (connected()) pending(null)
                busy = false
            }
        }
    }
    DisposableEffect(services) {
        val stop = services.camera({ frame = it }, { code ->
            if (!busy && code != lastCode) {
                lastCode = code
                lookup(code)
            }
        }, { message = it })
        onDispose(stop)
    }
    Label("QR scanner")
    Heading("Scan a track")
    Text("Fit the code inside the frame.", color = Mist)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).tile()) {
        bitmap(frame)?.let { Image(it, null, Modifier.fillMaxSize()) }
        Canvas(Modifier.fillMaxSize().padding(40.dp)) {
            repeat(4) {
                rotate(it * 90f) {
                    val r = 18.dp.toPx()
                    val stroke = 4.dp.toPx()
                    drawArc(Ink, 180f, 90f, false, Offset.Zero, Size(2*r,2*r), style = Stroke(stroke))
                    drawLine(Ink, Offset(0f,r), Offset(0f,3*r), stroke)
                    drawLine(Ink, Offset(r,0f), Offset(3*r,0f), stroke)
                }
            }
        }
    }
    if (message.isNotBlank()) Text(message, color = Accent)
    OutlinedTextField(link, { link = it }, label = { Text("Paste a track link") },
        singleLine = true, shape = Corners, modifier = Modifier.fillMaxWidth())
    Action(if (link.isBlank() && lastCode.isNotEmpty()) "Retry" else "Open track",
        !busy && (link.isNotBlank() || lastCode.isNotEmpty())) {
        activatePlayback()
        lookup(link.ifBlank { lastCode })
    }
}

private fun time(ms: Int) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"

@Composable
internal fun ColumnScope.Player(provider: MusicProvider, services: PartyServices, id: String, scanned: Song?, scan: () -> Unit) {
    var song by remember(id) { mutableStateOf(scanned?.takeIf { it.id == id }) }
    var error by remember { mutableStateOf("") }
    val position by provider.position.collectAsState()
    val status by provider.playback.collectAsState()
    DisposableEffect(id) { onDispose { provider.stop() } }
    LaunchedEffect(id) { provider.play(id) }
    LaunchedEffect(id) {
        if (song == null) song = attempt({ error = it }) { services.resolve(id) }
    }
    Label("Now playing  /  Spotify")
    Gap()
    Cover(services, song?.artwork.orEmpty(), Modifier.fillMaxWidth(.76f).align(Alignment.CenterHorizontally))
    val fallback = when (val state = status) {
        is PlaybackStatus.Playing -> state.title
        is PlaybackStatus.Paused -> state.title
        else -> "Spotify"
    }
    Text(song?.title ?: fallback, fontSize = 25.sp, fontWeight = Bold)
    Text(song?.credits ?: error, color = Mist)
    val duration = song?.duration ?: 0
    LinearProgressIndicator(progress = { position.toFloat() / duration.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Label(time(position))
        Label(if (duration > 0) time(duration) else "–:––")
    }
    Gap()
    DeviceSwitcher(provider)
    Controls(provider, id, status)
    Action("Scan another", plain = true, click = scan)
}

@Composable
internal fun Controls(provider: MusicProvider, id: String, status: PlaybackStatus, guessing: Boolean = false) {
    val scope = rememberCoroutineScope()
    when (status) {
        is PlaybackStatus.Failed -> Text(if (guessing) "Playback interrupted. Try again." else status.message, color = Accent)
        PlaybackStatus.AutoplayBlocked -> Text("Press Play to allow audio.", color = Accent)
        else -> Unit
    }
    val label = when (status) {
        PlaybackStatus.Starting -> "Starting…"
        is PlaybackStatus.Playing -> "Pause"
        is PlaybackStatus.Paused -> "Resume"
        is PlaybackStatus.Failed -> "Retry playback"
        else -> "Play"
    }
    val icon = when (status) {
        is PlaybackStatus.Playing -> Mark.Pause
        PlaybackStatus.Starting -> null
        else -> Mark.Play
    }
    Action(label, status != PlaybackStatus.Starting, plain = guessing, icon = icon) {
        if (status is PlaybackStatus.Playing) provider.pause()
        else {
            provider.preparePlayback()
            provider.activatePlayback()
            scope.launch { provider.play(id, secretPlayback = guessing) }
        }
    }
}
