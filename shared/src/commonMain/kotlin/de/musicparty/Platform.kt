package de.musicparty

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
