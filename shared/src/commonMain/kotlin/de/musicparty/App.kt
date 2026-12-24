package de.musicparty

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*

private enum class Page { Account, Menu, Build, Bingo, Player, Invalid }

@Composable
fun App(provider: MusicProvider, services: PartyServices, route: AppRoute, navigate: (AppRoute) -> Unit) {
    val connection by provider.connection.collectAsState()
    var name by remember { mutableStateOf("Spotify") }
    var draft by remember { mutableStateOf(services.restoreDraft() ?: Draft()) }
    var draftWarning by remember { mutableStateOf(false) }
    var home by remember { mutableStateOf(if (draft == Draft()) Page.Account else Page.Build) }
    val page = when {
        route is AppRoute.Unknown || route is AppRoute.Play &&
            (route.providerId != provider.id || !provider.acceptsTrackId(route.trackId)) -> Page.Invalid
        connection != ProviderConnection.Connected -> Page.Account
        route is AppRoute.Play -> Page.Player
        else -> home
    }
    fun go(next: Page) {
        home = next
        if (route != AppRoute.Home) navigate(AppRoute.Home)
    }
    LaunchedEffect(connection) {
        if (connection == ProviderConnection.Connected) {
            name = attempt({}) { services.account() } ?: "Spotify"
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Navy, onBackground = Ink,
        surface = Navy, onSurface = Ink, onSurfaceVariant = Mist, onPrimary = Navy)) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            Box(Modifier.drawBehind {
                drawRect(Brush.radialGradient(listOf(Color(0xFF262249), Navy),
                    Offset(size.width*.7f, size.height*.22f), size.height*.63f))
            }.safeContentPadding(), contentAlignment = Alignment.TopCenter) {
                key(page, route) {
                    val scroll = rememberScrollState()
                    Column(Modifier.widthIn(max = 456.dp).fillMaxSize().verticalScroll(scroll)
                        .padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        if (page != Page.Bingo) {
                            val back: (() -> Unit)? = when {
                                page == Page.Menu || page == Page.Account && route == AppRoute.Home -> null
                                else -> { { go(Page.Menu) } }
                            }
                            Header(back, name.takeIf { page == Page.Menu }) { go(Page.Account) }
                        }
                        when (page) {
                            Page.Invalid -> {
                                Text("This playback link is invalid or its provider is unavailable.")
                                Action("Home") { go(Page.Account) }
                            }
                            Page.Account -> {
                                Label("Music provider")
                                Gap()
                                Orbit()
                                when (val state = connection) {
                                    ProviderConnection.Connecting -> Text("Connecting to Spotify…")
                                    is ProviderConnection.SignedOut -> {
                                        Heading("Pick your\nprovider.")
                                        Text(if (route is AppRoute.Play) "Connect to play this track." else "Connect an account to play music.", color = Mist)
                                        Gap()
                                        state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                        Action("Log in with Spotify") {
                                            provider.signIn(route)
                                        }
                                        Text("Spotify Premium required", Modifier.align(Alignment.CenterHorizontally), color = Mist)
                                    }
                                    ProviderConnection.Connected -> {
                                        Heading("Hi, ${name.substringBefore(' ')}.")
                                        Row(Modifier.fillMaxWidth().tile().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(name, fontWeight = Bold)
                                                Text("Spotify", color = Mist)
                                            }
                                            Glyph(Mark.Check, Accent)
                                        }
                                        Gap()
                                        Action("Continue", icon = Mark.Forward) { go(Page.Menu) }
                                        Action("Log out", plain = true) {
                                            provider.signOut()
                                            name = "Spotify"
                                            draft = Draft()
                                            services.rememberDraft(null)
                                        }
                                    }
                                }
                            }
                            Page.Menu -> Menu(name, ::go)
                            Page.Player -> Player(provider, services, (route as AppRoute.Play).trackId)
                            Page.Build -> {
                                if (draftWarning) Text("Tab storage is full. Save before leaving this page.", color = Accent)
                                Builder(services, draft, { changed ->
                                    draft = changed
                                    draftWarning = runCatching {
                                        services.rememberDraft(changed.takeUnless { it == Draft() })
                                    }.isFailure
                                }) { go(Page.Bingo) }
                            }
                            Page.Bingo -> Bingo(provider, services, scroll, { go(Page.Menu) }, { go(Page.Build) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Menu(name: String, go: (Page) -> Unit) {
    Label("Welcome back, ${name.substringBefore(' ')}")
    Heading("Game night.")
    Column(Modifier.fillMaxWidth().clip(Corners).background(Brush.linearGradient(
        0f to Color(0xFF46299E), .6f to Color(0xFF7349F6), 1f to Color(0xFF4338AF)))
        .clickable { go(Page.Bingo) }.padding(bottom = 18.dp)) {
        Orbit(play = true)
        Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Play", Modifier.weight(1f), fontSize = 34.sp, fontWeight = Bold, letterSpacing = (-1).sp)
            Box(Modifier.size(40.dp).background(Ink, CircleShape), contentAlignment = Alignment.Center) {
                Glyph(Mark.Open, Navy)
            }
        }
    }
    Action("Build a playlist", icon = Mark.Forward) { go(Page.Build) }
    Gap()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(Color(0xFF23BD72), CircleShape))
        Text("  Spotify", color = Mist, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Row(Modifier.clickable { go(Page.Account) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Mist, fontSize = 14.sp)
            Glyph(Mark.Open, Mist, 15.dp)
        }
    }
}
