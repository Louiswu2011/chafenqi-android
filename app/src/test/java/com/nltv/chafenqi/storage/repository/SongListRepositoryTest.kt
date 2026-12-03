package com.nltv.chafenqi.storage.repository

import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiGenreEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiVersionEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val testJson = Json { ignoreUnknownKeys = true }

private class FakeLocal(
    mai: List<MaimaiMusicEntry> = emptyList(),
    genres: List<MaimaiGenreEntry> = emptyList(),
    versions: List<MaimaiVersionEntry> = emptyList(),
    chu: List<ChunithmMusicEntry> = emptyList(),
) : SongListLocalStore {
    val mai = MutableStateFlow(mai)
    val genres = MutableStateFlow(genres)
    val versions = MutableStateFlow(versions)
    val chu = MutableStateFlow(chu)

    override fun maimaiMusic(): Flow<List<MaimaiMusicEntry>> = mai
    override fun maimaiGenres(): Flow<List<MaimaiGenreEntry>> = genres
    override fun maimaiVersions(): Flow<List<MaimaiVersionEntry>> = versions
    override fun chunithmMusic(): Flow<List<ChunithmMusicEntry>> = chu

    override suspend fun replaceMaimaiMusic(list: List<MaimaiMusicEntry>) { mai.value = list }
    override suspend fun replaceMaimaiGenres(list: List<MaimaiGenreEntry>) { genres.value = list }
    override suspend fun replaceMaimaiVersions(list: List<MaimaiVersionEntry>) { versions.value = list }
    override suspend fun replaceChunithmMusic(list: List<ChunithmMusicEntry>) { chu.value = list }

    override suspend fun clearAll() {
        mai.value = emptyList()
        genres.value = emptyList()
        versions.value = emptyList()
        chu.value = emptyList()
    }
}

private class FakeRemote : SongListRemote {
    var maiVersion: String? = "mai-v1"
    var chuVersion: String? = "chu-v1"
    var maiMusic: String? = testJson.encodeToString(listOf(MaimaiMusicEntry(musicId = 1, title = "m1")))
    var maiGenres: String? = testJson.encodeToString(listOf(MaimaiGenreEntry(1, "g", "genre")))
    var maiVersions: String? = testJson.encodeToString(listOf(MaimaiVersionEntry(1, "v", 10000)))
    var chuMusic: String? = testJson.encodeToString(listOf(ChunithmMusicEntry(musicId = 7, title = "c1")))
    val calls = mutableListOf<String>()

    override suspend fun resourceVersion(tag: String): String? =
        if (tag == "maimai_song_list") maiVersion else chuVersion

    override suspend fun fetchMaimaiMusic(): String? = maiMusic.also { calls += "maiMusic" }
    override suspend fun fetchMaimaiGenres(): String? = maiGenres.also { calls += "maiGenres" }
    override suspend fun fetchMaimaiVersions(): String? = maiVersions.also { calls += "maiVersions" }
    override suspend fun fetchChunithmMusic(): String? = chuMusic.also { calls += "chuMusic" }
}

private class FakeVersionStore : SongListVersionStore {
    val map = mutableMapOf<SongListGame, String>()
    override suspend fun get(game: SongListGame): String = map[game] ?: ""
    override suspend fun set(game: SongListGame, version: String) { map[game] = version }
    override suspend fun clear() = map.clear()
}

class SongListRepositoryTest {
    private val oldMai = listOf(MaimaiMusicEntry(musicId = 1, title = "old"))
    private val oldChu = listOf(ChunithmMusicEntry(musicId = 7, title = "old"))

    private fun populatedLocal() = FakeLocal(
        mai = oldMai,
        genres = listOf(MaimaiGenreEntry(1, "g", "genre")),
        versions = listOf(MaimaiVersionEntry(1, "v", 10000)),
        chu = oldChu,
    )

    private fun upToDateStore() = FakeVersionStore().apply {
        map[SongListGame.MAIMAI] = "mai-v1"
        map[SongListGame.CHUNITHM] = "chu-v1"
    }

    @Test
    fun `same stored version and non-empty local data does not download`() = runTest {
        val remote = FakeRemote()
        val repo = SongListRepository(populatedLocal(), remote, upToDateStore())
        repo.refresh()
        assertTrue("unexpected fetches: ${remote.calls}", remote.calls.isEmpty())
    }

