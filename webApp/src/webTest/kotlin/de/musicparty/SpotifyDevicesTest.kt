package de.musicparty

import com.adamratzman.spotify.models.Device
import kotlin.test.*

class SpotifyDevicesTest {
    private val browser = PlaybackDevice("browser-id", "This device", DeviceKind.Computer)
    private val browserPlayerName = "Music Party (${browser.id})"

    private fun device(id: String?, type: String = "Speaker", restricted: Boolean = false, name: String = "Music Party") =
        Device(id, false, false, restricted, name, type)

    @Test
    fun onlyControllableDevicesAndOneLocalEntry() {
        val devices = listOf(device(null), device(""), device("local"), device("locked", restricted = true),
            device("speaker"), device("speaker"), device("pc", "Computer"), device("mobile", "Smartphone"))
        val outputs = playbackDevices(devices, browser, browserPlayerName, "local")
        assertEquals(listOf(browser.id, "speaker", "pc", "mobile"), outputs.map { it.id })
        assertEquals(listOf(DeviceKind.Speaker, DeviceKind.Computer, DeviceKind.Phone), outputs.drop(1).map { it.kind })
        assertEquals(listOf(browser), playbackDevices(emptyList(), browser, browserPlayerName, null))
    }

    @Test
    fun recognizeTheBrowserBeforeSpotifyProvidesItsNewId() {
        val devices = listOf(
            device("stale-id", "Computer", name = browserPlayerName),
            device("new-id", "Computer", name = browserPlayerName),
            device("other-browser", "Computer", name = "Music Party (another-id)"),
        )
        val outputs = playbackDevices(devices, browser, browserPlayerName, null)
        assertEquals(listOf(browser.id, "other-browser"), outputs.map { it.id })
    }

    @Test
    fun ignoreStaleDevicesAndUnrelatedSongsDuringTransfers() {
        val request = PlaybackRequest("spotify:track:original")
        assertFalse(request.matches(null, "original", null))
        request.remoteTarget = "kitchen"
        assertTrue(request.matches("kitchen", "original", null))
        assertTrue(request.matches("kitchen", "regional", "original"))
        assertFalse(request.matches("kitchen", "other", null))
        request.remoteTarget = "phone"
        assertFalse(request.matches("kitchen", "original", null))
        assertTrue(request.matches("phone", "original", null))
        request.remoteTarget = null
        assertFalse(request.matches("phone", "original", null))
    }
}
