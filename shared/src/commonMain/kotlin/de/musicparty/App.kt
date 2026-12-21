package de.musicparty

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun App(providers: List<MusicProvider>, route: AppRoute, navigate: (AppRoute) -> Unit) {
    var selected by remember(providers) { mutableStateOf(providers.first()) }
    val playRoute = route as? AppRoute.Play
    val playProvider = providers.providerFor(route)
    val provider = playProvider ?: selected
    val connection by provider.connection.collectAsState()

    DisposableEffect(playProvider) {
        onDispose { playProvider?.stop() }
    }
    LaunchedEffect(playRoute, playProvider, connection) {
        if (playRoute != null && playProvider != null && connection == ProviderConnection.Connected) {
            playProvider.play(playRoute.trackId)
        }
    }
    LaunchedEffect(route, provider, connection) {
        if (route == AppRoute.Home && connection == ProviderConnection.Connected) {
            provider.preparePlayback()
        }
    }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize().safeContentPadding()) {
            // Browser history owns the back stack. NavDisplay renders its current entry.
            NavDisplay(
                backStack = listOf(route),
                transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                entryProvider = { entry ->
                    NavEntry(entry, contentKey = entry.path) { destination ->
                        val destinationProvider = providers.providerFor(destination)
                        val activeProvider = destinationProvider ?: selected
                        RouteScreen(destination, activeProvider, providers, destinationProvider != null, navigate) { choice ->
                            if (choice != activeProvider) activeProvider.stop()
                            selected = choice
                            if (destination != AppRoute.Home && destinationProvider != choice) navigate(AppRoute.Home)
                        }
                    }
                },
            )
        }
    }
}

private fun List<MusicProvider>.providerFor(route: AppRoute): MusicProvider? {
    val play = route as? AppRoute.Play ?: return null
    return firstOrNull { it.id == play.providerId && it.acceptsTrackId(play.trackId) }
}

@Composable
private fun RouteScreen(
    route: AppRoute,
    provider: MusicProvider,
    providers: List<MusicProvider>,
    canPlay: Boolean,
    navigate: (AppRoute) -> Unit,
    chooseProvider: (MusicProvider) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Music Party", style = MaterialTheme.typography.headlineLarge)
            ProviderMenu(providers, provider, chooseProvider)
            if (route is AppRoute.Unknown || (route is AppRoute.Play && !canPlay)) {
                Text("This playback link is invalid or its provider is unavailable.")
                Button(onClick = { navigate(AppRoute.Home) }) { Text("Home") }
            } else {
                val connection by provider.connection.collectAsState()
                key(provider.id) { ProviderContent(provider, connection, route, navigate) }
            }
        }
    }
}

@Composable
private fun ProviderMenu(providers: List<MusicProvider>, selected: MusicProvider, choose: (MusicProvider) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("Provider · ${selected.name}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            providers.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider.name) },
                    onClick = {
                        expanded = false
                        choose(provider)
                    },
                )
            }
        }
    }
}

@Composable
private fun ProviderContent(
    provider: MusicProvider,
    connection: ProviderConnection,
    route: AppRoute,
    navigate: (AppRoute) -> Unit,
) {
    when (connection) {
        ProviderConnection.Connecting -> Text("Connecting to ${provider.name}…")
        is ProviderConnection.SignedOut -> {
            Login(provider, route, connection.message)
            if (route is AppRoute.Play) {
                OutlinedButton(onClick = { navigate(AppRoute.Home) }) { Text("Home") }
            }
        }
        ProviderConnection.Connected -> {
            val scope = rememberCoroutineScope()
            val trackId = (route as? AppRoute.Play)?.trackId
            var choosingSong by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }

            if (trackId != null) {
                Playback(provider, trackId)
            } else {
                Text("${provider.name} connected")
            }

            Button(enabled = !choosingSong, onClick = {
                provider.activatePlayback()
                choosingSong = true
                error = null
                scope.launch {
                    try {
                        navigate(AppRoute.Play(provider.id, provider.randomTrack(excluding = trackId)))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Could not find a track. Try again."
                    } finally {
                        choosingSong = false
                    }
                }
            }) { Text(if (choosingSong) "Finding a song…" else "Play a random song") }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (trackId != null) {
                    OutlinedButton(onClick = { navigate(AppRoute.Home) }) { Text("Home") }
                } else {
                    provider.exampleTrackId?.let { example ->
                        OutlinedButton(onClick = {
                            provider.activatePlayback()
                            navigate(AppRoute.Play(provider.id, example))
                        }) {
                            Text("Play example")
                        }
                    }
                }
                OutlinedButton(onClick = provider::signOut) { Text("Disconnect") }
            }
        }
    }
}

@Composable
private fun Login(provider: MusicProvider, route: AppRoute, error: String?) {
    Text(if (route is AppRoute.Play) "Connect to ${provider.name} to play this track." else "Connect a music provider.")
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = { provider.signIn(route) }) {
        Text("Connect ${provider.name}")
    }
}

@Composable
private fun Playback(provider: MusicProvider, trackId: String) {
    val status by provider.playback.collectAsState()
    val scope = rememberCoroutineScope()
    when (val current = status) {
        PlaybackStatus.Idle, PlaybackStatus.Starting -> Text("Starting playback…")
        is PlaybackStatus.Playing -> {
            Text(current.title, style = MaterialTheme.typography.titleLarge)
            OutlinedButton(onClick = provider::pause) { Text("Pause") }
        }
        else -> {
            when (current) {
                is PlaybackStatus.Paused -> Text(current.title, style = MaterialTheme.typography.titleLarge)
                PlaybackStatus.AutoplayBlocked -> Text("Your browser requires a click to start playback.")
                is PlaybackStatus.Failed -> Text(current.message, color = MaterialTheme.colorScheme.error)
            }
            Button(onClick = {
                provider.activatePlayback()
                scope.launch { provider.play(trackId) }
            }) { Text(if (current is PlaybackStatus.Failed) "Try playback again" else "Play") }
        }
    }
}
