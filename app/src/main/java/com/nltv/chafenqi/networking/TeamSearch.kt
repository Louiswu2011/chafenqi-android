package com.nltv.chafenqi.networking

import com.nltv.chafenqi.model.team.TeamBasicInfo
import kotlinx.serialization.json.Json

/** JSON decoder shared by team APIs. Kept free of Android/OkHttp dependencies so it can be unit tested. */
internal val teamJsonDecoder = Json {
    ignoreUnknownKeys = true
}

sealed interface TeamSearchResult {
    data class Found(val team: TeamBasicInfo) : TeamSearchResult
    data object NotFound : TeamSearchResult
    data object Error : TeamSearchResult
}

internal fun parseTeamSearchResponse(status: Int, body: String): TeamSearchResult =
    when (status) {
        200 -> try {
            TeamSearchResult.Found(teamJsonDecoder.decodeFromString<TeamBasicInfo>(body))
        } catch (e: Exception) {
            TeamSearchResult.Error
        }
        404 -> TeamSearchResult.NotFound
        else -> TeamSearchResult.Error
    }
