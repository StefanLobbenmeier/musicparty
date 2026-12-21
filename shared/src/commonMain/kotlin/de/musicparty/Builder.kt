package de.musicparty

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun TrackRow(services: PartyServices, artwork: String, title: String, detail: String,
                      action: Mark, selected: Boolean = false, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
        .border(2.dp, if (selected) Accent else Color.Transparent, RoundedCornerShape(10.dp))
        .clickable(onClick = click).padding(6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Cover(services, artwork, Modifier.width(50.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = Mist, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Glyph(action, Accent)
    }
}

@Composable
internal fun ColumnScope.Builder(services: PartyServices, draft: Draft, update: (Draft) -> Unit, bingo: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.Songs) }
    var matches by remember { mutableStateOf(emptyList<Match>()) }
    var review by remember { mutableStateOf<List<Song>?>(null) }
    var selected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(query, filter) {
        matches = emptyList()
        message = ""
        if (query.isBlank()) return@LaunchedEffect
        delay(400)
        message = "Searching…"
        attempt({ message = it }) { services.search(filter, query.trim()) }?.let {
            matches = it
            message = if (it.isEmpty()) "No results. Try another search." else ""
        }
    }
    Label("Local library")
    if (saved.isNotEmpty()) {
        Heading("Playlist saved")
        Text("“$saved” is saved in this browser.")
        Gap()
        Action("Play bingo", click = bingo)
        Action("Build another", plain = true) { saved = "" }
        return
    }
    Heading("Build a playlist")
    val pending = review
    if (pending != null) {
        Text("Review ${pending.size} new tracks", fontWeight = Bold)
        LazyColumn(Modifier.heightIn(max = 350.dp)) {
            items(pending, key = { it.key }) { song ->
                TrackRow(services, song.artwork, song.title, song.credits, Mark.Minus) {
                    review = pending - song
                }
            }
        }
        Action("Add ${pending.size} tracks", pending.isNotEmpty()) {
            update(draft.adding(pending))
            review = null
            selected = true
        }
        Action("Cancel", plain = true) { review = null }
        return
    }
    OutlinedTextField(draft.name, { update(draft.copy(name = it.take(60))) }, label = { Text("Playlist name") },
        enabled = !busy, singleLine = true, shape = Corners, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(query, { query = it; selected = false }, label = { Text("Search Spotify") },
        enabled = !busy, singleLine = true, shape = Corners, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Filter.entries.forEach { type ->
            val active = filter == type && !selected
            Text(type.name, color = if (active) Accent else Ink, fontSize = 14.sp, fontWeight = if (active) Bold else null,
                modifier = Modifier.clickable(enabled = !busy) { filter = type; selected = false }
                    .drawBehind { if (active) drawLine(Accent, Offset(0f,size.height), Offset(size.width,size.height), 4f) }
                    .padding(vertical = 9.dp))
        }
    }
    Text(if (selected) "Back to search results" else "Review selection · ${draft.tracks.size}", color = Accent,
        modifier = Modifier.clickable(enabled = !busy) { selected = !selected; message = "" })
    val keys = remember(draft.tracks) { draft.tracks.map { it.key }.toSet() }
    key(selected, filter, query) {
        LazyColumn(Modifier.heightIn(max = 245.dp)) {
            if (selected) items(draft.tracks, key = { it.key }) { song ->
                TrackRow(services, song.artwork, song.title, song.credits, Mark.Minus) {
                    if (!busy) update(draft.without(song))
                }
            } else items(matches) { match ->
                val song = match.song
                val added = song?.key in keys
                TrackRow(services, match.artwork, match.title, match.detail, if (added) Mark.Check else Mark.Plus) {
                    if (!busy && song != null) {
                        update(if (added) draft.without(song) else draft.adding(listOf(song)))
                    } else if (!busy) {
                        busy = true
                        message = "Loading tracks…"
                        scope.launch {
                            attempt({ message = it }) { services.expand(filter, match) }?.let { tracks ->
                                val new = tracks.filterNot { it.key in keys }
                                message = if (new.isEmpty()) "No new playable tracks." else ""
                                review = new.takeIf { it.isNotEmpty() }
                            }
                            busy = false
                        }
                    }
                }
            }
        }
    }
    Gap()
    if (message.isNotBlank()) Text(message, color = Accent)
    Text("Saved only in this browser.", color = Mist, fontSize = 13.sp)
    Action("Save playlist · ${draft.tracks.size}", !busy && draft.name.isNotBlank() && draft.tracks.isNotEmpty()) {
        busy = true
        scope.launch {
            val clean = draft.copy(name = draft.name.trim())
            attempt({ message = it }) { services.save(clean) }?.let {
                saved = clean.name
                update(Draft())
                query = ""
                selected = false
            }
            busy = false
        }
    }
}
