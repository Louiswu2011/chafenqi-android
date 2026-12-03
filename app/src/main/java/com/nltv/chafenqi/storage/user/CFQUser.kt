package com.nltv.chafenqi.storage.user

import android.util.Log
import com.nltv.chafenqi.model.user.chunithm.UserChunithmBestScoreEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmExtraInfo
import com.nltv.chafenqi.model.user.chunithm.UserChunithmPlayerInfoEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingList
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingListEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRecentScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiBestScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiExtraInfo
import com.nltv.chafenqi.model.user.maimai.UserMaimaiPlayerInfoEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiRecentScoreEntry
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.storage.log.ChunithmLogData
import com.nltv.chafenqi.storage.log.MaimaiLogData
import com.onesignal.OneSignal
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class ChunithmRecentLineup(val entry: UserChunithmRecentScoreEntry, val tag: String)
data class MaimaiRecentLineup(val entry: UserMaimaiRecentScoreEntry, val tag: String)

class CFQUser {
    companion object {
        fun getInstance(): CFQUser = org.koin.core.context.GlobalContext.get().get()
    }

    private val tag = "CFQUser"

    var remoteOptions = CFQUserOptions()

    var token = ""
    var userId = -1L

    var username = ""
    var isPremium = false

    var mode = 1

    var maimai = Maimai()
    var chunithm = Chunithm()

    inner class Maimai {
        var info = listOf<UserMaimaiPlayerInfoEntry>()
        var best = listOf<UserMaimaiBestScoreEntry>()
        var recent = listOf<UserMaimaiRecentScoreEntry>()
        var extra = UserMaimaiExtraInfo()
        var log: MaimaiLogData? = null

        var isBasicEmpty = true
        var isExtraEmpty = true

        val aux = Aux()

        inner class Aux {
            var pastBest = listOf<UserMaimaiBestScoreEntry>()
            var newBest = listOf<UserMaimaiBestScoreEntry>()
            var pastRating: Int = 0
            var newRating: Int = 0
            var updateTime: String = ""

            var recommendList: List<MaimaiRecentLineup> = emptyList()
            var levelInfo: List<MaimaiLevelInfo> = emptyList()

            fun reset() {
                pastBest = listOf()
                newBest = listOf()
                pastRating = 0
                newRating = 0
                updateTime = ""
                recommendList = emptyList()
                levelInfo = emptyList()
            }
        }

        /** Replaces all loaded data at once. Call on the main thread. */
        fun apply(snapshot: MaimaiSnapshot) {
            info = snapshot.info
            best = snapshot.best
            recent = snapshot.recent
            extra = snapshot.extra
            log = snapshot.log
            isExtraEmpty = snapshot.isExtraEmpty
            aux.pastBest = snapshot.pastBest
            aux.newBest = snapshot.newBest
            aux.pastRating = snapshot.pastRating
            aux.newRating = snapshot.newRating
            aux.updateTime = snapshot.updateTime
            aux.recommendList = snapshot.recommendList
            aux.levelInfo = snapshot.levelInfo
            isBasicEmpty = false
            Log.i(tag, "Loaded maimai user data.")
        }

        fun reset() {
            info = emptyList()
            best = emptyList()
            recent = emptyList()
            extra = UserMaimaiExtraInfo()
            isBasicEmpty = true
            isExtraEmpty = true
            aux.reset()
            log?.reset()
        }
    }

    inner class Chunithm {
        var info = listOf<UserChunithmPlayerInfoEntry>()
        var best = listOf<UserChunithmBestScoreEntry>()
        var recent = listOf<UserChunithmRecentScoreEntry>()
        var rating = UserChunithmRatingList()
        var extra = UserChunithmExtraInfo()
        var log: ChunithmLogData? = null

        var isBasicEmpty = true
        var isExtraEmpty = true

        val aux = Aux()

        inner class Aux {
            var bestList = listOf<UserChunithmRatingListEntry>()
            var newList = listOf<UserChunithmRatingListEntry>()
            var bestRating: Double = 0.0
            var newRating: Double = 0.0
            var updateTime: String = ""

            var recommendList: List<ChunithmRecentLineup> = emptyList()
            var levelInfo: List<ChunithmLevelInfo> = emptyList()

            fun reset() {
                bestList = listOf()
                newList = listOf()
                bestRating = 0.0
                newRating = 0.0
                updateTime = ""
                recommendList = emptyList()
                levelInfo = emptyList()
            }
        }

        /** Replaces all loaded data at once. Call on the main thread. */
        fun apply(snapshot: ChunithmSnapshot) {
            info = snapshot.info
            best = snapshot.best
            recent = snapshot.recent
            rating = snapshot.rating
            extra = snapshot.extra
            log = snapshot.log
            isExtraEmpty = snapshot.isExtraEmpty
            aux.bestList = snapshot.bestList
            aux.newList = snapshot.newList
            aux.bestRating = snapshot.bestRating
            aux.newRating = snapshot.newRating
            aux.updateTime = snapshot.updateTime
            aux.recommendList = snapshot.recommendList
            aux.levelInfo = snapshot.levelInfo
            isBasicEmpty = false
            Log.i(tag, "Loaded chunithm user data.")
        }

        fun reset() {
            info = emptyList()
            best = emptyList()
            recent = emptyList()
            rating = UserChunithmRatingList()
            extra = UserChunithmExtraInfo()
            isBasicEmpty = true
            isExtraEmpty = true
            aux.reset()
            log?.reset()
        }
    }

    @OptIn(ExperimentalTime::class)
    suspend fun createProfile(authToken: String, username: String) {
        token = authToken
        this.username = username

        val userInfo = CFQServer.apiUserInfo(authToken)

        isPremium = (userInfo?.premiumUntil ?: 0L) >= Clock.System.now().epochSeconds
        userId = userInfo?.id ?: -1L

        this.remoteOptions.sync(authToken)

        Log.i(tag, "User is${if (isPremium) "" else " not"} premium")
    }

    fun clearProfile() {
        token = ""
        username = ""
        userId = -1L
        isPremium = false

        remoteOptions = CFQUserOptions()
        maimai.reset()
        chunithm.reset()
    }

    @OptIn(ExperimentalTime::class)
    suspend fun refreshPremiumStatus() {
        isPremium = (CFQServer.apiUserInfo(token)?.premiumUntil ?: 0L) >= Clock.System.now().epochSeconds
    }

    fun registerOneSignal(username: String) {
        OneSignal.login(username)
        Log.i(tag, "Registered OneSignal as external ID \"$username\".")
    }

    fun logoutOneSignal() {
        OneSignal.logout()
        Log.i(tag, "Logged out from OneSignal.")
    }
}