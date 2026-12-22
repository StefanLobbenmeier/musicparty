package de.musicparty

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class Stage { Pick, Spin, Guess, Reveal, Done }
private val Category.label get() = when (this) {
    Category.Year -> "Year ±3"
    Category.Song -> "Song title"
    else -> name
}

@Composable
internal fun ColumnScope.Bingo(provider: MusicProvider, services: PartyServices, menu: () -> Unit, build: () -> Unit) {
    var stage by remember { mutableStateOf(Stage.Pick) }
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var selection by remember { mutableStateOf<Playlist?>(null) }
    var message by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var queue by remember { mutableStateOf<BingoQueue?>(null) }
    var index by remember { mutableIntStateOf(0) }
    var round by remember { mutableStateOf<Round?>(null) }
    var checking by remember { mutableStateOf(false) }
    var availabilityCheck by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(provider) { onDispose { provider.stop() } }
    LaunchedEffect(retry) {
        message = "Loading playlists…"
        attempt({ message = it }) { services.playlists() }?.let {
            lists = it
            selection = it.firstOrNull()
            message = ""
        }
    }
    fun nextRound(tracks: BingoQueue) {
        if (checking) return
        checking = true
        message = "Checking availability…"
        availabilityCheck = scope.launch {
            val previous = round
            try {
                attempt({ message = it }) {
                    val song = tracks.next(previous?.song, services::resolve)
                    message = ""
                    if (song != null) {
                        if (previous != null) index++
                        round = Round.draw(song, previous)
                        stage = Stage.Spin
                        provider.preparePlayback()
                    } else if (previous == null) {
                        message = "No playable tracks. Choose another playlist."
                    } else {
                        stage = Stage.Done
                    }
                }
            } finally {
                if (queue === tracks) checking = false
            }
        }
    }
    fun start(list: Playlist) {
        val tracks = queue?.takeIf { it.hasRemaining } ?: BingoQueue(list.tracks, provider.id).also { queue = it }
        round = null
        index = 0
        nextRound(tracks)
    }
    fun reveal() {
        provider.stop()
        stage = Stage.Reveal
    }
    Header({
        if (stage == Stage.Pick || stage == Stage.Done) menu()
        else {
            availabilityCheck?.cancel()
            queue = null
            checking = false
            message = ""
            provider.stop()
            stage = Stage.Pick
        }
    }, null) {}
    val list = selection
    if (stage == Stage.Pick) {
        Label("Music bingo")
        Heading("Pick a playlist")
        Text("30 seconds per song. Guess before the answer appears.", color = Mist)
        LazyColumn(Modifier.heightIn(max = 350.dp)) {
            items(lists.orEmpty(), key = { it.id }) { item ->
                val chosen = list == item
                TrackRow(services, item.tracks.firstOrNull()?.artwork.orEmpty(), item.name, if (item.tracks.size == 1) "1 track" else "${item.tracks.size} tracks",
                    if (chosen) Mark.Check else Mark.Empty, chosen) {
                    if (!checking) {
                        selection = item
                        message = ""
                        queue = null
                    }
                }
            }
        }
        Gap()
        if (message.isNotEmpty()) Text(message, color = Accent)
        when {
            lists == null -> if (message != "Loading playlists…") Action("Retry") { retry++ }
            list == null -> Action("Build a playlist", click = build)
            else -> Action("Spin the wheel", !checking, icon = Mark.Forward) { start(list) }
        }
        return
    }
    if (stage == Stage.Done) {
        Gap()
        Orbit()
        Heading("That’s a wrap!")
        Text("${index + 1} ${if (index == 0) "round" else "rounds"} played.")
        if (queue?.hasRemaining == true) Text("Remaining tracks would repeat the last artist.", color = Mist)
        Gap()
        Action("Play again") {
            stage = Stage.Pick
            queue = null
            start(requireNotNull(list))
        }
        Action("Main menu", plain = true, click = menu)
        return
    }
    val current = requireNotNull(round)
    val song = current.song
    Label("Music bingo  /  Round ${(index + 1).toString().padStart(2, '0')}")
    if (stage == Stage.Spin) {
        Heading("Colour &\ncategory")
        Gap()
        Wheel(current, services.reducedMotion()) {
            provider.activatePlayback()
            stage = Stage.Guess
            scope.launch { provider.play(song.id, secretPlayback = true) }
        }
        return
    }
    val tint = Color(current.shade.hex)
    val status by provider.playback.collectAsState()
    val elapsed by provider.position.collectAsState()
    val guessing = stage == Stage.Guess
    LaunchedEffect(guessing, elapsed) {
        if (guessing && elapsed >= 30000) reveal()
    }
    Gap()
    Column(Modifier.fillMaxWidth().clip(Corners).background(Brush.radialGradient(
        listOf(Color(0xFF2C2B46), Color(0x331F2038)))).border(1.dp, Line, Corners).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Label("${current.shade}  /  ${current.category.label}", tint)
        Text(if (guessing) current.category.prompt else current.category.answer(song), color = tint, fontSize = 30.sp,
            fontWeight = Bold, textAlign = TextAlign.Center, lineHeight = 32.sp, letterSpacing = (-1).sp)
        if (guessing) {
            Clock(elapsed, tint)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status is PlaybackStatus.Playing) Glyph(Mark.Levels, tint)
                Text(when (status) {
                    is PlaybackStatus.Playing -> "Listening"
                    PlaybackStatus.Starting -> "Starting…"
                    else -> "Paused"
                }, color = tint, fontWeight = Bold)
            }
        } else {
            Cover(services, song.artwork, Modifier.fillMaxWidth(.62f))
            Text("${song.title} · ${song.credits}", textAlign = TextAlign.Center)
            song.year?.let {
                Text(if (current.category == Category.Year) "$it · Accept ${it - 3}–${it + 3}" else "$it", color = Mist)
            }
        }
    }
    Gap()
    if (guessing) {
        DeviceSwitcher(provider)
        Action("Reveal answer", click = ::reveal)
        Controls(provider, song.id, status, guessing = true)
    } else {
        val tracks = requireNotNull(queue)
        if (message.isNotEmpty()) Text(message, color = Accent)
        if (checking || tracks.hasNext(song)) {
            Action("Next round", !checking, icon = Mark.Forward) { nextRound(tracks) }
        } else {
            Action("Finish game") { stage = Stage.Done }
        }
        Action("End game", plain = true, click = menu)
    }
}

