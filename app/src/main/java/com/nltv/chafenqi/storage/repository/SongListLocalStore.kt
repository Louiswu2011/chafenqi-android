package com.nltv.chafenqi.storage.repository

import com.nltv.chafenqi.storage.db.ChafenqiDatabase
import com.nltv.chafenqi.storage.db.SongListDao
import com.nltv.chafenqi.storage.db.entity.ChunithmMusicEntryEntity
import com.nltv.chafenqi.storage.db.entity.MaimaiGenreEntryEntity
import com.nltv.chafenqi.storage.db.entity.MaimaiMusicEntryEntity
import com.nltv.chafenqi.storage.db.entity.MaimaiVersionEntryEntity
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiGenreEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiVersionEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Local persistence of the song lists. The replace methods must be atomic. */
interface SongListLocalStore {
    fun maimaiMusic(): Flow<List<MaimaiMusicEntry>>
    fun maimaiGenres(): Flow<List<MaimaiGenreEntry>>
    fun maimaiVersions(): Flow<List<MaimaiVersionEntry>>
    fun chunithmMusic(): Flow<List<ChunithmMusicEntry>>

    suspend fun replaceMaimaiMusic(list: List<MaimaiMusicEntry>)
    suspend fun replaceMaimaiGenres(list: List<MaimaiGenreEntry>)
    suspend fun replaceMaimaiVersions(list: List<MaimaiVersionEntry>)
    suspend fun replaceChunithmMusic(list: List<ChunithmMusicEntry>)

    suspend fun clearAll()
}

class RoomSongListLocalStore(private val dao: SongListDao) : SongListLocalStore {
    constructor(db: ChafenqiDatabase) : this(db.songListDao())

    override fun maimaiMusic(): Flow<List<MaimaiMusicEntry>> =
        dao.getAllMaimaiMusic().map { list -> list.map { it.toModel() } }

    override fun maimaiGenres(): Flow<List<MaimaiGenreEntry>> =
        dao.getAllMaimaiGenres().map { list -> list.map { it.toModel() } }

    override fun maimaiVersions(): Flow<List<MaimaiVersionEntry>> =
        dao.getAllMaimaiVersions().map { list -> list.map { it.toModel() } }

    override fun chunithmMusic(): Flow<List<ChunithmMusicEntry>> =
        dao.getAllChunithmMusic().map { list -> list.map { it.toModel() } }

    override suspend fun replaceMaimaiMusic(list: List<MaimaiMusicEntry>) =
        dao.replaceAllMaimaiMusic(list.map { MaimaiMusicEntryEntity.fromModel(it) })

    override suspend fun replaceMaimaiGenres(list: List<MaimaiGenreEntry>) =
        dao.replaceAllMaimaiGenres(list.map { MaimaiGenreEntryEntity.fromModel(it) })

    override suspend fun replaceMaimaiVersions(list: List<MaimaiVersionEntry>) =
        dao.replaceAllMaimaiVersions(list.map { MaimaiVersionEntryEntity.fromModel(it) })

    override suspend fun replaceChunithmMusic(list: List<ChunithmMusicEntry>) =
        dao.replaceAllChunithmMusic(list.map { ChunithmMusicEntryEntity.fromModel(it) })

    override suspend fun clearAll() {
        dao.deleteAllMaimaiMusic()
        dao.deleteAllMaimaiGenres()
        dao.deleteAllMaimaiVersions()
        dao.deleteAllChunithmMusic()
    }
}
