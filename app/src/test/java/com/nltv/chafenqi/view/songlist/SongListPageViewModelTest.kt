package com.nltv.chafenqi.view.songlist

import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiBasicInfoEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import com.nltv.chafenqi.storage.user.CFQUser
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SongListPageViewModelTest {
    @Test
    fun favoritesAndSearchFollowTheSelectedGameAndLatestInput() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val chuSong = ChunithmMusicEntry(musicId = 12, title = "Blue Sky")
        val maiSong = MaimaiMusicEntry(
            musicId = 2,
            title = "Blue Ocean",
            basicInfo = MaimaiBasicInfoEntry(artist = "Sample Artist")
        )
        val otherMaiSong = MaimaiMusicEntry(musicId = 12, title = "Green Sky")
        val chuSongs = MutableStateFlow(listOf(chuSong))
        val maiSongs = MutableStateFlow(listOf(maiSong, otherMaiSong))
        val user = CFQUser().apply {
            remoteOptions.maimaiFavList = "2,012, 12,2"
            remoteOptions.chunithmFavList = "12"
        }
        val model = SongListPageViewModel.createForTest(chuSongs, maiSongs, user, dispatcher)
        try {
            model.filterFavorite = true
            model.update()
            model.onSearchQueryChange("green")
            model.onSearchQueryChange("ARTIST")
            advanceUntilIdle()
            assertEquals(listOf(maiSong), model.uiState.value.maiMusicList)
            assertEquals(listOf(maiSong), model.uiState.value.maiSearchResult)

            user.remoteOptions.maimaiFavList = "12"
            model.onSearchQueryChange("green")
            advanceUntilIdle()
            assertEquals(listOf(otherMaiSong), model.uiState.value.maiMusicList)

            chuSongs.value = listOf(chuSong, ChunithmMusicEntry(musicId = 13))
            advanceUntilIdle()
            assertEquals(listOf(otherMaiSong), model.uiState.value.maiSearchResult)

            user.mode = 0
            model.update()
            model.onSearchQueryChange("SKY")
            advanceUntilIdle()
            assertEquals(listOf(chuSong), model.uiState.value.chuMusicList)
            assertEquals(listOf(chuSong), model.uiState.value.chuSearchResult)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun onlyTheCurrentCatalogRunsTheFilter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val worker = CountingDispatcher(dispatcher)
        val maiSong = MaimaiMusicEntry(musicId = 2)
        val chuSongs = MutableStateFlow(emptyList<ChunithmMusicEntry>())
        val maiSongs = MutableStateFlow(listOf(maiSong))
        val user = CFQUser()
        val model = SongListPageViewModel.createForTest(chuSongs, maiSongs, user, worker)
        try {
            model.update()
            advanceUntilIdle()
            assertEquals(1, worker.dispatches)

            val chuSong = ChunithmMusicEntry(musicId = 4)
            chuSongs.value = listOf(chuSong)
            user.remoteOptions.chunithmFavList = "4"
            advanceUntilIdle()
            assertEquals(1, worker.dispatches)

            val newMaiSong = MaimaiMusicEntry(musicId = 3)
            maiSongs.value = listOf(maiSong, newMaiSong)
            advanceUntilIdle()
            assertEquals(2, worker.dispatches)
            assertEquals(listOf(maiSong, newMaiSong), model.uiState.value.maiMusicList)

            user.mode = 0
            model.update()
            advanceUntilIdle()
            assertEquals(3, worker.dispatches)
            assertEquals(listOf(chuSong), model.uiState.value.chuMusicList)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class CountingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        var dispatches = 0
            private set

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            delegate.dispatch(context, block)
        }
    }
}
