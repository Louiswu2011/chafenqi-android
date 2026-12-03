package com.nltv.chafenqi.storage.repository

import com.nltv.chafenqi.networking.CFQServer
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

/** Remote source of the song lists. Every method returns null on any failure. */
interface SongListRemote {
    suspend fun resourceVersion(tag: String): String?
    suspend fun fetchMaimaiMusic(): String?
    suspend fun fetchMaimaiGenres(): String?
    suspend fun fetchMaimaiVersions(): String?
    suspend fun fetchChunithmMusic(): String?
}

object CFQSongListRemote : SongListRemote {
    private suspend fun get(path: String, queries: Map<String, String>? = null): String? =
        try {
            val response = CFQServer.fetchFromServer("GET", path, queries = queries)
            if (response.status == HttpStatusCode.OK) {
                response.bodyAsText().takeIf { it.isNotBlank() }
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    override suspend fun resourceVersion(tag: String): String? =
        get("api/stat/version/resource", mapOf("tag" to tag))?.trim()

    override suspend fun fetchMaimaiMusic(): String? = get("api/resource/maimai/song-list")
    override suspend fun fetchMaimaiGenres(): String? = get("api/resource/maimai/genre-list")
    override suspend fun fetchMaimaiVersions(): String? = get("api/resource/maimai/version-list")
    override suspend fun fetchChunithmMusic(): String? = get("api/resource/chunithm/song-list")
}
