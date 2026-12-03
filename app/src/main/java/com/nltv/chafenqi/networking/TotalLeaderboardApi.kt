package com.nltv.chafenqi.networking

import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.io.IOException
import kotlinx.serialization.json.Json

internal suspend inline fun <reified T> fetchTotalLeaderboard(
    token: String,
    mode: Int,
    board: String
): List<T> {
    val game = if (mode == 0) "chunithm" else "maimai"
    val response = CFQServer.fetchFromServer(
        method = "GET",
        path = "api/user/$game/leaderboard/$board",
        token = token,
        shouldHandleErrorCode = false
    )
    if (!response.status.isSuccess()) {
        throw IOException("Leaderboard request failed with status ${response.status.value}")
    }
    return Json.decodeFromString(response.bodyAsText())
}
