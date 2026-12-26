package de.musicparty

import com.adamratzman.spotify.SpotifyClientApi
import com.adamratzman.spotify.SpotifyException
import com.adamratzman.spotify.SpotifyScope
import com.adamratzman.spotify.getSpotifyAuthorizationState
import com.adamratzman.spotify.getSpotifyPkceAuthorizationUrl
import com.adamratzman.spotify.getSpotifyPkceCodeChallenge
import com.adamratzman.spotify.getSpotifyPkceCodeVerifier
import com.adamratzman.spotify.models.PlayableUri
import com.adamratzman.spotify.models.SpotifyRatelimitedException
import com.adamratzman.spotify.models.Token
import com.adamratzman.spotify.spotifyClientPkceApi
import js.string.JsStrings.toKotlinString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import web.location.location
import web.storage.localStorage
import web.storage.sessionStorage
import web.url.URLSearchParams
import kotlin.coroutines.resume
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.toJsString

@OptIn(ExperimentalWasmJsInterop::class)
internal class SpotifyMusicProvider(
    private val redirectUri: String,
    private val scope: CoroutineScope,
) : MusicProvider, PlaybackDevices {
    private val browser = PlaybackDevice(musicPartySpotifyBrowserDeviceId(), "This device", DeviceKind.Computer)
    private val browserPlayerName = "Music Party (${browser.id})"
    private val selected = MutableStateFlow(browser)
    override val output = selected.asStateFlow()
    private val commands = Mutex()
    private val tokenRefresh = Mutex()
    private var monitor: Job? = null
    private var spotifyDeviceId: String? = null
    private val remoteId get() = selected.value.takeUnless { it == browser }?.id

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
    private var browserPlaybackFailed = false
    private var playbackRequest: PlaybackRequest? = null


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
        } catch (e: Exception) {
            reportException("spotify.sign_in", e)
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
            startSession(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportSpotifyError("spotify.complete_sign_in", e)
            mutableConnection.value = ProviderConnection.SignedOut("Spotify sign-in failed. Check your app settings and try again.")
        }
        return returnTo
    }

    suspend fun restoreSession() {
        if (api != null) return

        try {
            val saved = runCatching { localStorage.getItem(tokenKey) }
                .onFailure { reportException("spotify.read_local_session", it) }.getOrNull()
            val session = (saved ?: sessionStorage.getItem(tokenKey))?.let(::URLSearchParams)
            val clientId = session?.value("clientId")
            val storedToken = session?.value("token")
            if (clientId != CLIENT_ID || storedToken == null) {
                mutableConnection.value = ProviderConnection.SignedOut()
                return
            }

            val token = Json.decodeFromString(Token.serializer(), storedToken)
            if (token.scopes?.contains(SpotifyScope.UserReadPlaybackState) == false) {
                clearSession("Connect again to enable playback device selection.")
                return
            }
            val client = spotifyClientPkceApi(clientId, redirectUri, token) {
                onTokenRefresh = { if (api === it) storeToken(it.token) }
            }.build()
            if (saved == null) storeToken(client.token)
            startSession(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportSpotifyError("spotify.restore_session", e)
            clearSession("Your Spotify session could not be restored. Connect again.")
        }
    }

    override fun signOut() = clearSession()

    private fun startSession(client: SpotifyClientApi) {
        if (api != null) return
        api = client
        connectPlayer(client)
        mutableConnection.value = ProviderConnection.Connected
    }

    suspend fun accessToken(): String {
        val client = checkNotNull(api)
        try {
            return currentAccessToken(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportSpotifyError("spotify.refresh_token", e)
            error(handleSpotifyError(e, "Could not refresh Spotify. Try again."))
        }
    }

    fun expired(token: String): String {
        val message = "Your Spotify session expired. Connect again."
        if (api?.token?.accessToken == token) clearSession(message)
        return message
    }

    override suspend fun availableDevices(): List<PlaybackDevice> {
        val client = checkNotNull(api)
        try {
            return playbackDevices(client.player.getDevices(), browser, browserPlayerName, spotifyDeviceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportSpotifyError("spotify.list_devices", e)
            error(handleSpotifyError(e, "Could not load playback devices. Try again."))
        }
    }

    override suspend fun switchTo(device: PlaybackDevice) {
        val client = checkNotNull(api)
        val request = playbackRequest ?: return
        if (device == browser) {
            player?.connect()
            player?.activate()
        }
        // Finish a sent transfer even if the sheet closes. Stop must target the resulting device.
        withContext(NonCancellable) {
            commands.withLock {
                if (playbackRequest !== request || selected.value == device) return@withLock
                val playing = playback.value is PlaybackStatus.Playing
                val paused = playback.value is PlaybackStatus.Paused
                if (playback.value is PlaybackStatus.Failed || playback.value == PlaybackStatus.AutoplayBlocked) {
                    // There is no confirmed playback to transfer. Route the next Play to this output.
                    monitor?.cancel()
                    selected.value = device
                    return@withLock
                }
                check(playing || paused) { "Wait for playback to start, then try again." }
                val target = if (device == browser) {
                    val ready = checkNotNull(readyDevice)
                    withTimeoutOrNull(12_000) { ready.await() } ?: run {
                        reportPlaybackFailure("spotify.transfer.browser_ready_timeout")
                        error("Browser player unavailable. Try again.")
                    }
                } else device.id
                if (playbackRequest !== request) return@withLock
                try {
                    client.player.transferPlayback(target, play = playing)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportSpotifyError("spotify.transfer", e, request)
                    error(handleSpotifyError(e, "Could not switch devices. Refresh and try again."))
                }
                request.remoteTarget = device.takeUnless { it == browser }?.id
                request.browserTarget = target.takeIf { device == browser }
                if (api !== client) return@withLock
                selected.value = device
                monitor?.cancel()
                if (playbackRequest === request) {
                    mutablePlayback.value = if (playing) PlaybackStatus.Playing("") else PlaybackStatus.Paused("")
                    if (device != browser) watchRemote(client, request, target)
                }
            }
        }
    }

    // The Web Playback SDK reports only this browser. Reconcile the remote clock with
    // Spotify Connect, interpolating briefly between samples while playback is confirmed.
    private fun watchRemote(client: SpotifyClientApi, request: PlaybackRequest, target: String) {
        monitor?.cancel()
        monitor = scope.launch {
            var missed = 0
            try {
                while (playbackRequest === request && remoteId == target) {
                    val state = client.player.getCurrentContext()
                    currentCoroutineContext().ensureActive()
                    val track = state?.item?.asTrack
                    if (track == null || !request.matches(state.device.id, track.id, track.linkedTrack?.id)) {
                        // Spotify can return the previous device briefly after a transfer.
                        if (++missed >= 5) {
                            reportPlaybackFailure("spotify.remote_state_mismatch")
                            if (state != null) request.remoteTarget = null
                            mutablePlayback.value = PlaybackStatus.Failed("Playback changed or the device went offline.")
                            return@launch
                        }
                        delay(600)
                        continue
                    }
                    missed = 0
                    val position = state.progressMs ?: mutablePosition.value
                    mutablePosition.value = position
                    mutablePlayback.value = if (state.isPlaying) PlaybackStatus.Playing(track.name)
                        else PlaybackStatus.Paused(track.name)
                    repeat(8) { tick ->
                        delay(250)
                        if (state.isPlaying) mutablePosition.value = minOf(track.durationMs, position + (tick + 1) * 250)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportSpotifyError("spotify.remote_state", e, request)
                if (playbackRequest === request) {
                    mutablePlayback.value = PlaybackStatus.Failed(handleSpotifyError(e, "Could not reach the playback device."))
                }
            }
        }
    }

    override suspend fun play(trackId: String, secretPlayback: Boolean) {
        require(acceptsTrackId(trackId))
        val client = api ?: return
        val uri = "spotify:track:$trackId"
        val previous = playbackRequest
        val retryPausedTrack = uri == previous?.uri && playback.value is PlaybackStatus.Paused
        if (!retryPausedTrack) mutablePosition.value = 0
        monitor?.cancel()
        val request = PlaybackRequest(uri, secretPlayback).apply {
            remoteTarget = previous?.remoteTarget
            browserTarget = previous?.browserTarget
        }
        playbackRequest = request
        playbackBreadcrumb(if (retryPausedTrack) "Resume requested" else "Playback requested")
        mutablePlayback.value = PlaybackStatus.Starting
        try {
            commands.withLock {
                if (playbackRequest !== request) return
                val target = remoteId
                if (target != null) {
                    withContext(NonCancellable) {
                        if (retryPausedTrack) client.player.resume(deviceId = target)
                        else client.player.startPlayback(playableUrisToPlay = listOf(PlayableUri(uri)), deviceId = target)
                        request.remoteTarget = target
                        request.browserTarget = null
                    }
                    if (playbackRequest === request) watchRemote(client, request, target)
                } else {
                    startBrowserPlayback(client, request, retryPausedTrack)
                }
            }

            if (playbackRequest !== request) return
            val started = withTimeoutOrNull(12_000) { playback.first { it != PlaybackStatus.Starting } }
            if (started == null && playbackRequest === request) {
                reportPlaybackFailure("spotify.playback_confirmation_timeout")
                mutablePlayback.value = PlaybackStatus.Failed("Spotify did not confirm playback. Try playing again.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Browser player failures are already reported by the SDK callback.
            if (e !is BrowserPlayerFailure) reportSpotifyError("spotify.play", e, request)
            if (playbackRequest === request && playback.value !is PlaybackStatus.Failed) {
                mutablePlayback.value = PlaybackStatus.Failed(handleSpotifyError(e, "Spotify could not play this track."))
            }
        }
    }

    private suspend fun startBrowserPlayback(client: SpotifyClientApi, request: PlaybackRequest, resume: Boolean) {
        val tracks = listOf(PlayableUri(request.uri))
        val context = currentCoroutineContext()
        val recoveringFromPlaybackError = browserPlaybackFailed
        val resumePosition = mutablePosition.value.toLong().takeIf { resume }
        for (registration in 0..1) {
            if (playbackRequest !== request) return
            val reregister = recoveringFromPlaybackError || registration == 1
            if (reregister) {
                playbackBreadcrumb("Registering the Spotify browser player again")
                browserPlaybackFailed = false
                spotifyDeviceId = null
                readyDevice = CompletableDeferred()
                checkNotNull(player).reconnect()
            } else {
                player?.connect()
            }

            val device = checkNotNull(readyDevice)
            val deviceId = withTimeoutOrNull(20_000) { device.await() }
            if (playbackRequest !== request || readyDevice !== device) return
            if (deviceId == null) {
                reportPlaybackFailure("spotify.browser_ready_timeout")
                mutablePlayback.value = PlaybackStatus.Failed("Spotify's browser player did not connect. Try again.")
                return
            }

            for (attempt in 0..1) {
                if (playbackRequest !== request || readyDevice !== device) return
                val previousTarget = request.browserTarget
                try {
                    // Finish any sent command so a queued stop can pause its actual target.
                    withContext(NonCancellable) {
                        request.browserTarget = deviceId
                        try {
                            if (resume && !reregister && previousTarget == deviceId) {
                                client.player.resume(deviceId = deviceId)
                            } else {
                                client.player.startPlayback(
                                    playableUrisToPlay = tracks,
                                    deviceId = deviceId,
                                    positionMs = resumePosition,
                                )
                            }
                        } catch (e: SpotifyException.BadRequestException) {
                            if (e.statusCode == 404) request.browserTarget = previousTarget
                            throw e
                        }
                        request.remoteTarget = null
                    }
                    return
                } catch (e: SpotifyException.BadRequestException) {
                    context.ensureActive()
                    if (playbackRequest !== request || readyDevice !== device) return
                    if (e.statusCode != 404) throw e
                    playbackBreadcrumb("Spotify returned 404 for the browser player")
                    if (attempt == 0) {
                        // Spotify Connect can take a moment to register a newly ready browser device.
                        delay(750)
                    } else {
                        if (registration == 1 || recoveringFromPlaybackError) throw e
                        break
                    }
                }
            }
        }
    }

    override fun preparePlayback() {
        if (remoteId == null) player?.connect()
    }

    override fun activatePlayback() {
        if (remoteId == null) player?.activate()
    }

    override fun pause() {
        val target = remoteId
        if (target == null) {
            player?.pause(null)
            return
        }
        val client = api ?: return
        val request = playbackRequest ?: return
        scope.launch {
            commands.withLock {
                if (playbackRequest !== request || remoteId != target) return@withLock
                try {
                    client.player.pause(target)
                    if (playbackRequest === request) {
                        mutablePlayback.value = PlaybackStatus.Paused("")
                        watchRemote(client, request, target)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportSpotifyError("spotify.pause", e, request)
                    if (playbackRequest === request) {
                        mutablePlayback.value = PlaybackStatus.Failed(handleSpotifyError(e, "Could not pause playback."))
                    }
                }
            }
        }
    }

    override fun stop() {
        val client = api
        val request = playbackRequest
        val browserPlayer = player
        val status = playback.value
        monitor?.cancel()
        mutablePosition.value = 0
        playbackRequest = null
        mutablePlayback.value = PlaybackStatus.Idle

        if (request == null || client == null) return

        // Queue the pause before the next screen or round can send its start command.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            commands.withLock {
                val remoteTarget = request.remoteTarget
                val target = remoteTarget ?: request.browserTarget?.takeIf {
                    status !is PlaybackStatus.Paused && api === client
                } ?: return@withLock
                val paused = try {
                    if (remoteTarget != null) {
                        client.player.pause(target)
                        true
                    } else {
                        withTimeoutOrNull(3_000) {
                            client.player.pause(target)
                            true
                        } ?: false
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val output = if (remoteTarget == null) "browser" else "remote"
                    reportSpotifyError("spotify.stop", e, request, output = output)
                    if (remoteTarget != null && remoteId == remoteTarget && api === client) selected.value = browser
                    false
                }
                if (!paused && remoteTarget == null && browserPlayer != null && player === browserPlayer) {
                    withTimeoutOrNull(3_000) {
                        suspendCancellableCoroutine<Unit> { done -> browserPlayer.pause { done.resume(Unit) } }
                    }
                }
            }
        }
    }

    private fun connectPlayer(client: SpotifyClientApi) {
        readyDevice = CompletableDeferred()
        var sdkToken: String? = null
        playbackBreadcrumb("Connecting Spotify browser player")
        player = MusicPartySpotifyPlayer(
            name = browserPlayerName,
            requestToken = { refresh, send ->
                scope.launch {
                    try {
                        val token = currentAccessToken(client, rejectedToken = sdkToken.takeIf { refresh })
                        if (api === client) {
                            sdkToken = token
                            send(token)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportSpotifyError("spotify.sdk.refresh_token", e, output = "browser")
                        if (api === client) {
                            val message = handleSpotifyError(e, "Could not refresh the Spotify player session.")
                            if (api === client) playerFailed(message)
                        }
                    }
                }
            },
            onStatus = { event, detail ->
                if (api === client) {
                    when (event) {
                        "ready" -> {
                            playbackBreadcrumb("Spotify browser player ready")
                            if (spotifyDeviceId != detail) {
                                spotifyDeviceId = detail
                                val ready = checkNotNull(readyDevice)
                                if (!ready.complete(detail)) readyDevice = CompletableDeferred(detail)
                            }
                        }
                        "player_reconnecting" -> {
                            playbackBreadcrumb("Retrying Spotify browser authentication")
                            spotifyDeviceId = null
                            if (readyDevice?.isCompleted == true) readyDevice = CompletableDeferred()
                        }
                        "player_unavailable" -> playerFailed(detail)
                        "autoplay_failed" -> if (remoteId == null && playbackRequest != null) {
                            playbackBreadcrumb("Spotify browser autoplay blocked")
                            mutablePlayback.value = PlaybackStatus.AutoplayBlocked
                        }
                        "playback_error" -> {
                            browserPlaybackFailed = true
                            if (remoteId == null && playbackRequest != null) {
                                mutablePlayback.value = PlaybackStatus.Failed(detail)
                            }
                        }
                        "pause_error" -> if (remoteId == null && playbackRequest != null) {
                            mutablePlayback.value = PlaybackStatus.Failed(detail)
                        }
                    }
                }
            },
            onError = { operation, type, stack ->
                MusicPartyTelemetry.capture("spotify.sdk.$operation", type, stack, 0, "browser", playbackMode(playbackRequest), "", "")
            },
            onTrack = { uri, title, paused, position ->
                val request = playbackRequest
                val state = playback.value
                if (api === client && remoteId == null && request != null && uri == request.uri &&
                    spotifyDeviceId != null && spotifyDeviceId == request.browserTarget &&
                    !(browserPlaybackFailed && state is PlaybackStatus.Failed) && state != PlaybackStatus.AutoplayBlocked
                ) {
                    if (position >= 0 && (!paused || state is PlaybackStatus.Playing)) {
                        mutablePosition.value = position
                    }
                    if (!paused) {
                        if (state == PlaybackStatus.Starting) playbackBreadcrumb("Spotify browser playback confirmed")
                        mutablePlayback.value = PlaybackStatus.Playing(title)
                    } else if (state is PlaybackStatus.Playing) {
                        mutablePlayback.value = PlaybackStatus.Paused(title)
                    }
                }
            },
        )
    }

    private fun playerFailed(message: String) {
        val ready = readyDevice
        spotifyDeviceId = null
        readyDevice = CompletableDeferred()
        if (remoteId == null && playbackRequest != null) mutablePlayback.value = PlaybackStatus.Failed(message)
        ready?.completeExceptionally(BrowserPlayerFailure(message))
    }

    private fun disconnectPlayer() {
        val previous = player
        browserPlaybackFailed = false
        spotifyDeviceId = null
        readyDevice?.cancel()
        readyDevice = null
        player = null
        previous?.disconnect()
    }

    private suspend fun currentAccessToken(client: SpotifyClientApi, rejectedToken: String? = null): String =
        tokenRefresh.withLock {
            val token = client.token
            if (token.shouldRefresh() || token.accessToken == rejectedToken) client.refreshToken()
            client.token.accessToken
        }

    private fun storeToken(token: Token) {
        val session = URLSearchParams().apply {
            set("clientId", CLIENT_ID)
            set("token", Json.encodeToString(Token.serializer(), token))
        }
        val saved = session.toString()
        val stored = runCatching { localStorage.setItem(tokenKey, saved) }
        stored.onFailure { reportException("spotify.write_local_session", it) }
        if (stored.isSuccess) {
            sessionStorage.removeItem(tokenKey)
        } else {
            sessionStorage.setItem(tokenKey, saved)
        }
    }

    private fun clearSession(message: String? = null) {
        stop()
        disconnectPlayer()
        selected.value = browser
        api = null
        mutableConnection.value = ProviderConnection.SignedOut(message)
        try {
            localStorage.removeItem(tokenKey)
        } catch (e: Exception) {
            reportException("spotify.clear_local_session", e)
        }
        try {
            sessionStorage.removeItem(tokenKey)
            sessionStorage.removeItem(loginKey)
        } catch (e: Exception) {
            reportException("spotify.clear_tab_session", e)
        }
    }

    private fun playbackMode(request: PlaybackRequest?): String = when (request?.secretPlayback) {
        true -> "secret"
        false -> "player"
        null -> ""
    }

    private fun playbackOutput() = if (remoteId == null) "browser" else "remote"

    private fun playbackBreadcrumb(message: String) {
        MusicPartyTelemetry.breadcrumb(message, playbackOutput(), playbackMode(playbackRequest))
    }

    private fun reportPlaybackFailure(operation: String) {
        reportException(operation, IllegalStateException(), output = playbackOutput(), mode = playbackMode(playbackRequest))
    }

    private fun reportSpotifyError(
        operation: String,
        error: Exception,
        request: PlaybackRequest? = playbackRequest,
        output: String = playbackOutput(),
    ) {
        val status = when (error) {
            is SpotifyException.BadRequestException -> error.statusCode
            is SpotifyException.ReAuthenticationNeededException -> error.statusCode
            is SpotifyRatelimitedException -> 429
            else -> null
        }
        val diagnostics = spotifyErrorDiagnostics(error)
        reportException(
            operation, error, status, output, playbackMode(request),
            spotifyReason = (diagnostics?.reason ?: diagnostics?.message).orEmpty(),
            spotifyMessage = diagnostics?.message.orEmpty(),
        )
    }

    private class BrowserPlayerFailure(message: String) : IllegalStateException(message)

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
            SpotifyScope.UserReadPlaybackState,
            SpotifyScope.UserReadPrivate,
            SpotifyScope.UserReadEmail,
        )
    }
}

private val spotifyReasonCode = Regex("[A-Z]{2,20}(?:_[A-Z0-9]+)*|[a-z]+(?:_[a-z0-9]+)+")
private val spotifyErrorMessages = listOf(
    "Premium required",
    "Player command failed: Premium required",
    "Player command failed: Restriction violated",
    "Player command failed: No active device found",
    "Player command failed: Device not found",
    "Player command failed: Track not playable",
    "Player command failed: Cannot play track",
    "No active device found",
    "Device not found",
    "Track not found",
    "Insufficient client scope",
    "The access token expired",
    "Invalid access token",
    "API rate limit exceeded",
)

internal data class SpotifyErrorDiagnostics(val reason: String?, val message: String?)

internal fun spotifyErrorDiagnostics(error: Throwable): SpotifyErrorDiagnostics? {
    val response = when (error) {
        is SpotifyException.BadRequestException -> error
        is SpotifyException.ReAuthenticationNeededException -> error.cause as? SpotifyException.BadRequestException
        else -> null
    } ?: return null
    val status = response.statusCode ?: return null
    val reason = response.reason?.substringBefore(" URL: ")?.trim()
    val safeReason = reason?.takeIf { it.length <= 64 && spotifyReasonCode.matches(it) }

    // The dependency can include credentials, full URLs, or raw bodies in its exception message.
    // Keep only recognized Spotify messages, even when a reason code is present.
    val prefix = "Received Status Code $status. Error cause: "
    val message = response.message?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
    val description = response.reason?.let { message?.removeSuffix(". Reason: $it") } ?: message
    val safeMessage = spotifyErrorMessages.firstOrNull { it.equals(description?.trim()?.trimEnd('.'), ignoreCase = true) }
    return SpotifyErrorDiagnostics(safeReason, safeMessage)
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun URLSearchParams.value(key: String): String? = get(key.toJsString())?.toKotlinString()

private external fun musicPartySpotifyBrowserDeviceId(): String

private external class MusicPartySpotifyPlayer(
    name: String,
    requestToken: (Boolean, (String) -> Unit) -> Unit,
    onStatus: (String, String) -> Unit,
    onError: (String, String, String) -> Unit,
    onTrack: (String, String, Boolean, Int) -> Unit,
) {
    fun activate()
    fun connect()
    fun reconnect()
    fun pause(onComplete: (() -> Unit)?)
    fun disconnect()
}
