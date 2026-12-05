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
import com.nltv.chafenqi.networking.InvalidTokenException
import com.nltv.chafenqi.storage.log.ChunithmLogData
import com.nltv.chafenqi.storage.log.MaimaiLogData
import com.onesignal.OneSignal
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

data class ChunithmRecentLineup(val entry: UserChunithmRecentScoreEntry, val tag: String)
data class MaimaiRecentLineup(val entry: UserMaimaiRecentScoreEntry, val tag: String)

/** Immutable snapshot of the authenticated user's session and loaded game data. */
data class UserSnapshot(
    val token: String = "",
    val userId: Long = -1L,
    val username: String = "",
    val isPremium: Boolean = false,
    val mode: Int = 1,
    val maimai: MaimaiSnapshot = MaimaiSnapshot.EMPTY,
    val chunithm: ChunithmSnapshot = ChunithmSnapshot.EMPTY,
)

class CFQUser {
    companion object {
        fun getInstance(): CFQUser = org.koin.core.context.GlobalContext.get().get()
    }

    private val tag = "CFQUser"

    private val _state = MutableStateFlow(UserSnapshot())
    val state: StateFlow<UserSnapshot> = _state.asStateFlow()

    var remoteOptions = CFQUserOptions()

    var token: String
        get() = _state.value.token
        set(value) {
            _state.update { it.copy(token = value) }
        }

    var userId: Long
        get() = _state.value.userId
        set(value) {
            _state.update { it.copy(userId = value) }
        }

    var username: String
        get() = _state.value.username
        set(value) {
            _state.update { it.copy(username = value) }
        }

    var isPremium: Boolean
        get() = _state.value.isPremium
        set(value) {
            _state.update { it.copy(isPremium = value) }
        }

    var mode: Int
        get() = _state.value.mode
        set(value) {
            _state.update { it.copy(mode = value) }
        }

    val maimai = Maimai()
    val chunithm = Chunithm()

    inner class Maimai {
        val info: List<UserMaimaiPlayerInfoEntry>
            get() = _state.value.maimai.info
        val best: List<UserMaimaiBestScoreEntry>
            get() = _state.value.maimai.best
        val recent: List<UserMaimaiRecentScoreEntry>
            get() = _state.value.maimai.recent
        val extra: UserMaimaiExtraInfo
            get() = _state.value.maimai.extra
        val log: MaimaiLogData?
            get() = _state.value.maimai.log

        val isBasicEmpty: Boolean
            get() = _state.value.maimai.isBasicEmpty
        val isExtraEmpty: Boolean
            get() = _state.value.maimai.isExtraEmpty

        val aux = Aux()

        inner class Aux {
            val pastBest: List<UserMaimaiBestScoreEntry>
                get() = _state.value.maimai.pastBest
            val newBest: List<UserMaimaiBestScoreEntry>
                get() = _state.value.maimai.newBest
            val pastRating: Int
                get() = _state.value.maimai.pastRating
            val newRating: Int
                get() = _state.value.maimai.newRating
            val updateTime: String
                get() = _state.value.maimai.updateTime

            val recommendList: List<MaimaiRecentLineup>
                get() = _state.value.maimai.recommendList
            val levelInfo: List<MaimaiLevelInfo>
                get() = _state.value.maimai.levelInfo

            fun reset() {
                _state.update { current ->
                    current.copy(
                        maimai = current.maimai.copy(
                            pastBest = emptyList(),
                            newBest = emptyList(),
                            pastRating = 0,
                            newRating = 0,
                            updateTime = "",
                            recommendList = emptyList(),
                            levelInfo = emptyList(),
                        )
                    )
                }
            }
        }

        /** Replaces all loaded data at once. */
        fun apply(snapshot: MaimaiSnapshot) {
            val applied = snapshot.copy(isBasicEmpty = false)
            _state.update { it.copy(maimai = applied) }
            Log.i(tag, "Loaded maimai user data.")
        }

        fun reset() {
            val previous = _state.getAndUpdate { it.copy(maimai = MaimaiSnapshot.EMPTY) }
            previous.maimai.log?.reset()
        }
    }

