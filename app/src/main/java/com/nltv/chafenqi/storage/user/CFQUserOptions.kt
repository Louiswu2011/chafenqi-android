package com.nltv.chafenqi.storage.user

import android.util.Log
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.networking.InvalidTokenException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class CFQUserOptions() {
    companion object {
        const val tag = "CFQUserOptions"
    }

    private var authToken: String = ""
    var bindQQ: String = ""
    var fishToken: String = ""
    var forwardToFish: Boolean = false
    var forwardToLxns: Boolean = false
    var rateLimiting: Boolean = false
    private val _maimaiFavorites = MutableStateFlow(FavoriteSongIds(""))
    private val _chunithmFavorites = MutableStateFlow(FavoriteSongIds(""))
    internal val maimaiFavorites = _maimaiFavorites.asStateFlow()
    internal val chunithmFavorites = _chunithmFavorites.asStateFlow()

    var maimaiFavList: String
        get() = _maimaiFavorites.value.raw
        set(value) { _maimaiFavorites.value = FavoriteSongIds(value) }
    var chunithmFavList: String
        get() = _chunithmFavorites.value.raw
        set(value) { _chunithmFavorites.value = FavoriteSongIds(value) }

    private inline fun <T> runOptionCall(
        onFailure: (Exception) -> T,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidTokenException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        }

    suspend fun sync(authToken: String) {
        this.authToken = authToken

        fishToken = runOptionCall(
            onFailure = {
                Log.i(tag, "User did not bind fish account.")
                ""
            },
        ) {
            CFQServer.fishFetchToken(authToken)
        }.also { Log.i(tag, "Fetched user fish token: $it") }

        forwardToFish = runOptionCall(
            onFailure = {
                Log.i(tag, "User fish forward option failed to load, fallback to false")
                false
            },
        ) {
            CFQServer.apiFetchUserOption(authToken, "forwarding_fish", "boolean").toBoolean()
        }.also { Log.i(tag, "Fetched user fish forward option: $it") }

        forwardToFish = runOptionCall(
            onFailure = {
                Log.i(tag, "User lxns forward option failed to load, fallback to false")
                false
            },
        ) {
            CFQServer.apiFetchUserOption(authToken, "forwarding_lxns", "boolean").toBoolean()
        }.also { Log.i(tag, "Fetched user lxns forward option: $forwardToLxns") }

        rateLimiting = runOptionCall(
            onFailure = {
                Log.i(tag, "User rate limiting option failed to load, fallback to false")
                false
            },
        ) {
            CFQServer.apiFetchUserOption(authToken, "rate_limiting", "boolean").toBoolean()
        }.also { Log.i(tag, "Fetched user rate limiting option: $it") }

        bindQQ = runOptionCall(
            onFailure = {
                Log.i(tag, "User did not bind qq.")
                ""
            },
        ) {
            CFQServer.apiFetchUserCurrentQQ(authToken)
        }.also { Log.i(tag, "Fetched user bind qq: $it") }

        maimaiFavList = fetchFavMusic(1)

        chunithmFavList = fetchFavMusic(0)
    }

    private suspend fun fetchFavMusic(gameType: Int): String =
        runOptionCall(
            onFailure = {
                Log.i(tag, "User Fav list failed to fetch.")
                ""
            },
        ) {
            CFQServer.apiFetchFavMusic(authToken, gameType) ?: throw IllegalStateException("Fav list is null.")
        }.also { Log.i(tag, "Fetched user $gameType Fav list: $it") }
}

internal data class FavoriteSongIds(val raw: String) {
    val ids: Set<Int> by lazy {
        raw.splitToSequence(',').mapNotNull { token ->
            token.toIntOrNull()?.takeIf { it.toString() == token }
        }.toSet()
    }
}
