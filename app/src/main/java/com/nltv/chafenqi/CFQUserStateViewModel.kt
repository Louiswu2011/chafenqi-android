package com.nltv.chafenqi

import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.google.firebase.crashlytics.crashlytics
import com.google.firebase.Firebase
import com.nltv.chafenqi.model.user.chunithm.UserChunithmBestScoreEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmExtraInfo
import com.nltv.chafenqi.model.user.chunithm.UserChunithmPlayerInfoEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingList
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRecentScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiBestScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiExtraInfo
import com.nltv.chafenqi.model.user.maimai.UserMaimaiPlayerInfoEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiRecentScoreEntry
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.storage.user.UserSnapshot
import com.nltv.chafenqi.storage.user.buildChunithmSnapshot
import com.nltv.chafenqi.storage.user.buildMaimaiSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

class CFQUserStateViewModel : ViewModel() {
    val user = CFQUser.getInstance()
    val userState: StateFlow<UserSnapshot> = user.state
    var isLoggedIn by mutableStateOf(false)
    var isRefreshing by mutableStateOf(false)

    fun logout() {
        user.clearProfile()
        Firebase.crashlytics.setUserId("")
        isLoggedIn = false
    }

    /**
     * Loads everything in the background and replaces the user's data in one step on the main thread.
     * If any basic request fails the existing data is left untouched.
     */
    suspend fun loadMaimaiData(context: Context) {
        val tag = "Login.User.MaimaiData"
        val currentSnapshot = user.state.value
        val token = currentSnapshot.token
        val isPremium = currentSnapshot.isPremium
        val existingExtra = if (!currentSnapshot.maimai.isExtraEmpty) currentSnapshot.maimai.extra else null
        val is24Hour = DateFormat.is24HourFormat(context)
        val repo = ChafenqiApplication.getRepository()

        val snapshot = withContext(Dispatchers.IO) {
            try {
                val (infoString, bestString, recentString) = coroutineScope {
                    val info = async { CFQServer.apiMaimai("info", token) }
                    val best = async { CFQServer.apiMaimai("best", token) }
                    val recent = async { CFQServer.apiMaimai("recent", token) }
                    Triple(info.await(), best.await(), recent.await())
                }
                val info: List<UserMaimaiPlayerInfoEntry> = CFQServer.decoder.decodeFromString(infoString)
                val best: List<UserMaimaiBestScoreEntry> = CFQServer.decoder.decodeFromString(bestString)
                val recent = CFQServer.decoder
                    .decodeFromString<List<UserMaimaiRecentScoreEntry>>(recentString)
                    .sortedByDescending { it.timestamp }
                Log.i(tag, "Loaded user maimai basic data.")

                var extra: UserMaimaiExtraInfo? = existingExtra
                if (isPremium) {
                    try {
                        extra = CFQServer.decoder.decodeFromString<UserMaimaiExtraInfo>(CFQServer.apiMaimai("extra", token))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.printStackTrace()
                        Log.e(tag, "Error loading user maimai premium data.")
                    }
                }

                withContext(Dispatchers.Default) {
                    buildMaimaiSnapshot(
                        info, best, recent, extra,
                        repo.maimaiMusicList.value, repo.maimaiMusicMap.value, is24Hour,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Firebase.crashlytics.apply {
                    setCustomKey("error_location", "maimai_data_loading")
                    setCustomKey("error_type", e::class.simpleName ?: "Unknown")
                    recordException(e)
                }
                Log.e(tag, "User maimai data is empty, skipping...")
                null
            }
        }

        if (snapshot != null) {
            withContext(Dispatchers.Main.immediate) { user.applyMaimaiIfTokenMatches(token, snapshot) }
        }
    }

    suspend fun loadChunithmData(context: Context) {
        val tag = "Login.User.ChunithmData"
        val currentSnapshot = user.state.value
        val token = currentSnapshot.token
        val isPremium = currentSnapshot.isPremium
        val existingExtra = if (!currentSnapshot.chunithm.isExtraEmpty) currentSnapshot.chunithm.extra else null
        val is24Hour = DateFormat.is24HourFormat(context)
        val repo = ChafenqiApplication.getRepository()

        val snapshot = withContext(Dispatchers.IO) {
            try {
                val strings = coroutineScope {
                    val info = async { CFQServer.apiChunithm("info", token) }
                    val best = async { CFQServer.apiChunithm("best", token) }
                    val recent = async { CFQServer.apiChunithm("recent", token) }
                    val rating = async { CFQServer.apiChunithm("rating", token) }
                    listOf(info.await(), best.await(), recent.await(), rating.await())
                }
                val info: List<UserChunithmPlayerInfoEntry> = CFQServer.decoder.decodeFromString(strings[0])
                val best: List<UserChunithmBestScoreEntry> = CFQServer.decoder.decodeFromString(strings[1])
                val recent = CFQServer.decoder
                    .decodeFromString<List<UserChunithmRecentScoreEntry>>(strings[2])
                    .sortedByDescending { it.timestamp }
                val rating: UserChunithmRatingList = CFQServer.decoder.decodeFromString(strings[3])
                Log.i(tag, "Loaded user chunithm basic data.")

                var extra: UserChunithmExtraInfo? = existingExtra
                if (isPremium) {
                    try {
                        extra = CFQServer.decoder.decodeFromString<UserChunithmExtraInfo>(CFQServer.apiChunithm("extra", token))
                        Log.i(tag, "Loaded user chunithm premium data.")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.printStackTrace()
                        Log.e(tag, "Error loading user chunithm premium data.")
                    }
                }

                withContext(Dispatchers.Default) {
                    buildChunithmSnapshot(
                        info, best, recent, rating, extra,
                        repo.chunithmMusicList.value, repo.chunithmMusicMap.value, is24Hour,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Firebase.crashlytics.apply {
                    setCustomKey("error_location", "chunithm_data_loading")
                    setCustomKey("error_type", e::class.simpleName ?: "Unknown")
                    recordException(e)
                }
                Log.e(tag, "User chunithm data is empty, skipping...")
                null
            }
        }

        if (snapshot != null) {
            withContext(Dispatchers.Main.immediate) { user.applyChunithmIfTokenMatches(token, snapshot) }
        }
    }
}

val LocalUserState = compositionLocalOf<CFQUserStateViewModel> { error("User state not found.") }