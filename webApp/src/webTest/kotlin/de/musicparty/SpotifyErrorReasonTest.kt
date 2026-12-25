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
        assertEquals("PREMIUM_REQUIRED", spotifyErrorReason(BadRequestException(forbidden)))
        assertEquals("NO_ACTIVE_DEVICE", spotifyErrorReason(BadRequestException(missing)))
        assertEquals("QUOTA_EXCEEDED", spotifyErrorReason(BadRequestException(limited)))
        val refreshFailure = BadRequestException(AuthenticationError("invalid_grant", "Sensitive description"), 400)
        assertEquals("invalid_grant", spotifyErrorReason(ReAuthenticationNeededException(refreshFailure)))
    }

    @Test
    fun keepsRecognizedMessagesWithoutForwardingOtherResponseData() {
        val error = ErrorObject(403, "Player command failed: Restriction violated", null)
        assertEquals("Player command failed: Restriction violated", spotifyErrorReason(BadRequestException(error)))
        val missing = ErrorObject(404, "Missing", "NO_ACTIVE_DEVICE URL: https://api.spotify.com/v1/me/player/play?device_id=private")
        assertEquals("NO_ACTIVE_DEVICE", spotifyErrorReason(BadRequestException(missing)))
        assertNull(spotifyErrorReason(BadRequestException(missing.copy(reason = "Device unavailable for person@example.org"))))
        assertNull(spotifyErrorReason(BadRequestException(error.copy(message = "Denied for person@example.org"))))
        assertNull(spotifyErrorReason(BadRequestException("Request failed: Authorization: Bearer private", statusCode = 403)))
    }
}