    @Test
    fun `new repository instance fills maps from local without downloading`() = runTest {
        val remote = FakeRemote()
        val repo = SongListRepository(populatedLocal(), remote, upToDateStore())
        repo.refresh()
        assertTrue(remote.calls.isEmpty())
        assertEquals("old", repo.maimaiMusicMap.value[1]?.title)
        assertEquals("old", repo.chunithmMusicMap.value[7]?.title)
    }

    @Test
    fun `failed chunithm download keeps old list and version while maimai updates`() = runTest {
        val remote = FakeRemote().apply {
            maiVersion = "mai-v2"
            chuVersion = "chu-v2"
            chuMusic = null
        }
        val store = upToDateStore()
        val repo = SongListRepository(populatedLocal(), remote, store)
        repo.refresh()
        assertEquals("old", repo.chunithmMusicList.value.single().title)
        assertEquals("old", repo.chunithmMusicMap.value[7]?.title)
        assertEquals("chu-v1", store.get(SongListGame.CHUNITHM))
        assertEquals("m1", repo.maimaiMusicList.value.single().title)
        assertEquals("mai-v2", store.get(SongListGame.MAIMAI))
    }

    @Test
    fun `unparsable chunithm response behaves like a failed download`() = runTest {
        val remote = FakeRemote().apply {
            chuVersion = "chu-v2"
            chuMusic = "<html>not json</html>"
        }
        val store = upToDateStore()
        val repo = SongListRepository(populatedLocal(), remote, store)
        repo.refresh()
        assertEquals("old", repo.chunithmMusicList.value.single().title)
        assertEquals("chu-v1", store.get(SongListGame.CHUNITHM))
    }

    @Test
    fun `empty list response does not wipe existing data`() = runTest {
        val remote = FakeRemote().apply {
            chuVersion = "chu-v2"
            chuMusic = "[]"
        }
        val store = upToDateStore()
        val local = populatedLocal()
        val repo = SongListRepository(local, remote, store)
        repo.refresh()
        assertEquals("old", repo.chunithmMusicList.value.single().title)
        assertEquals("old", local.chu.value.single().title)
        assertEquals("chu-v1", store.get(SongListGame.CHUNITHM))
    }

    @Test
    fun `unreachable version endpoint with local data does not download`() = runTest {
        val remote = FakeRemote().apply { maiVersion = null; chuVersion = null }
        val repo = SongListRepository(populatedLocal(), remote, upToDateStore())
        repo.refresh()
        assertTrue(remote.calls.isEmpty())
        assertEquals("old", repo.maimaiMusicList.value.single().title)
    }

    @Test
    fun `unreachable version endpoint with empty local data downloads without storing version`() = runTest {
        val remote = FakeRemote().apply { maiVersion = null; chuVersion = null }
        val store = FakeVersionStore()
        val repo = SongListRepository(FakeLocal(), remote, store)
        repo.refresh()
        assertEquals("m1", repo.maimaiMusicList.value.single().title)
        assertEquals("c1", repo.chunithmMusicList.value.single().title)
        assertEquals("", store.get(SongListGame.MAIMAI))
        assertEquals("", store.get(SongListGame.CHUNITHM))
    }

    @Test
    fun `shouldValidate false always downloads`() = runTest {
        val remote = FakeRemote()
        val repo = SongListRepository(populatedLocal(), remote, upToDateStore())
        repo.refresh(shouldValidate = false)
        assertEquals(
            setOf("maiMusic", "maiGenres", "maiVersions", "chuMusic"),
            remote.calls.toSet(),
        )
        assertEquals("m1", repo.maimaiMusicList.value.single().title)
    }

    @Test
    fun `clearAll clears stored versions`() = runTest {
        val store = upToDateStore()
        val repo = SongListRepository(populatedLocal(), FakeRemote(), store)
        repo.refresh()
        repo.clearAll()
        assertEquals("", store.get(SongListGame.MAIMAI))
        assertEquals("", store.get(SongListGame.CHUNITHM))
        assertTrue(repo.maimaiMusicList.value.isEmpty())
    }
}
