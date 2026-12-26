package de.musicparty

import com.adamratzman.spotify.SpotifyException.BadRequestException
import com.adamratzman.spotify.SpotifyException.ReAuthenticationNeededException
import com.adamratzman.spotify.models.AuthenticationError
import com.adamratzman.spotify.models.ErrorObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpotifyErrorReasonTest {
    @Test
    fun keepsStructuredReasonsAcrossHttpStatuses() {
        val forbidden = ErrorObject(403, "Denied", "PREMIUM_REQUIRED")
        val missing = ErrorObject(404, "Device missing", "NO_ACTIVE_DEVICE")
        val limited = ErrorObject(429, "Limit", "QUOTA_EXCEEDED")
        assertEquals("PREMIUM_REQUIRED", spotifyErrorDiagnostics(BadRequestException(forbidden))?.reason)
        assertEquals("NO_ACTIVE_DEVICE", spotifyErrorDiagnostics(BadRequestException(missing))?.reason)
        assertEquals("QUOTA_EXCEEDED", spotifyErrorDiagnostics(BadRequestException(limited))?.reason)
        val refreshFailure = BadRequestException(AuthenticationError("invalid_grant", "Sensitive description"), 400)
        assertEquals("invalid_grant", spotifyErrorDiagnostics(ReAuthenticationNeededException(refreshFailure))?.reason)
    }

    @Test
    fun keepsRecognizedMessagesWithoutForwardingOtherResponseData() {
        val error = ErrorObject(403, "Player command failed: Restriction violated", null)
        assertEquals(error.message, spotifyErrorDiagnostics(BadRequestException(error))?.message)
        val missing = ErrorObject(404, "Missing", "NO_ACTIVE_DEVICE URL: https://api.spotify.com/v1/me/player/play?device_id=private")
        assertEquals("NO_ACTIVE_DEVICE", spotifyErrorDiagnostics(BadRequestException(missing))?.reason)
        assertNull(spotifyErrorDiagnostics(BadRequestException(missing.copy(reason = "Device unavailable for person@example.org")))?.reason)
        assertNull(spotifyErrorDiagnostics(BadRequestException(error.copy(message = "Denied for person@example.org")))?.message)
        assertNull(spotifyErrorDiagnostics(BadRequestException("Request failed: Authorization: Bearer private", statusCode = 403))?.message)
    }

    @Test
    fun keepsRecognizedMessageAlongsideUnknownReason() {
        val error = ErrorObject(403, "Player command failed: Restriction violated", "UNKNOWN")
        val diagnostics = spotifyErrorDiagnostics(BadRequestException(error))
        assertEquals(SpotifyErrorDiagnostics("UNKNOWN", error.message), diagnostics)

        val unrecognized = error.copy(message = "Denied for person@example.org")
        assertEquals(SpotifyErrorDiagnostics("UNKNOWN", null), spotifyErrorDiagnostics(BadRequestException(unrecognized)))
    }
}
