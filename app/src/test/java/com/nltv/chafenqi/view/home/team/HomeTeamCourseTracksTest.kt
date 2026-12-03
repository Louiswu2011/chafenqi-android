package com.nltv.chafenqi.view.home.team

import com.nltv.chafenqi.model.team.TeamBasicInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTeamCourseTracksTest {
    @Test
    fun partialCourseKeepsOriginalTrackNumbers() {
        val partialConfigurations = listOf(
            setOf(1),
            setOf(2),
            setOf(3),
            setOf(1, 2),
            setOf(1, 3),
            setOf(2, 3)
        )

        for (trackNumbers in partialConfigurations) {
            val course = courseWithTracks(trackNumbers)
            val actual = course.numberedCourseTracks().map { (number, track) ->
                number to track.musicId
            }
            val expected = trackNumbers.sorted().map { number -> number to number * 100L }
            assertEquals("Configured tracks: $trackNumbers", expected, actual)
        }
    }

    @Test
    fun emptyCourseHasNoTracks() {
        assertTrue(courseWithTracks(emptySet()).numberedCourseTracks().isEmpty())
    }

    @Test
    fun completeCourseIncludesAllTracksInOrder() {
        val course = courseWithTracks(setOf(1, 2, 3))

        assertEquals(
            listOf(1 to 100L, 2 to 200L, 3 to 300L),
            course.numberedCourseTracks().map { (number, track) -> number to track.musicId }
        )
    }

    private fun courseWithTracks(trackNumbers: Set<Int>): TeamBasicInfo =
        TeamBasicInfo.empty.copy(
            courseTrack1String = if (1 in trackNumbers) "100,3" else "",
            courseTrack2String = if (2 in trackNumbers) "200,2" else "",
            courseTrack3String = if (3 in trackNumbers) "300,1" else ""
        )
}