    inner class Chunithm {
        val info: List<UserChunithmPlayerInfoEntry>
            get() = _state.value.chunithm.info
        val best: List<UserChunithmBestScoreEntry>
            get() = _state.value.chunithm.best
        val recent: List<UserChunithmRecentScoreEntry>
            get() = _state.value.chunithm.recent
        val rating: UserChunithmRatingList
            get() = _state.value.chunithm.rating
        val extra: UserChunithmExtraInfo
            get() = _state.value.chunithm.extra
        val log: ChunithmLogData?
            get() = _state.value.chunithm.log

        val isBasicEmpty: Boolean
            get() = _state.value.chunithm.isBasicEmpty
        val isExtraEmpty: Boolean
            get() = _state.value.chunithm.isExtraEmpty

        val aux = Aux()

        inner class Aux {
            val bestList: List<UserChunithmRatingListEntry>
                get() = _state.value.chunithm.bestList
            val newList: List<UserChunithmRatingListEntry>
                get() = _state.value.chunithm.newList
            val bestRating: Double
                get() = _state.value.chunithm.bestRating
            val newRating: Double
                get() = _state.value.chunithm.newRating
            val updateTime: String
                get() = _state.value.chunithm.updateTime

            val recommendList: List<ChunithmRecentLineup>
                get() = _state.value.chunithm.recommendList
            val levelInfo: List<ChunithmLevelInfo>
                get() = _state.value.chunithm.levelInfo

            fun reset() {
                _state.update { current ->
                    current.copy(
                        chunithm = current.chunithm.copy(
                            bestList = emptyList(),
                            newList = emptyList(),
                            bestRating = 0.0,
                            newRating = 0.0,
                            updateTime = "",
                            recommendList = emptyList(),
                            levelInfo = emptyList(),
                        )
                    )
                }
            }
        }

        /** Replaces all loaded data at once. */
        fun apply(snapshot: ChunithmSnapshot) {
            val applied = snapshot.copy(isBasicEmpty = false)
            _state.update { it.copy(chunithm = applied) }
            Log.i(tag, "Loaded chunithm user data.")
        }

        fun reset() {
            val previous = _state.getAndUpdate { it.copy(chunithm = ChunithmSnapshot.EMPTY) }
            previous.chunithm.log?.reset()
        }
    }

    /** Atomically commits [snapshot] only if the active session still owns [expectedToken]. */
    fun applyMaimaiIfTokenMatches(expectedToken: String, snapshot: MaimaiSnapshot): Boolean {
        val applied = snapshot.copy(isBasicEmpty = false)
        val updated = updateIfTokenMatches(expectedToken) { it.copy(maimai = applied) }
        if (updated) {
            Log.i(tag, "Loaded maimai user data.")
        }
        return updated
    }

    /** Atomically commits [snapshot] only if the active session still owns [expectedToken]. */
    fun applyChunithmIfTokenMatches(expectedToken: String, snapshot: ChunithmSnapshot): Boolean {
        val applied = snapshot.copy(isBasicEmpty = false)
        val updated = updateIfTokenMatches(expectedToken) { it.copy(chunithm = applied) }
        if (updated) {
            Log.i(tag, "Loaded chunithm user data.")
        }
        return updated
    }

    private inline fun updateIfTokenMatches(
        expectedToken: String,
        transform: (UserSnapshot) -> UserSnapshot,
    ): Boolean {
        if (expectedToken.isEmpty()) return false
        while (true) {
            val current = _state.value
            if (current.token != expectedToken) return false
            val next = transform(current)
            if (_state.compareAndSet(current, next)) return true
        }
    }

    @OptIn(ExperimentalTime::class)
    suspend fun createProfile(
        authToken: String,
        username: String,
        cachedIsPremium: Boolean = false,
        onPremiumStatusResolved: (suspend (Boolean) -> Unit)? = null,
    ) {
        _state.update { it.copy(token = authToken, username = username) }

        try {
            val userInfo = CFQServer.apiUserInfo(authToken)
            val effectivePremium: Boolean
            if (userInfo != null) {
                val premium = userInfo.premiumUntil >= Clock.System.now().epochSeconds
                val id = userInfo.id
                var updatedCurrent = false
                _state.update { current ->
                    if (current.token == authToken) {
                        updatedCurrent = true
                        current.copy(isPremium = premium, userId = id)
                    } else {
                        updatedCurrent = false
                        current
                    }
                }
                if (updatedCurrent) {
                    onPremiumStatusResolved?.invoke(premium)
                }
                effectivePremium = premium
            } else {
                _state.update { current ->
                    if (current.token == authToken) {
                        current.copy(isPremium = cachedIsPremium, userId = -1L)
                    } else {
                        current
                    }
                }
                effectivePremium = cachedIsPremium
            }

            this.remoteOptions.sync(authToken)

            Log.i(tag, "User is${if (effectivePremium) "" else " not"} premium")
        } catch (e: InvalidTokenException) {
            clearProfile()
            throw e
        }
    }

    fun clearProfile() {
        val previous = _state.getAndUpdate { current -> UserSnapshot(mode = current.mode) }
        remoteOptions = CFQUserOptions()
        previous.maimai.log?.reset()
        previous.chunithm.log?.reset()
    }

    @OptIn(ExperimentalTime::class)
    suspend fun refreshPremiumStatus() {
        val currentToken = _state.value.token
        val userInfo = CFQServer.apiUserInfo(currentToken) ?: return
        val premium = userInfo.premiumUntil >= Clock.System.now().epochSeconds
        _state.update { current ->
            if (current.token == currentToken) current.copy(isPremium = premium) else current
        }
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
