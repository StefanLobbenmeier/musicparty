package de.musicparty

sealed interface AppRoute {
    val path: String

    data object Home : AppRoute {
        override val path = "/"
    }

    data class Play(val providerId: String, val trackId: String) : AppRoute {
        override val path = "/play/$providerId/$trackId"
    }

    data class Unknown(override val path: String) : AppRoute

    companion object {
        private val playbackPath = Regex("/play/([a-z0-9-]+)/([A-Za-z0-9_-]+)/?")

        fun fromPath(path: String): AppRoute {
            if (path == "/") return Home

            val match = playbackPath.matchEntire(path) ?: return Unknown(path)
            val (providerId, trackId) = match.destructured
            return Play(providerId, trackId)
        }
    }
}
