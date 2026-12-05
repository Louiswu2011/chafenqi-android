package com.nltv.chafenqi.storage.user

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

object AuthCacheKeys {
    val token = stringPreferencesKey("cachedToken")
    val username = stringPreferencesKey("cachedUsername")
    val isPremium = booleanPreferencesKey("cachedIsPremium")
}

data class CachedCredentials(
    val token: String = "",
    val username: String = "",
    val isPremium: Boolean = false,
)

object AuthCacheStore {
    suspend fun read(store: DataStore<Preferences>): CachedCredentials {
        val prefs = store.data.first()
        return CachedCredentials(
            token = prefs[AuthCacheKeys.token] ?: "",
            username = prefs[AuthCacheKeys.username] ?: "",
            isPremium = prefs[AuthCacheKeys.isPremium] ?: false,
        )
    }

    suspend fun saveCredentials(
        store: DataStore<Preferences>,
        token: String,
        username: String,
        isPremium: Boolean,
    ) {
        store.edit {
            it[AuthCacheKeys.token] = token
            it[AuthCacheKeys.username] = username
            it[AuthCacheKeys.isPremium] = isPremium
        }
    }

    suspend fun savePremium(
        store: DataStore<Preferences>,
        isPremium: Boolean,
    ) {
        store.edit {
            it[AuthCacheKeys.isPremium] = isPremium
        }
    }

    suspend fun clear(store: DataStore<Preferences>) {
        store.edit {
            it[AuthCacheKeys.token] = ""
            it[AuthCacheKeys.username] = ""
            it[AuthCacheKeys.isPremium] = false
        }
    }
}
