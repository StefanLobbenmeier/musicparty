package de.musicparty

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import web.dom.document
import kotlinx.coroutines.launch
import web.events.addHandler
import web.history.history
import web.location.location
import web.url.URL
import web.window.pageShowEvent
import web.window.popStateEvent
import web.window.window
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.toJsString

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
fun main() {
    val appUrl = URL(document.baseURI)
    val address = URL(location.href)
    val basePath = appUrl.pathname.removeSuffix("/")
    fun currentRoute(): AppRoute {
        val path = location.pathname.removePrefix(basePath)
        return AppRoute.fromPath(if (path.isEmpty() || path == "/index.html") "/" else path)
    }

    ComposeViewport {
        val scope = rememberCoroutineScope()
        val spotify = remember { SpotifyMusicProvider(appUrl.href, scope) }
        val services = remember { BrowserServices(spotify) }
        var route by remember { mutableStateOf(currentRoute()) }

        DisposableEffect(Unit) {
            val removePopState = window.popStateEvent.addHandler { _ -> route = currentRoute() }
            val removePageShow = window.pageShowEvent.addHandler { event ->
                if (event.persisted) {
                    route = currentRoute()
                    scope.launch { spotify.restoreSession() }
                }
            }
            onDispose {
                removePopState()
                removePageShow()
            }
        }
        LaunchedEffect(Unit) {
            val query = address.searchParams
            if (route == AppRoute.Home && (query.has("code".toJsString()) || query.has("error".toJsString()))) {
                history.replaceState(null, "", appUrl.href)
                spotify.completeSignIn(query)?.let { returnTo ->
                    history.replaceState(null, "", appUrl.origin + basePath + returnTo.path)
                    route = returnTo
                }
            } else {
                spotify.restoreSession()
            }
        }

        App(spotify, services, route) { destination ->
            val path = basePath + destination.path
            if (location.pathname != path || location.search.isNotEmpty() || location.hash.isNotEmpty()) {
                history.pushState(null, "", appUrl.origin + path)
            }
            route = destination
        }
    }
}
