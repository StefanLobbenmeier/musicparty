package de.musicparty

private const val BatchSize = 50

internal class BingoQueue(tracks: List<Song>, providerId: String) {
    private val pending = tracks.filter { it.provider == providerId }.distinctBy { it.key }.let { candidates ->
        val ordered = queue(candidates)
        val orderedKeys = ordered.mapTo(mutableSetOf()) { it.key }
        // Keep surplus tracks in case an earlier song by the same artist is unavailable.
        ordered + candidates.filterNot { it.key in orderedKeys }.shuffled()
    }
    private val ready = mutableListOf<Song>()
    private val resolvedKeys = mutableSetOf<String>()
    private var checked = 0

    val hasRemaining get() = ready.isNotEmpty() || checked < pending.size

    fun hasNext(previous: Song?, accepts: (Song) -> Boolean = { true }) =
        ready.any { it.canFollow(previous) && accepts(it) } || pending.subList(checked, pending.size).any { it.canFollow(previous) }

    suspend fun next(
        previous: Song?,
        resolve: suspend (List<String>) -> List<Song>,
        accepts: (Song) -> Boolean = { true },
    ): Song? {
        ready.removeAll { !accepts(it) }
        while (hasNext(previous, accepts)) {
            val next = ready.indexOfFirst { it.canFollow(previous) }
            if (next >= 0) return ready.removeAt(next)

            val end = minOf(checked + BatchSize, pending.size)
            val available = resolve(pending.subList(checked, end).map { it.id })
            ready += available.filter { accepts(it) && resolvedKeys.add(it.key) }
            checked = end
        }
        return null
    }

    private fun Song.canFollow(previous: Song?) =
        previous == null || artists.first().id != previous.artists.first().id
}
