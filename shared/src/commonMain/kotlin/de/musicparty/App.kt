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
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*

private enum class Page { Account, Menu, Scan, Build, Bingo, Player, Invalid }

@Composable
fun App(provider: MusicProvider, services: PartyServices, route: AppRoute, navigate: (AppRoute) -> Unit) {
    val connection by provider.connection.collectAsState()
    var name by remember { mutableStateOf("Spotify") }
    var draft by remember { mutableStateOf(services.restoreDraft() ?: Draft()) }
    var draftWarning by remember { mutableStateOf(false) }
    var home by remember { mutableStateOf(if (draft == Draft()) Page.Account else Page.Build) }
    var pendingScan by remember { mutableStateOf<String?>(null) }
    var scanned by remember { mutableStateOf<Song?>(null) }
    val page = when {
        route is AppRoute.Unknown || route is AppRoute.Play &&
            (route.providerId != provider.id || !provider.acceptsTrackId(route.trackId)) -> Page.Invalid
        connection != ProviderConnection.Connected -> Page.Account
        route is AppRoute.Play -> Page.Player
        else -> home
    }
    fun go(next: Page) {
        home = next
        pendingScan = null
        if (route != AppRoute.Home) navigate(AppRoute.Home)
    }
    LaunchedEffect(connection) {
        if (connection == ProviderConnection.Connected) {
            name = attempt({}) { services.account() } ?: "Spotify"
        }
    }
    LaunchedEffect(page, connection) {
        if (connection == ProviderConnection.Connected && page != Page.Player) provider.preparePlayback()
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Navy, onBackground = Ink,
        surface = Navy, onSurface = Ink, onSurfaceVariant = Mist, onPrimary = Navy)) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            Box(Modifier.drawBehind {
                drawRect(Brush.radialGradient(listOf(Color(0xFF262249), Navy),
                    Offset(size.width*.7f, size.height*.22f), size.height*.63f))
            }.safeContentPadding(), contentAlignment = Alignment.TopCenter) {
                key(page, route) {
                    Column(Modifier.widthIn(max = 456.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        if (page != Page.Bingo) {
                            val back: (() -> Unit)? = when {
                                page == Page.Menu || page == Page.Account && route == AppRoute.Home -> null
                                page == Page.Player -> { { go(Page.Scan) } }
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
                                            provider.signIn(pendingScan?.let { AppRoute.Play(provider.id, it) } ?: route)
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
                            Page.Scan -> Scanner(services, { pendingScan = it }, { provider.connection.value == ProviderConnection.Connected }) {
                                pendingScan = null
                                scanned = it
                                provider.activatePlayback()
                                navigate(AppRoute.Play(provider.id, it.id))
                            }
                            Page.Player -> Player(provider, services, (route as AppRoute.Play).trackId, scanned) { go(Page.Scan) }
                            Page.Build -> {
                                if (draftWarning) Text("Tab storage is full. Save before leaving this page.", color = Accent)
                                Builder(services, draft, { changed ->
                                    draft = changed
                                    draftWarning = runCatching {
                                        services.rememberDraft(changed.takeUnless { it == Draft() })
                                    }.isFailure
                                }) { go(Page.Bingo) }
                            }
                            Page.Bingo -> Bingo(provider, services, { go(Page.Menu) }, { go(Page.Build) })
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
    Heading("Let’s play.")
    Column(Modifier.fillMaxWidth().clip(Corners).background(Brush.linearGradient(
        0f to Color(0xFF46299E), .6f to Color(0xFF7349F6), 1f to Color(0xFF4338AF)))
        .clickable { go(Page.Bingo) }.padding(bottom = 18.dp)) {
        Orbit()
        Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bingo mode", Modifier.weight(1f), fontSize = 26.sp, fontWeight = Bold, letterSpacing = (-1).sp)
            Box(Modifier.size(40.dp).background(Ink, CircleShape), contentAlignment = Alignment.Center) {
                Glyph(Mark.Open, Navy)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (page in listOf(Page.Scan, Page.Build)) {
            val scan = page == Page.Scan
            Column(Modifier.weight(1f).tile().clickable { go(page) }.padding(16.dp)) {
                Canvas(Modifier.size(32.dp)) {
                    scale(size.width / 24f, pivot = Offset.Zero) {
                        fun line(x: Int, y: Int, u: Int, v: Int) = drawLine(if (scan) Color(0xFFA6F5DC) else Accent,
                            Offset(x.toFloat(), y.toFloat()), Offset(u.toFloat(), v.toFloat()), 2f, StrokeCap.Round)
                        if (scan) {
                            repeat(4) { rotate(it*90f, Offset(12f,12f)) {
                                line(3,9,3,3); line(3,3,9,3)
                                if (it != 2) drawRect(Color(0xFFA6F5DC), Offset(7f,7f), Size(4f,4f))
                            } }
                            line(14,14,16,16)
                        } else {
                            line(3,5,15,5); line(3,10,13,10); line(3,15,9,15)
                            line(17,11,17,21); line(12,16,22,16)
                        }
                    }
                }
                Spacer(Modifier.height(23.dp))
                Text(if (scan) "Scan QR code" else "Build a playlist", fontWeight = Bold, fontSize = 17.sp, letterSpacing = (-.6).sp)
            }
        }
    }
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
