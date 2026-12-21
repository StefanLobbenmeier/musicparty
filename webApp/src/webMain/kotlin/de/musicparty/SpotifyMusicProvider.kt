package de.musicparty

import com.adamratzman.spotify.SpotifyClientApi
import com.adamratzman.spotify.SpotifyException
import com.adamratzman.spotify.SpotifyScope
import com.adamratzman.spotify.getSpotifyAuthorizationState
import com.adamratzman.spotify.getSpotifyPkceAuthorizationUrl
import com.adamratzman.spotify.getSpotifyPkceCodeChallenge
import com.adamratzman.spotify.getSpotifyPkceCodeVerifier
import com.adamratzman.spotify.models.PlayableUri
import com.adamratzman.spotify.models.Token
import com.adamratzman.spotify.spotifyClientPkceApi
import js.string.JsStrings.toKotlinString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import web.location.location
import web.storage.sessionStorage
import web.url.URLSearchParams
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.toJsString

@OptIn(ExperimentalWasmJsInterop::class)
internal class SpotifyMusicProvider(
    private val redirectUri: String,
    private val scope: CoroutineScope,
) : MusicProvider {
    override val id = "spotify"
    override val name = "Spotify"
    private val mutablePosition = MutableStateFlow(0)
    override val position = mutablePosition.asStateFlow()

    private val tokenKey = "musicparty.spotify.token@$redirectUri"
    private val loginKey = "musicparty.spotify.login@$redirectUri"

    private val mutableConnection = MutableStateFlow<ProviderConnection>(ProviderConnection.Connecting)
    override val connection = mutableConnection.asStateFlow()
    private val mutablePlayback = MutableStateFlow<PlaybackStatus>(PlaybackStatus.Idle)
    override val playback = mutablePlayback.asStateFlow()

    private var api: SpotifyClientApi? = null
    private var player: MusicPartySpotifyPlayer? = null
    private var readyDevice: CompletableDeferred<String>? = null
    private var playbackRequest: PlaybackRequest? = null

    private class PlaybackRequest(val uri: String)

    override fun acceptsTrackId(trackId: String): Boolean = TRACK_ID.matches(trackId)

    override fun signIn(returnTo: AppRoute) {
        try {
            val verifier = getSpotifyPkceCodeVerifier()
            val state = getSpotifyAuthorizationState()
            val attempt = URLSearchParams().apply {
                set("clientId", CLIENT_ID)
                set("verifier", verifier)
                set("state", state)
                set("returnTo", returnTo.path)
            }
            sessionStorage.setItem(loginKey, attempt.toString())
            location.assign(
                getSpotifyPkceAuthorizationUrl(
                    *SCOPES,
                    clientId = CLIENT_ID,
                    redirectUri = redirectUri,
                    codeChallenge = getSpotifyPkceCodeChallenge(verifier),
                    state = state,
                ),
            )
        } catch (_: Exception) {
            mutableConnection.value = ProviderConnection.SignedOut("Could not open Spotify sign-in. Try again.")
        }
    }

    suspend fun completeSignIn(callback: URLSearchParams): AppRoute? {
        val attempt = sessionStorage.getItem(loginKey)?.let(::URLSearchParams)
        sessionStorage.removeItem(loginKey)
        val state = attempt?.value("state")
        val clientId = attempt?.value("clientId")
        val verifier = attempt?.value("verifier")
        if (state == null || state != callback.value("state") || clientId != CLIENT_ID || verifier == null) {
            mutableConnection.value = ProviderConnection.SignedOut("This sign-in attempt expired. Connect to Spotify again.")
            return null
        }

        val returnTo = attempt.value("returnTo")?.let(AppRoute::fromPath)
            ?.takeIf { it == AppRoute.Home || (it is AppRoute.Play && it.providerId == id && acceptsTrackId(it.trackId)) }
        val code = callback.value("code")
        val error = callback.value("error")
        if (error != null || code.isNullOrBlank()) {
            mutableConnection.value = ProviderConnection.SignedOut(
                if (error == "access_denied") "Spotify sign-in was declined."
                else "Spotify could not complete sign-in. Try again.",
            )
            return returnTo
        }

        try {
            val client = spotifyClientPkceApi(clientId, redirectUri, code, verifier) {
                onTokenRefresh = { if (api === it) storeToken(it.token) }
            }.build()
            storeToken(client.token)
            api = client
            mutableConnection.value = ProviderConnection.Connected
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutableConnection.value = ProviderConnection.SignedOut("Spotify sign-in failed. Check your app settings and try again.")
        }
        return returnTo
    }

    suspend fun restoreSession() {
        val session = sessionStorage.getItem(tokenKey)?.let(::URLSearchParams)
        val clientId = session?.value("clientId")
        val storedToken = session?.value("token")
        if (clientId != CLIENT_ID || storedToken == null) {
            clearSession()
            return
        }

        if (api != null) return

        try {
            val token = Json.decodeFromString(Token.serializer(), storedToken)
            api = spotifyClientPkceApi(clientId, redirectUri, token) {
                onTokenRefresh = { if (api === it) storeToken(it.token) }
            }.build()
            mutableConnection.value = ProviderConnection.Connected
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            clearSession("Your Spotify session could not be restored. Connect again.")
        }
    }

    override fun signOut() = clearSession()

    suspend fun accessToken(): String {
        val client = checkNotNull(api)
        try {
            return (if (client.token.shouldRefresh()) client.refreshToken() else client.token).accessToken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error(handleSpotifyError(e, "Could not refresh Spotify. Try again."))
        }
    }

    fun expired(token: String): String {
        val message = "Your Spotify session expired. Connect again."
        if (api?.token?.accessToken == token) clearSession(message)
        return message
    }

    override suspend fun play(trackId: String) {
        require(acceptsTrackId(trackId))
        val client = api ?: return
        val uri = "spotify:track:$trackId"
        val retryPausedTrack = uri == playbackRequest?.uri && playback.value is PlaybackStatus.Paused
        if (!retryPausedTrack) mutablePosition.value = 0
        val request = PlaybackRequest(uri)
        playbackRequest = request
        mutablePlayback.value = PlaybackStatus.Starting
        try {
            if (retryPausedTrack) {
                player?.resume()
            } else {
                startPlayback(client, request)
            }

            if (playbackRequest !== request) return
            val started = withTimeoutOrNull(12_000) { playback.first { it != PlaybackStatus.Starting } }
            if (started == null && playbackRequest === request) {
                mutablePlayback.value = PlaybackStatus.Failed("Spotify did not confirm playback. Try playing again.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (playbackRequest === request && playback.value !is PlaybackStatus.Failed) {
                mutablePlayback.value = PlaybackStatus.Failed(handleSpotifyError(e, "Spotify could not play this track."))
            }
        }
    }

    private suspend fun startPlayback(client: SpotifyClientApi, request: PlaybackRequest) {
        val tracks = listOf(PlayableUri(request.uri))
        val context = currentCoroutineContext()
        for (connectionAttempt in 0..1) {
            val device = readyDevice ?: connectPlayer(client)
            val deviceId = withTimeoutOrNull(20_000) { device.await() }
            if (playbackRequest !== request || readyDevice !== device) return
            if (deviceId == null) {
                playerFailed(device, "Spotify's browser player did not connect. Try again.")
                return
            }

            for (playAttempt in 0..1) {
                try {
                    client.player.startPlayback(playableUrisToPlay = tracks, deviceId = deviceId)
                    return
                } catch (e: SpotifyException.BadRequestException) {
                    context.ensureActive()
                    if (playbackRequest !== request || readyDevice !== device) return
                    if (e.statusCode != 404) throw e
                    if (playAttempt == 1) {
                        disconnectPlayer()
                        if (connectionAttempt == 1) throw e
                    } else {
                        // Spotify Connect can take a moment to register a newly ready browser device.
                        delay(750)
                        if (playbackRequest !== request || readyDevice !== device) return
                    }
                }
            }
        }
    }

    override fun preparePlayback() {
        val client = api ?: return
        if (readyDevice == null) connectPlayer(client)
    }

    override fun activatePlayback() {
        player?.activate()
    }

    override fun pause() {
        player?.pause()
    }

    override fun stop() {
        mutablePosition.value = 0
        playbackRequest = null
        disconnectPlayer()
        mutablePlayback.value = PlaybackStatus.Idle
    }

    private fun connectPlayer(client: SpotifyClientApi): CompletableDeferred<String> {
        val ready = CompletableDeferred<String>()
        readyDevice = ready
        player = MusicPartySpotifyPlayer(
            requestToken = { send ->
                scope.launch {
                    try {
                        val token = if (client.token.shouldRefresh()) client.refreshToken() else client.token
                        if (api === client && readyDevice === ready) send(token.accessToken)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (api === client && readyDevice === ready) {
                            playerFailed(ready, handleSpotifyError(e, "Could not refresh the Spotify player session."))
                        }
                    }
                }
            },
            onStatus = { event, detail ->
                if (readyDevice === ready) {
                    when (event) {
                        "ready" -> ready.complete(detail)
                        "autoplay_failed" -> mutablePlayback.value = PlaybackStatus.AutoplayBlocked
                        "player_unavailable" -> playerFailed(ready, detail)
                        "playback_error" -> mutablePlayback.value = PlaybackStatus.Failed(detail)
                    }
                }
            },
            onTrack = { uri, title, paused, position ->
                if (readyDevice === ready && uri == playbackRequest?.uri) {
                    if (position >= 0 && (!paused || playback.value is PlaybackStatus.Playing)) {
                        mutablePosition.value = position
                    }
                    if (!paused) {
                        mutablePlayback.value = PlaybackStatus.Playing(title)
                    } else if (playback.value is PlaybackStatus.Playing) {
                        mutablePlayback.value = PlaybackStatus.Paused(title)
                    }
                }
            },
        )
        return ready
    }

    private fun playerFailed(ready: CompletableDeferred<String>, message: String) {
        disconnectPlayer()
        mutablePlayback.value = PlaybackStatus.Failed(message)
        ready.completeExceptionally(IllegalStateException(message))
    }

    private fun disconnectPlayer() {
        val previous = player
        readyDevice = null
        player = null
        previous?.disconnect()
    }

    private fun storeToken(token: Token) {
        val session = URLSearchParams().apply {
            set("clientId", CLIENT_ID)
            set("token", Json.encodeToString(Token.serializer(), token))
        }
        sessionStorage.setItem(tokenKey, session.toString())
    }

    private fun clearSession(message: String? = null) {
        stop()
        api = null
        sessionStorage.removeItem(tokenKey)
        sessionStorage.removeItem(loginKey)
        mutableConnection.value = ProviderConnection.SignedOut(message)
    }

    private fun handleSpotifyError(error: Exception, fallback: String): String {
        if (error is SpotifyException.ReAuthenticationNeededException ||
            (error is SpotifyException.BadRequestException && error.statusCode == 401)
        ) {
            val message = "Your Spotify session expired. Connect again."
            clearSession(message)
            return message
        }
        return when ((error as? SpotifyException.BadRequestException)?.statusCode) {
            403 -> "Spotify denied access. Check your Premium subscription and app user access."
            404 -> "Spotify could not find this track or the browser player. Try again."
            429 -> "Spotify is temporarily limiting requests. Try again shortly."
            else -> fallback
        }
    }

    private companion object {
        const val CLIENT_ID = "03d28779053a402ebd2b876d3339d6db"
        val TRACK_ID = Regex("[A-Za-z0-9]{22}")
        val SCOPES = arrayOf(
            SpotifyScope.Streaming,
            SpotifyScope.PlaylistReadPrivate,
            SpotifyScope.PlaylistReadCollaborative,
            SpotifyScope.UserModifyPlaybackState,
            SpotifyScope.UserReadPrivate,
            SpotifyScope.UserReadEmail,
        )
    }
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun URLSearchParams.value(key: String): String? = get(key.toJsString())?.toKotlinString()

private external class MusicPartySpotifyPlayer(
    requestToken: ((String) -> Unit) -> Unit,
    onStatus: (String, String) -> Unit,
    onTrack: (String, String, Boolean, Int) -> Unit,
) {
    fun activate()
    fun pause()
    fun resume()
    fun disconnect()
}
