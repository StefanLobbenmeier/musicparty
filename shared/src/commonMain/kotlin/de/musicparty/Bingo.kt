package de.musicparty

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class Stage { Pick, Scan, Spin, Guess, Reveal, Done }
private val Category.label get() = when (this) {
    Category.Year -> "Year ±3"
    Category.Song -> "Song title"
    else -> name
}

private enum class TimerAction(val label: String) {
    Reveal("Reveal song"), Pause("Pause song"), Continue("Do nothing")
}

@Composable
internal fun ColumnScope.Bingo(
    provider: MusicProvider,
    services: PartyServices,
    scroll: ScrollState,
    menu: () -> Unit,
    build: () -> Unit,
) {
    var stage by remember { mutableStateOf(Stage.Pick) }
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var selection by remember { mutableStateOf<Playlist?>(null) }
    var useQr by remember { mutableStateOf(false) }
    var classic by remember { mutableStateOf(false) }
    var uniqueYears by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(Category.entries.toSet()) }
    var seconds by remember { mutableIntStateOf(30) }
    var timerAction by remember { mutableStateOf(TimerAction.Reveal) }
    var timerHandled by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var playlistError by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var queue by remember { mutableStateOf<BingoQueue?>(null) }
    var round by remember { mutableStateOf<Round?>(null) }
    var history by remember { mutableStateOf<List<Round>>(emptyList()) }
    var checking by remember { mutableStateOf(false) }
    var availabilityCheck by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(stage) { scroll.scrollTo(0) }
    DisposableEffect(provider) { onDispose { provider.stop() } }
    LaunchedEffect(retry) {
        playlistError = ""
        attempt({ playlistError = it }) { services.playlists() }?.let {
            lists = it
            selection = it.firstOrNull()
        }
    }

    fun rejection(song: Song): String? = when {
        classic && song.releaseYear == null -> "This track has no release year. Try another track."
        classic && uniqueYears && history.any { it.song.releaseYear == song.releaseYear } ->
            "This release year has already been played. Try another track."
        !classic && Round.eligible(song, enabled).isEmpty() ->
            "This track doesn’t fit the enabled categories. Try another track."
        else -> null
    }

    fun playRound() {
        val song = requireNotNull(round).song
        provider.activatePlayback()
        timerHandled = false
        stage = Stage.Guess
        scope.launch { provider.play(song.id, secretPlayback = true) }
    }

    fun deal(song: Song) {
        round = if (classic) Round(song, Shade.Purple, Category.Year)
            else Round.draw(song, round, enabled = enabled)
        provider.preparePlayback()
        if (classic) playRound() else stage = Stage.Spin
    }

    fun nextRound() {
        if (checking) return
        if (useQr) {
            provider.activatePlayback()
            stage = Stage.Scan
            return
        }
        val tracks = requireNotNull(queue)
        checking = true
        message = "Loading tracks and release dates…"
        availabilityCheck = scope.launch {
            try {
                attempt({ message = it }) {
                    val song = tracks.next(round?.song, services::resolveForBingo) { rejection(it) == null }
                    message = ""
                    if (song != null) deal(song)
                    else if (history.isEmpty()) message = "No playable tracks for these options."
                    else stage = Stage.Done
                }
            } finally {
                if (queue === tracks) checking = false
            }
        }
    }

    fun start() {
        if (checking) return
        round = null
        history = emptyList()
        queue = if (useQr) null else BingoQueue(requireNotNull(selection).tracks, provider.id)
        nextRound()
    }

    fun reveal() {
        if (stage != Stage.Guess) return
        provider.stop()
        history = history + requireNotNull(round)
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

    if (stage == Stage.Pick) {
        Heading("Game options")
        val sources = listOf("QR code") + lists.orEmpty().map { "${it.name} · ${it.tracks.size} tracks" }
        GameDropdown("Track source", if (useQr) "QR code" else selection?.name ?: "Choose a source",
            sources, !checking) { index ->
            useQr = index == 0
            selection = lists.orEmpty().getOrNull(index - 1)
            message = ""
        }
        if (lists == null && playlistError.isEmpty()) Text("Loading playlists…", color = Mist)
        if (playlistError.isNotEmpty()) {
            Text(playlistError, color = Accent)
            Action("Retry playlists", plain = true) { retry++ }
        }
        Label("Game mode")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!classic, { classic = false; message = "" }, { Text("Bingo") }, enabled = !checking)
            FilterChip(classic, { classic = true; message = "" }, { Text("Classic · Sort by date") }, enabled = !checking)
        }
        if (classic) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Unique years", Modifier.weight(1f))
                Switch(uniqueYears, { uniqueYears = it; message = "" }, enabled = !checking)
            }
        } else {
            Label("Categories")
            Category.entries.chunked(2).forEach { categories ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { category ->
                        val selected = category in enabled
                        FilterChip(selected, {
                            enabled = if (selected) enabled - category else enabled + category
                            message = ""
                        }, { Text(category.label) }, enabled = !checking && (!selected || enabled.size > 1))
                    }
                }
            }
        }
        val durations = listOf(15, 30, 45, 60)
        GameDropdown("Timer", "${seconds}s", durations.map { "${it}s" }, !checking) { seconds = durations[it] }
        GameDropdown("When done", timerAction.label, TimerAction.entries.map { it.label }, !checking) {
            timerAction = TimerAction.entries[it]
        }
        if (message.isNotEmpty()) Text(message, color = Accent)
        if (selection != null || useQr) {
            Action(when {
                useQr -> "Scan a track"
                classic -> "Start game"
                else -> "Spin the wheel"
            }, !checking, icon = Mark.Forward, click = ::start)
        }
        if (lists?.isEmpty() == true) Action("Build a playlist", plain = true, click = build)
        return
    }

    if (stage == Stage.Done) {
        Orbit()
        Heading("That’s a wrap!")
        Text("${history.size} ${if (history.size == 1) "round" else "rounds"} played.")
        if (!classic && enabled.size == Category.entries.size && queue?.hasRemaining == true) {
            Text("Remaining tracks would repeat the last artist.", color = Mist)
        }
        Gap()
        Action("Play again") {
            stage = Stage.Pick
            start()
        }
        Action("Main menu", plain = true, click = menu)
        return
    }

    Label("${if (classic) "Classic" else "Music bingo"}  /  Round ${(history.size + if (stage == Stage.Reveal) 0 else 1).toString().padStart(2, '0')}")
    if (stage == Stage.Scan) {
        Scanner(services, provider::activatePlayback, ::rejection, ::deal)
        RoundHistory(history, classic)
        if (history.isNotEmpty()) Action("Finish game", plain = true) { stage = Stage.Done }
        return
    }

    val current = requireNotNull(round)
    val song = current.song
    if (stage == Stage.Spin) {
        Heading("Colour &\ncategory")
        Gap()
        key(current) { Wheel(current, services.reducedMotion(), ::playRound) }
        RoundHistory(history, classic)
        return
    }

    val tint = if (classic) Color(0xFFC0A3FF) else current.shade.color
    val status by provider.playback.collectAsState()
    val elapsed by provider.position.collectAsState()
    val guessing = stage == Stage.Guess
    LaunchedEffect(guessing, elapsed, status) {
        if (guessing && !timerHandled && status is PlaybackStatus.Playing && elapsed >= seconds * 1000) {
            timerHandled = true
            when (timerAction) {
                TimerAction.Reveal -> reveal()
                TimerAction.Pause -> provider.pause()
                TimerAction.Continue -> Unit
            }
        }
    }
    Gap()
    Column(Modifier.fillMaxWidth().clip(Corners).background(Brush.radialGradient(
        listOf(Color(0xFF2C2B46), Color(0x331F2038)))).border(1.dp, Line, Corners).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Label(if (classic) "Sort by date" else "${current.shade}  /  ${current.category.label}", tint)
        Text(if (guessing) { if (classic) "Which release year?" else current.category.prompt } else current.category.answer(song), color = tint, fontSize = 30.sp,
            fontWeight = Bold, textAlign = TextAlign.Center, lineHeight = 32.sp, letterSpacing = (-1).sp)
        if (guessing) {
            Clock(if (timerHandled) seconds * 1000 else elapsed, seconds, tint)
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
            ReleaseDetails(current, services)
            if (!classic && current.category == Category.Year) {
                val year = requireNotNull(song.releaseYear)
                Text("Accept ${year - 3}–${year + 3}", color = Mist)
            }
        }
    }
    RoundHistory(history, classic)
    Gap()
    if (guessing) {
        DeviceSwitcher(provider)
        Action("Reveal answer", click = ::reveal)
        Controls(provider, song.id, status, guessing = true)
    } else {
        if (message.isNotEmpty()) Text(message, color = Accent)
        if (useQr) {
            Action("Scan next track", icon = Mark.Forward, click = ::nextRound)
            Action("Finish game", plain = true) { stage = Stage.Done }
        } else if (checking || queue?.hasNext(song) { rejection(it) == null } == true || message.isNotEmpty()) {
            Action("Next round", !checking, icon = Mark.Forward, click = ::nextRound)
        } else {
            Action("Finish game") { stage = Stage.Done }
        }
        Action("End game", plain = true, click = menu)
    }
}

