package de.musicparty

import com.adamratzman.spotify.models.Device

internal fun playbackDevices(
    devices: List<Device>,
    browser: PlaybackDevice,
    browserPlayerName: String,
    spotifyDeviceId: String?,
): List<PlaybackDevice> {
    val remote = devices.mapNotNull { device ->
        val id = device.id ?: return@mapNotNull null
        if (id.isBlank() || device.isRestricted || id == spotifyDeviceId || device.name == browserPlayerName) {
            return@mapNotNull null
        }
        val kind = when (device.typeString.lowercase()) {
            "computer" -> DeviceKind.Computer
            "smartphone", "tablet" -> DeviceKind.Phone
            else -> DeviceKind.Speaker
        }
        PlaybackDevice(id, device.name, kind)
    }
    return listOf(browser) + remote.distinctBy { it.id }
}

// Keep the destination with the track so a queued stop follows an in-flight transfer,
// even if navigation or sign-out has already cleared the provider's selection.
internal class PlaybackRequest(val uri: String, val secretPlayback: Boolean = false) {
    var remoteTarget: String? = null
    var browserTarget: String? = null

    fun matches(deviceId: String?, trackId: String, linkedId: String?): Boolean =
        remoteTarget != null && remoteTarget == deviceId && uri == "spotify:track:${linkedId ?: trackId}"
}
