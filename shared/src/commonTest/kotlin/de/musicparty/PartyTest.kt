package de.musicparty

import kotlin.random.Random
import kotlin.test.*

class PartyTest {
    private fun song(id: Int, artist: Int, year: Int? = null) =
        Song("$id", "Title $id", listOf(Artist("$artist", "Artist $artist")), year = year)

    @Test
    fun largestEligibleGroupUsesEveryPossibleTrack() {
        val random = Random(42)
        repeat(300) {
            val tracks = List(random.nextInt(1, 50)) { song(it, random.nextInt(4)) }
            val largest = tracks.groupingBy { it.artists.first().id }.eachCount().values.max()
            val ordered = queue(tracks + tracks.first(), random)
            assertEquals(minOf(tracks.size, 2 * (tracks.size - largest) + 1), ordered.size)
            assertEquals(ordered.size, ordered.distinct().size)
            assertTrue(ordered.zipWithNext().all { (a,b) -> a.artists.first().id != b.artists.first().id })
        }
        assertEquals(1, queue(List(10) { song(it, 1) }).size)
        assertTrue(queue(emptyList()).isEmpty())
    }

    @Test
    fun wheelExcludesBothPreviousOutcomesAndUnknownDates() {
        val random = Random(83)
        var previous: Round? = null
        repeat(500) {
            val track = song(it, it, if (it % 3 == 0) 1998 else null)
            val round = Round.draw(track, previous, random)
            assertNotEquals(previous?.category, round.category)
            assertNotEquals(previous?.shade, round.shade)
            if (track.year == null) assertTrue(round.category in listOf(Category.Artist, Category.Song))
            previous = round
        }
    }

    @Test
    fun decadesAndCredits() {
        assertEquals("1990s", Category.Decade.answer(song(1, 1, 1999)))
        assertEquals("2000s", Category.Decade.answer(song(1, 1, 2000)))
        assertEquals("2000s", Category.Decade.answer(song(1, 1, 2009)))
        assertEquals("2010s", Category.Decade.answer(song(1, 1, 2010)))
        val duet = song(1,1).copy(artists = listOf(Artist("a","One"), Artist("b","Two")))
        assertEquals("One, Two", Category.Artist.answer(duet))
    }

    @Test
    fun yearAndDecadeUseTheFirstReleaseDateWhenAvailable() {
        val track = song(1, 1, 2001).copy(recording = Recording("recording", "1982-11-30"))
        assertEquals("1982", Category.Year.answer(track))
        assertEquals("1980s", Category.Decade.answer(track))
        assertEquals(2001, track.copy(recording = Recording("recording")).releaseYear)
        assertEquals(listOf(Category.Year), Round.eligible(track.copy(year = null), setOf(Category.Year)))
    }

    @Test
    fun aRemasterUsesTheOriginalReleaseInYearAndDecadeAnswers() {
        val recording = Recording("remaster", "2015-11-06", OriginalRelease("original", "1963-11-29"))
        val track = song(1, 1, 2015).copy(recording = recording)
        assertEquals("1963", Category.Year.answer(track))
        assertEquals("1960s", Category.Decade.answer(track))
    }

    @Test
    fun orderedDraftUsesProviderAndTrackIdentity() {
        val track = song(1,1)
        val alternate = track.copy(provider = "another")
        val album = listOf(track.copy(title = "Other title"), song(2,2), alternate)
        val draft = Draft().adding(listOf(track)).adding(album)
        assertEquals(listOf(track, song(2,2), alternate), draft.tracks)
        assertEquals(listOf(song(2,2), alternate), draft.without(track).tracks)
    }
}