@Composable
private fun ReleaseDetails(round: Round, services: PartyServices) {
    val song = round.song
    var recording by remember(round) { mutableStateOf(song.recording) }
    var expanded by remember(round) { mutableStateOf(false) }
    var lookingUp by remember(round) { mutableStateOf(false) }
    LaunchedEffect(round, expanded) {
        if (expanded && recording == null) {
            lookingUp = true
            try {
                recording = attempt({}) { services.recordingForTrack(song.id) }
            } finally {
                lookingUp = false
            }
        }
    }
    val firstRelease = recording?.gameReleaseDate
    val label = when {
        firstRelease != null -> firstRelease
        song.year != null -> "${song.year} · Spotify"
        else -> "Release date unavailable"
    }
    val uriHandler = LocalUriHandler.current
    TextButton(onClick = { expanded = !expanded }) {
        Text("$label ${if (expanded) "▴" else "▾"}")
    }
    if (expanded) {
        Text("Spotify album year · ${song.year ?: "Unavailable"}", color = Mist)
        val match = recording
        if (match != null) {
            match.originalRelease?.let { original ->
                TextButton(onClick = { uriHandler.openUri("https://musicbrainz.org/recording/${original.id}") }) {
                    Text("Open original release in MusicBrainz")
                }
                match.firstReleaseDate?.let { Text("Spotify version first released · $it", color = Mist) }
            }
            TextButton(onClick = { uriHandler.openUri("https://musicbrainz.org/recording/${match.id}") }) {
                Text("Open MusicBrainz recording")
            }
        } else if (lookingUp) {
            Text("Checking MusicBrainz…", color = Mist)
        } else {
            Text("MusicBrainz match unavailable", color = Mist)
            TextButton(onClick = {
                val query = "${song.title} ${song.credits}".encodeToByteArray().joinToString("") { byte ->
                    "%" + byte.toUByte().toString(16).padStart(2, '0')
                }
                uriHandler.openUri("https://musicbrainz.org/search?type=recording&query=$query")
            }) {
                Text("Search MusicBrainz")
            }
        }
    }
}

