package com.nltv.chafenqi.storage.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nltv.chafenqi.storage.SettingsStore.Companion.settingsStore
import kotlinx.coroutines.flow.first

enum class SongListGame { MAIMAI, CHUNITHM }

/** Persists the resource version of the song lists that were last downloaded successfully. */
interface SongListVersionStore {
    suspend fun get(game: SongListGame): String
    suspend fun set(game: SongListGame, version: String)
    suspend fun clear()
}

class DataStoreSongListVersionStore(private val context: Context) : SongListVersionStore {
    private fun key(game: SongListGame) =
        stringPreferencesKey(
            when (game) {
                SongListGame.MAIMAI -> "songListVersion_maimai"
                SongListGame.CHUNITHM -> "songListVersion_chunithm"
            },
        )

    override suspend fun get(game: SongListGame): String =
        context.settingsStore.data.first()[key(game)] ?: ""

    override suspend fun set(game: SongListGame, version: String) {
        context.settingsStore.edit { it[key(game)] = version }
    }

    override suspend fun clear() {
        context.settingsStore.edit {
            SongListGame.entries.forEach { game -> it.remove(key(game)) }
        }
    }
}
