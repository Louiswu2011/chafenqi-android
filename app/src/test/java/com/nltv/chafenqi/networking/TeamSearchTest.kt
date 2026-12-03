package com.nltv.chafenqi.networking

import com.nltv.chafenqi.model.team.TeamBasicInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamSearchTest {
    private fun teamJson(withCode: Boolean = true) = """
        {
          "id": 7,
          "displayName": "测试团队",
          "nameLastModifiedAt": 100,
          ${if (withCode) "\"teamCode\": \"abcd1234\"," else ""}
          "leaderUserId": 42,
          "style": "自由加入",
          "remarks": "欢迎",
          "promotable": false,
          "lastMonthActivityPoints": 1,
          "currentActivityPoints": 2,
          "courseName": "课程",
          "courseTrack1": "100,3",
          "courseTrack2": "200,2",
          "courseTrack3": "300,1",
          "coursePrimaryErrorPenalty": 1,
          "courseSecondaryErrorPenalty": 2,
          "courseTertiaryErrorPenalty": 3,
          "courseHealth": 10,
          "courseLastModifiedAt": 5,
          "pinnedMessageId": null,
          "createdAt": 1700000000,
          "lastActivityAt": 1700001000,
          "extraUnknown": 1
        }
    """.trimIndent()

    @Test
    fun status200WithValidJsonIsFound() {
        val result = parseTeamSearchResponse(200, teamJson())
        assertTrue(result is TeamSearchResult.Found)
        val team = (result as TeamSearchResult.Found).team
        assertEquals(7, team.id)
        assertEquals("abcd1234", team.teamCode)
        assertEquals("测试团队", team.displayName)
        assertEquals(false, team.promotable)
        assertEquals(100L, team.courseTrack1?.musicId)
    }

    @Test
    fun status404IsNotFound() {
        assertEquals(TeamSearchResult.NotFound, parseTeamSearchResponse(404, "未找到团队信息"))
    }

    @Test
    fun status500IsError() {
        assertEquals(TeamSearchResult.Error, parseTeamSearchResponse(500, "oops"))
    }

    @Test
    fun status200WithInvalidJsonIsError() {
        assertEquals(TeamSearchResult.Error, parseTeamSearchResponse(200, "not json"))
    }

    @Test
    fun listJsonWithoutTeamCodeDecodesToEmptyCode() {
        val list = teamJsonDecoder.decodeFromString<List<TeamBasicInfo>>("[${teamJson(withCode = false)}]")
        assertEquals(1, list.size)
        assertEquals("", list[0].teamCode)
    }
}
