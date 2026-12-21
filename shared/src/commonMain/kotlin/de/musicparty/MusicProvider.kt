package de.musicparty

import kotlinx.coroutines.flow.StateFlow

interface MusicProvider {
    val id: String
    val name: String
    val connection: StateFlow<ProviderConnection>
    val playback: StateFlow<PlaybackStatus>
    val exampleTrackId: String? get() = null

    fun acceptsTrackId(trackId: String): Boolean
    fun signIn(returnTo: AppRoute)
    fun signOut()
    suspend fun randomTrack(excluding: String?): String
    fun preparePlayback()
    suspend fun play(trackId: String)
    fun activatePlayback()
    fun pause()
    fun stop()
}

sealed interface ProviderConnection {
    data object Connecting : ProviderConnection
    data object Connected : ProviderConnection
    data class SignedOut(val message: String? = null) : ProviderConnection
}

sealed interface PlaybackStatus {
    data object Idle : PlaybackStatus
    data object Starting : PlaybackStatus
    data class Playing(val title: String) : PlaybackStatus
    data class Paused(val title: String) : PlaybackStatus
    data object AutoplayBlocked : PlaybackStatus
    data class Failed(val message: String) : PlaybackStatus
}
