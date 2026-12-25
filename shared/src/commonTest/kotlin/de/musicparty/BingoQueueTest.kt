package de.musicparty

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BingoQueueTest {
    private fun song(id: Int, artist: Int = id) =
        Song("$id", "Song $id", listOf(Artist("$artist", "Artist $artist")))

    @Test
    fun checksFiftyTracksAndUsesTheBatchBeforeCheckingMore() = runTest {
        val tracks = List(4000) { song(it) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        val checked = mutableListOf<String>()
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            checked += ids
            ids.map(tracks::getValue)
        }

        var previous: Song? = null
        repeat(50) {
            previous = assertNotNull(queue.next(previous, resolve))
            assertEquals(50, checked.size)
        }
        assertNotNull(queue.next(previous, resolve))
        assertEquals(100, checked.size)
        assertEquals(100, checked.distinct().size)
    }

    @Test
    fun samplesTheWholeSortedPlaylistBeforeOrderingByArtist() = runTest {
        val tracks = List(200) { song(it, artist = it / 50).copy(year = 1980 + it / 50) }
        val queue = BingoQueue(tracks, "spotify", Random(42))

        assertNotNull(queue.next(null, { ids ->
            assertEquals(tracks.shuffled(Random(42)).take(50).map { it.id }, ids)
            assertEquals(4, ids.map { tracks[it.toInt()].artists.first().id }.distinct().size)
            ids.map { tracks[it.toInt()] }
        }))
    }

    @Test
    fun spreadsArtistsAndResolvedReleaseYearsWithinTheFetchedBatch() = runTest {
        val tracks = List(16) { song(it, artist = it / 4).copy(year = 2000) }
        val queue = BingoQueue(tracks, "spotify", Random(42))
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            // Return the resolved tracks clustered by release year and artist.
            ids.sortedBy { it.toInt() }.map { id ->
                tracks[id.toInt()].copy(recording = Recording(id, if (id.toInt() < 8) "1980" else "1990"))
            }
        }

        var previous: Song? = null
        val ordered = List(tracks.size) {
            assertNotNull(queue.next(previous, resolve)).also { previous = it }
        }
        assertEquals(tracks.map { it.id }.toSet(), ordered.map { it.id }.toSet())
        assertTrue(ordered.zipWithNext().all { (first, second) ->
            first.artists != second.artists && first.releaseYear != second.releaseYear
        })
    }

    @Test
    fun keepsARecurringArtistFromTakingOverTheOpeningRounds() = runTest {
        val recurringArtistYears = listOf(1960, 1980, 1970, 1970, 1970, 1970)
        val otherYears = List(13) { 1960 } + List(15) { 1980 } + List(7) { 1990 } + List(9) { null }
        val tracks = (recurringArtistYears + otherYears).mapIndexed { index, year ->
            song(index, artist = if (index < recurringArtistYears.size) 0 else index).copy(year = year)
        }
        val queue = BingoQueue(tracks, "spotify", Random(42))
        val resolve: suspend (List<String>) -> List<Song> = { ids -> ids.map { tracks[it.toInt()] } }

        var previous: Song? = null
        val ordered = List(tracks.size) {
            assertNotNull(queue.next(previous, resolve)).also { previous = it }
        }
        assertEquals(tracks.toSet(), ordered.toSet())
        assertEquals(1, ordered.take(8).count { it.artists.first().id == "0" })
    }

    @Test
    fun considersThePreviousReleaseYearWhenOrderingTheNextBatch() = runTest {
        val tracks = List(52) { song(it) }
        val queue = BingoQueue(tracks, "spotify", Random(42))
        var calls = 0
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            calls++
            ids.mapIndexed { index, id ->
                tracks[id.toInt()].copy(year = if (calls == 2 && index == 1) 1990 else 1980)
            }
        }

        var previous: Song? = null
        repeat(50) { previous = assertNotNull(queue.next(previous, resolve)) }
        assertEquals(1, calls)
        assertEquals(1990, assertNotNull(queue.next(previous, resolve)).releaseYear)
        assertEquals(2, calls)
    }

    @Test
    fun skipsUnavailableBatchesAndStopsAtTheEndOfThePlaylist() = runTest {
        val tracks = List(112) { song(it) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        val checked = mutableListOf<String>()
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            ids.mapNotNull { id ->
                checked += id
                tracks[id].takeIf { checked.size == 51 }
            }
        }

        val first = assertNotNull(queue.next(null, resolve))
        assertEquals(100, checked.size)
        assertNull(queue.next(first, resolve))
        assertEquals(112, checked.size)
        assertEquals(112, checked.distinct().size)
    }

    @Test
    fun keepsArtistsAlternatingWhenAnUnavailableSongCreatesAGap() = runTest {
        val tracks = List(10) { song(it, artist = if (it < 7) 1 else 2) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        var skipped = false
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            ids.mapNotNull { id ->
                val track = tracks.getValue(id)
                if (track.artists.first().id == "2" && !skipped) {
                    skipped = true
                    null
                } else {
                    track
                }
            }
        }

        var previous: Song? = null
        val artists = List(5) {
            val next = assertNotNull(queue.next(previous, resolve))
            previous = next
            next.artists.first().id
        }
        assertEquals(listOf("1", "2", "1", "2", "1"), artists)
        assertNull(queue.next(previous, resolve))
    }

    @Test
    fun triesAnotherSongByTheSameArtistIfTheFirstIsUnavailable() = runTest {
        val tracks = List(8) { song(it, artist = 1) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        var checked = 0
        val resolve: suspend (List<String>) -> List<Song> = { ids ->
            ids.mapNotNull { id ->
                checked++
                tracks[id].takeIf { checked > 1 }
            }
        }

        val first = assertNotNull(queue.next(null, resolve))
        assertNull(queue.next(first, resolve))
        assertEquals(8, checked)
    }
}
