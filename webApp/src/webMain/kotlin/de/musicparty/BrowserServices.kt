package de.musicparty

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import web.storage.sessionStorage
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private external object MusicPartyBrowser {
    fun request(token: String, operation: String, kind: String, value: String, name: String, done: (String, String) -> Unit)
    fun camera(frame: (String) -> Unit, code: (String) -> Unit, failed: (String) -> Unit): () -> Unit
    fun scannedId(value: String): String
    fun reducedMotion(): Boolean
}

internal class BrowserServices(private val provider: SpotifyMusicProvider) : PartyServices {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val draftKey = "musicparty.draft"

    private suspend inline fun <reified T> request(
        operation: String, value: String = "", kind: String = "", name: String = "",
    ): T {
        val token = when (operation) {
            "library", "artwork", "recordingForTrack" -> ""
            else -> provider.accessToken()
        }
        val data = suspendCancellableCoroutine<String> { continuation ->
            MusicPartyBrowser.request(token, operation, kind, value, name) { result, error ->
                if (continuation.isActive) {
                    if (error.isEmpty()) continuation.resume(result)
                    else {
                        val message = if (error == "expired") provider.expired(token) else error
                        continuation.resumeWithException(IllegalStateException(message))
                    }
                }
            }
        }
        try {
            return json.decodeFromString(data)
        } catch (e: Exception) {
            reportException("browser.$operation.decode", e)
            throw e
        }
    }

    override suspend fun account() = request<String>("account")
    override suspend fun resolve(id: String) = request<Song?>("resolve", id)
    override suspend fun resolveForBingo(ids: List<String>) =
        request<List<Song>>("resolveForBingo", ids.joinToString(","))
    override suspend fun recordingForTrack(id: String) = request<Recording?>("recordingForTrack", id)
    override suspend fun search(filter: Filter, query: String) = request<List<Match>>("search", query, filter.kind)
    override suspend fun expand(filter: Filter, match: Match) =
        request<List<Song>>("expand", match.id, filter.kind, match.title).distinctBy { it.key }

    override suspend fun playlists() = request<List<Playlist>>("library")
    override suspend fun save(draft: Draft) {
        require(draft.name.isNotBlank() && draft.tracks.isNotEmpty())
        request<String>("library", json.encodeToString(draft))
    }

    override fun rememberDraft(draft: Draft?) {
        try {
            if (draft == null) sessionStorage.removeItem(draftKey)
            else sessionStorage.setItem(draftKey, json.encodeToString(draft))
        } catch (e: Exception) {
            reportException("browser.remember_draft", e)
            throw e
        }
    }

    override fun restoreDraft() = runCatching {
        sessionStorage.getItem(draftKey)?.let { json.decodeFromString<Draft>(it) }
    }.onFailure { reportException("browser.restore_draft", it) }.getOrNull()

    override fun scannedId(value: String) = MusicPartyBrowser.scannedId(value).ifEmpty { null }
    override fun camera(frame: (String) -> Unit, code: (String) -> Unit, failed: (String) -> Unit) =
        MusicPartyBrowser.camera(frame, code, failed)
    override fun reducedMotion() = MusicPartyBrowser.reducedMotion()
    override suspend fun artwork(url: String) = request<String>("artwork", url)
}
