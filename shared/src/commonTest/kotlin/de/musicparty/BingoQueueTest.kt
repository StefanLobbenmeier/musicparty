package de.musicparty

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BingoQueueTest {
    private fun song(id: Int, artist: Int = id) =
        Song("$id", "Song $id", listOf(Artist("$artist", "Artist $artist")))

    @Test
    fun checksFiveTracksAndUsesTheBatchBeforeCheckingMore() = runTest {
        val tracks = List(4000) { song(it) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        val checked = mutableListOf<String>()
        val resolve: suspend (String) -> Song? = { id ->
            checked += id
            tracks.getValue(id)
        }

        var previous: Song? = null
        repeat(5) {
            previous = assertNotNull(queue.next(previous, resolve))
            assertEquals(5, checked.size)
        }
        assertNotNull(queue.next(previous, resolve))
        assertEquals(10, checked.size)
        assertEquals(10, checked.distinct().size)
    }

    @Test
    fun skipsUnavailableBatchesAndStopsAtTheEndOfThePlaylist() = runTest {
        val tracks = List(12) { song(it) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        val checked = mutableListOf<String>()
        val resolve: suspend (String) -> Song? = { id ->
            checked += id
            tracks[id].takeIf { checked.size == 6 }
        }

        val first = assertNotNull(queue.next(null, resolve))
        assertEquals(10, checked.size)
        assertNull(queue.next(first, resolve))
        assertEquals(12, checked.size)
        assertEquals(12, checked.distinct().size)
    }

    @Test
    fun keepsArtistsAlternatingWhenAnUnavailableSongCreatesAGap() = runTest {
        val tracks = List(10) { song(it, artist = if (it < 7) 1 else 2) }.associateBy { it.id }
        val queue = BingoQueue(tracks.values.toList(), "spotify")
        var skipped = false
        val resolve: suspend (String) -> Song? = { id ->
            val track = tracks.getValue(id)
            if (track.artists.first().id == "2" && !skipped) {
                skipped = true
                null
            } else {
                track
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
        val resolve: suspend (String) -> Song? = { id ->
            checked++
            tracks[id].takeIf { checked > 1 }
        }

        val first = assertNotNull(queue.next(null, resolve))
        assertNull(queue.next(first, resolve))
        assertEquals(5, checked)
    }
}