@Composable
private fun GameDropdown(label: String, value: String, options: List<String>, enabled: Boolean, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Label(label)
        Box {
            OutlinedButton({ expanded = true }, Modifier.fillMaxWidth(), enabled = enabled) {
                Text(value, Modifier.weight(1f))
                Text("▾")
            }
            DropdownMenu(expanded, { expanded = false }) {
                options.forEachIndexed { index, option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = {
                        expanded = false
                        select(index)
                    })
                }
            }
        }
    }
}

@Composable
private fun RoundHistory(history: List<Round>, classic: Boolean) {
    if (history.isEmpty()) return
    val entries = if (classic) history.sortedBy { it.song.releaseYear } else history
    val latest = entries.indexOfFirst { it === history.last() }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = latest)
    LaunchedEffect(history.size) { scroll.scrollToItem(latest) }
    LazyRow(Modifier.fillMaxWidth(), state = scroll, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(entries) { index, round ->
            val tint = if (classic) Accent else round.shade.color
            val label = if (classic) "${round.song.releaseYear} · ${round.song.title}"
                else "${round.shade} · ${round.category.answer(round.song)}"
            Text(label, Modifier.clip(CircleShape).background(Panel)
                .border(1.dp, if (index == latest) tint else Line, CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
                color = tint, fontWeight = if (index == latest) Bold else null, maxLines = 1)
        }
    }
}

@Composable
private fun Clock(elapsed: Int, seconds: Int, tint: Color) {
    Box(Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f).background(Color(0xFF16162B), CircleShape),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            drawArc(tint.copy(alpha = .14f), -90f, 360f, false, style = Stroke(10.dp.toPx()))
            drawArc(tint, -90f, 360f * (1f - elapsed / (seconds * 1000f)).coerceIn(0f,1f), false, style = Stroke(10.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text((seconds - elapsed/1000).coerceAtLeast(0).toString(), fontSize = 94.sp, lineHeight = 96.sp,
                fontWeight = Bold, letterSpacing = (-6).sp, color = tint)
            Label(if (elapsed >= seconds * 1000) "Time’s up" else "Seconds", tint)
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
                    if (labels.size == 1) drawCircle(colors[index], r)
                    else drawArc(colors[index], -90f - sweep/2, sweep, true, top, bounds)
                    if (labels.size > 1) drawArc(Navy, -90f - sweep/2, sweep, true, top, bounds, style = Stroke(1.dp.toPx()))
                    val layout = measure.measure(text, TextStyle(color = Navy, fontWeight = Bold, fontSize = (radius*.09f).toSp()))
                    drawText(layout, topLeft = Offset(center.x - layout.size.width/2f, top.y + radius*.13f - layout.size.height/2f))
                }
            }
        }
        ring(Shade.entries.map { it.name }, Shade.entries.map { it.color }, round.shade.ordinal, radius, outer.value)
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
