package de.musicparty

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
data class Artist(val id: String, val name: String)

@Serializable
data class Recording(val id: String, val firstReleaseDate: String? = null)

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
    val releaseYear get() = recording?.firstReleaseDate?.substringBefore('-')?.toIntOrNull() ?: year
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

fun queue(songs: List<Song>, random: Random = Random.Default): List<Song> {
    val groups = songs.distinctBy { it.key }.groupBy { it.artists.first().id }
        .mapValues { it.value.shuffled(random).toMutableList() }.toMutableMap()
    return buildList {
        var previous: String? = null
        while (groups.isNotEmpty()) {
            val candidates = groups.keys.filter { it != previous }
            val largest = candidates.maxOfOrNull { groups.getValue(it).size } ?: break
            val artist = candidates.filter { groups.getValue(it).size == largest }.random(random)
            val group = groups.getValue(artist)
            add(group.removeLast())
            if (group.isEmpty()) groups.remove(artist)
            previous = artist
        }
    }
}

enum class Shade(val hex: Long) {
    Coral(0xFFFF856D), Yellow(0xFFFFDC56), Green(0xFF80E4AD), Blue(0xFF7FCAFF), Violet(0xFFC0A3FF)
}

enum class Category(val prompt: String) {
    Artist("Who sings it?"), Year("Which year?"), Century("Which century?"), Song("Name the song");

    fun answer(song: de.musicparty.Song) = when (this) {
        Artist -> song.credits
        Song -> song.title
        Year -> song.releaseYear.toString()
        Century -> {
            val number = (requireNotNull(song.releaseYear) - 1) / 100 + 1
            val suffix = when {
                number % 100 in 11..13 -> "th"
                number % 10 == 1 -> "st"
                number % 10 == 2 -> "nd"
                number % 10 == 3 -> "rd"
                else -> "th"
            }
            "$number$suffix century"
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