@Composable
private fun Clock(elapsed: Int, tint: Color) {
    Box(Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f).background(Color(0xFF16162B), CircleShape),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            drawArc(tint.copy(alpha = .14f), -90f, 360f, false, style = Stroke(10.dp.toPx()))
            drawArc(tint, -90f, 360f * (1f - elapsed / 30000f).coerceIn(0f,1f), false, style = Stroke(10.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text((30 - elapsed/1000).coerceAtLeast(0).toString(), fontSize = 94.sp, lineHeight = 96.sp,
                fontWeight = Bold, letterSpacing = (-6).sp, color = tint)
            Label("Seconds", tint)
        }
    }
}

@Composable
private fun ColumnScope.Wheel(round: Round, reduced: Boolean, play: () -> Unit) {
    val outer = remember { Animatable(if (reduced) 0f else -1080f) }
    val inner = remember { Animatable(if (reduced) 0f else 1080f) }
    var settled by remember { mutableStateOf(reduced) }
    LaunchedEffect(round) {
        if (!reduced) {
            val ease = CubicBezierEasing(.15f,.55f,.18f,1f)
            coroutineScope {
                launch { outer.animateTo(0f, tween(2100, easing = ease)) }
                launch { inner.animateTo(0f, tween(2300, easing = ease)) }
            }
            settled = true
        }
    }
    val measure = rememberTextMeasurer(cacheSize = 10)
    val categories = round.categories
    Canvas(Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(.85f).aspectRatio(1f)) {
        val radius = size.width / 2f
        fun ring(labels: List<String>, colors: List<Color>, selected: Int, r: Float, turn: Float) {
            val sweep = 360f / labels.size
            labels.forEachIndexed { index, text ->
                rotate((index - selected) * sweep + turn) {
                    val top = center - Offset(r,r)
                    val bounds = Size(2*r,2*r)
                    drawArc(colors[index], -90f - sweep/2, sweep, true, top, bounds)
                    drawArc(Navy, -90f - sweep/2, sweep, true, top, bounds, style = Stroke(1.dp.toPx()))
                    val layout = measure.measure(text, TextStyle(color = Navy, fontWeight = Bold, fontSize = (radius*.09f).toSp()))
                    drawText(layout, topLeft = Offset(center.x - layout.size.width/2f, top.y + radius*.13f - layout.size.height/2f))
                }
            }
        }
        ring(Shade.entries.map { it.name }, Shade.entries.map { Color(it.hex) }, round.shade.ordinal, radius, outer.value)
        ring(categories.map { it.label }, listOf(Ink, Mist, Ink, Mist), categories.indexOf(round.category), radius*.7f, inner.value)
        drawCircle(Navy, radius*.2f)
        star(center.x, center.y, radius*.14f, Ink)
        drawPath(Path().apply {
            moveTo(center.x - 13.dp.toPx(), -16.dp.toPx())
            lineTo(center.x + 13.dp.toPx(), -16.dp.toPx())
            lineTo(center.x, 9.dp.toPx())
            close()
        }, Ink)
    }
    Text(if (settled) "${round.shade} · ${round.category.label}" else "Spinning…",
        Modifier.align(Alignment.CenterHorizontally), fontWeight = Bold)
    Gap()
    Action("Play round", settled, icon = Mark.Forward, click = play)
}
