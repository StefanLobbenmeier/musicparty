package de.musicparty

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
data class Artist(val id: String, val name: String)

@Serializable
data class OriginalRelease(val id: String, val firstReleaseDate: String)

@Serializable
data class Recording(
    val id: String,
    val firstReleaseDate: String? = null,
    val originalRelease: OriginalRelease? = null,
) {
    val gameReleaseDate get() = originalRelease?.firstReleaseDate ?: firstReleaseDate
}

@Serializable
data class Song(
    val id: String,
    val title: String,
    val artists: List<Artist>,
    val artwork: String = "",
    val duration: Int = 0,
    val year: Int? = null,
    val provider: String = "spotify",
    val recording: Recording? = null,
) {
    val key get() = "$provider:$id"
    val credits get() = artists.joinToString { it.name }
    val releaseYear get() = recording?.gameReleaseDate?.substringBefore('-')?.toIntOrNull() ?: year
}

@Serializable
data class Draft(val name: String = "", val tracks: List<Song> = emptyList()) {
    fun adding(songs: List<Song>) = copy(tracks = (tracks + songs).distinctBy { it.key })
    fun without(song: Song) = copy(tracks = tracks.filterNot { it.key == song.key })
}

@Serializable
data class Playlist(val id: String, val name: String, val tracks: List<Song>)

@Serializable
data class Match(val id: String, val title: String, val detail: String, val artwork: String, val song: Song? = null)

enum class Filter(val kind: String) {
    Songs("track"), Albums("album"), Artists("artist"), Playlists("playlist")
}

interface PartyServices {
    suspend fun account(): String
    suspend fun resolve(id: String): Song?
    suspend fun resolveForBingo(ids: List<String>): List<Song> = ids.mapNotNull { resolve(it) }
    suspend fun recordingForTrack(id: String): Recording? = null
    suspend fun search(filter: Filter, query: String): List<Match>
    suspend fun expand(filter: Filter, match: Match): List<Song>
    suspend fun playlists(): List<Playlist>
    suspend fun save(draft: Draft)
    fun rememberDraft(draft: Draft?)
    fun restoreDraft(): Draft?
    fun camera(frame: (String) -> Unit, code: (String) -> Unit, failed: (String) -> Unit): () -> Unit
    suspend fun resolveScannedTrack(value: String): Song?
    fun reducedMotion(): Boolean
    suspend fun artwork(url: String): String
}

fun queue(songs: List<Song>, random: Random = Random.Default): List<Song> =
    orderBingoTracks(songs.distinctBy { it.key }.shuffled(random), previous = null)

internal fun orderBingoTracks(songs: List<Song>, previous: Song?): List<Song> {
    val remaining = songs.toMutableList()
    val artists = songs.groupingBy { it.artists.first().id }.eachCount()
    val years = songs.mapNotNull { it.releaseYear }.groupingBy { it }.eachCount()
    val playedArtists = mutableMapOf<String, Int>()
    val playedYears = mutableMapOf<Int, Int>()
    val lastArtistPositions = mutableMapOf<String, Long>()
    var lastArtist = previous?.artists?.first()?.id
    var lastYear = previous?.releaseYear

    return buildList {
        while (remaining.isNotEmpty()) {
            val position = size + 1L
            val next = remaining.asSequence()
                .filter { it.artists.first().id != lastArtist }
                .maxWithOrNull(compareBy<Song> { song ->
                    // A majority artist needs this slot to leave room for its other tracks.
                    val artist = song.artists.first().id
                    artists.getValue(artist) - playedArtists.getOrElse(artist) { 0 } > remaining.size / 2
                }.thenBy { song ->
                    // Give each artist roughly their batch share before playing them again.
                    val artist = song.artists.first().id
                    val lastPosition = lastArtistPositions[artist]
                    lastPosition == null || position - lastPosition >= songs.size / artists.getValue(artist)
                }.thenBy { it.releaseYear == null || it.releaseYear != lastYear }
                    .thenBy { song ->
                        // Prefer artists and years that are furthest behind their share of the batch.
                        val artist = song.artists.first().id
                        val artistGap = position * artists.getValue(artist) -
                            playedArtists.getOrElse(artist) { 0 }.toLong() * songs.size
                        val yearGap = song.releaseYear?.let { year ->
                            position * years.getValue(year) - playedYears.getOrElse(year) { 0 }.toLong() * songs.size
                        } ?: 0L
                        artistGap + yearGap
                    }) ?: break

            add(next)
            remaining.remove(next)
            val artist = next.artists.first().id
            val year = next.releaseYear
            playedArtists[artist] = playedArtists.getOrElse(artist) { 0 } + 1
            lastArtistPositions[artist] = position
            if (year != null) playedYears[year] = playedYears.getOrElse(year) { 0 } + 1
            lastArtist = artist
            lastYear = year
        }
    }
}

enum class Shade(val color: Color) {
    Pink(Color(0xFFFF69B4)),
    Purple(Color.hsl(269f, 0.45f, 0.55f)),
    Yellow(Color(0xFFFFD700)),
    Cyan(Color(0xFF00BFFF)),
    Green(Color.hsl(115f, 0.50f, 0.48f)),
}

enum class Category(val prompt: String) {
    Artist("Who sings it?"), Year("Which year?"), Decade("Which decade?"), Song("Name the song");

    fun answer(song: de.musicparty.Song) = when (this) {
        Artist -> song.credits
        Song -> song.title
        Year -> song.releaseYear.toString()
        Decade -> {
            val startYear = requireNotNull(song.releaseYear) / 10 * 10
            "${startYear}s"
        }
    }
}

data class Round(
    val song: Song,
    val shade: Shade,
    val category: Category,
    private val enabled: Set<Category> = Category.entries.toSet(),
) {
    val categories get() = eligible(song, enabled)

    companion object {
        internal fun eligible(song: Song, enabled: Set<Category>) = Category.entries.filter {
            it in enabled && (song.releaseYear != null || it == Category.Artist || it == Category.Song)
        }

        fun draw(
            song: Song,
            previous: Round?,
            random: Random = Random.Default,
            enabled: Set<Category> = Category.entries.toSet(),
        ): Round {
            val categories = eligible(song, enabled)
            val choices = categories.filter { it != previous?.category }.ifEmpty { categories }
            return Round(
                song,
                Shade.entries.filter { it != previous?.shade }.random(random),
                choices.random(random),
                enabled,
            )
        }
    }
}
