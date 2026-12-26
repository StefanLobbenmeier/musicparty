package de.musicparty

import kotlinx.coroutines.CancellationException

internal external object MusicPartyTelemetry {
    fun capture(
        operation: String,
        type: String,
        stack: String,
        status: Int,
        output: String,
        mode: String,
        spotifyReason: String,
        spotifyMessage: String,
    )
    fun breadcrumb(message: String, output: String, mode: String)
}

internal fun reportException(
    operation: String,
    error: Throwable,
    status: Int? = null,
    output: String = "",
    mode: String = "",
    spotifyReason: String = "",
    spotifyMessage: String = "",
) {
    if (error is CancellationException) return
    MusicPartyTelemetry.capture(
        operation, error::class.simpleName ?: "Exception", error.stackTraceToString(),
        status ?: 0, output, mode, spotifyReason, spotifyMessage,
    )
}
