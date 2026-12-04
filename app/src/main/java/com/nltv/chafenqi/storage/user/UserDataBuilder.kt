package com.nltv.chafenqi.storage.user

import com.nltv.chafenqi.extension.CHUNITHM_LEVEL_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_LEVEL_STRINGS
import com.nltv.chafenqi.extension.RATE_STRINGS_CHUNITHM
import com.nltv.chafenqi.extension.RATE_STRINGS_MAIMAI
import com.nltv.chafenqi.extension.cutForRating
import com.nltv.chafenqi.extension.rating
import com.nltv.chafenqi.extension.toRateString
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
import com.nltv.chafenqi.storage.log.ChunithmLogData
import com.nltv.chafenqi.storage.log.MaimaiLogData
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val nameplateDateTimeFormatterWithIndicator: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd hh:mm a")
private val nameplateDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun formatUpdateTime(timestamp: Long?, is24Hour: Boolean): String =
    timestamp?.let {
        Instant
            .ofEpochSecond(it)
            .atZone(ZoneId.systemDefault())
            .toLocalDateTime()
            .format(if (is24Hour) nameplateDateFormatter else nameplateDateTimeFormatterWithIndicator)
    } ?: ""

/** Immutable result of loading and post-processing a user's maimai data. */
data class MaimaiSnapshot(
    val info: List<UserMaimaiPlayerInfoEntry>,
    val best: List<UserMaimaiBestScoreEntry>,
    val recent: List<UserMaimaiRecentScoreEntry>,
    val extra: UserMaimaiExtraInfo,
    val isExtraEmpty: Boolean,
    val log: MaimaiLogData?,
    val isBasicEmpty: Boolean = false,
    val pastBest: List<UserMaimaiBestScoreEntry> = emptyList(),
    val newBest: List<UserMaimaiBestScoreEntry> = emptyList(),
    val pastRating: Int = 0,
    val newRating: Int = 0,
    val updateTime: String = "",
    val recommendList: List<MaimaiRecentLineup> = emptyList(),
    val levelInfo: List<MaimaiLevelInfo> = emptyList(),
) {
    companion object {
        val EMPTY = MaimaiSnapshot(
            info = emptyList(),
            best = emptyList(),
            recent = emptyList(),
            extra = UserMaimaiExtraInfo(),
            isExtraEmpty = true,
            log = null,
            isBasicEmpty = true,
        )
    }
}

/** Immutable result of loading and post-processing a user's chunithm data. */
data class ChunithmSnapshot(
    val info: List<UserChunithmPlayerInfoEntry>,
    val best: List<UserChunithmBestScoreEntry>,
    val recent: List<UserChunithmRecentScoreEntry>,
    val rating: UserChunithmRatingList,
    val extra: UserChunithmExtraInfo,
    val isExtraEmpty: Boolean,
    val log: ChunithmLogData?,
    val isBasicEmpty: Boolean = false,
    val bestList: List<UserChunithmRatingListEntry> = emptyList(),
    val newList: List<UserChunithmRatingListEntry> = emptyList(),
    val bestRating: Double = 0.0,
    val newRating: Double = 0.0,
    val updateTime: String = "",
    val recommendList: List<ChunithmRecentLineup> = emptyList(),
    val levelInfo: List<ChunithmLevelInfo> = emptyList(),
) {
    companion object {
        val EMPTY = ChunithmSnapshot(
            info = emptyList(),
            best = emptyList(),
            recent = emptyList(),
            rating = UserChunithmRatingList(),
            extra = UserChunithmExtraInfo(),
            isExtraEmpty = true,
            log = null,
            isBasicEmpty = true,
        )
    }
}

/**
 * Associates scores with songs and computes all derived data. Pure apart from filling the
 * transient fields of the given score entries, so calling it twice with the same input gives equal results.
 */
fun buildMaimaiSnapshot(
    info: List<UserMaimaiPlayerInfoEntry>,
    best: List<UserMaimaiBestScoreEntry>,
    recent: List<UserMaimaiRecentScoreEntry>,
    extra: UserMaimaiExtraInfo?,
    musicList: List<MaimaiMusicEntry>,
    musicMap: Map<Int, MaimaiMusicEntry>,
    is24Hour: Boolean,
): MaimaiSnapshot {
    val extraInfo = extra ?: UserMaimaiExtraInfo()
    val isExtraEmpty = extra == null
    if (musicList.isEmpty()) {
        return MaimaiSnapshot(info, best, recent, extraInfo, isExtraEmpty, log = null)
    }

    // Entries whose song is unknown are dropped.
    val knownBest = best.filter { entry ->
        musicMap[entry.musicId]?.let { entry.associate(it) } != null
    }
    val knownRecent = recent.filter { entry ->
        musicMap[entry.musicId]?.let { entry.associate(it) } != null
    }

    val pastIds = musicList.filterNot { it.basicInfo.isNew }.mapTo(HashSet()) { it.musicId }
    val (pastBestAll, newBestAll) = knownBest.partition { it.musicId in pastIds }
    val pastBest = pastBestAll.sortedByDescending { it.rating() }.take(35)
    val newBest = newBestAll.sortedByDescending { it.rating() }.take(15)

    val mostRecent = knownRecent.take(30).toMutableList()
    val recommend = mutableListOf<MaimaiRecentLineup>()
    mostRecent.firstOrNull { it.judgeStatus == "applus" }
        ?.also { recommend.add(MaimaiRecentLineup(it, "AP+")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.firstOrNull { it.judgeStatus == "ap" }
        ?.also { recommend.add(MaimaiRecentLineup(it, "AP")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.firstOrNull { it.judgeStatus.startsWith("fc") || it.judgeStatus.startsWith("fs") }
        ?.also { recommend.add(MaimaiRecentLineup(it, "FC")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.maxByOrNull { it.achievements }
        ?.also { recommend.add(MaimaiRecentLineup(it, "高分")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.maxByOrNull { it.timestamp }
        ?.also { recommend.add(MaimaiRecentLineup(it, "最近一首")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.filter { it.newRecord }
        .maxByOrNull { it.timestamp }
        ?.also { recommend.add(MaimaiRecentLineup(it, "新纪录")) }

    val levelInfo = MAIMAI_LEVEL_STRINGS.mapIndexed { index, level ->
        val levelMusicEntries = musicList.filter { it.level.contains(level) }
        val playedBestEntries = knownBest.filter { it.level == level }
        val playedMusicEntries = playedBestEntries.mapTo(HashSet()) { it.associatedMusicEntry }
        val notPlayedMusicEntries = levelMusicEntries.filterNot { playedMusicEntries.contains(it) }
        val entryPerRate = mutableListOf<Int>()
        RATE_STRINGS_MAIMAI.forEach { rate ->
            if (rate == "其他") {
                entryPerRate.add(playedBestEntries.count { it.achievements < 94f })
            } else {
                entryPerRate.add(playedBestEntries.count { it.rateString == rate })
            }
        }
        entryPerRate.add(notPlayedMusicEntries.size)

        MaimaiLevelInfo(
            levelString = level,
            levelIndex = index,
            playedBestEntries = playedBestEntries,
            notPlayedMusicEntries = notPlayedMusicEntries,
            musicCount = levelMusicEntries.size,
            entryPerRate = entryPerRate,
        )
    }

    return MaimaiSnapshot(
        info = info,
        best = knownBest,
        recent = knownRecent,
        extra = extraInfo,
        isExtraEmpty = isExtraEmpty,
        log = MaimaiLogData(recentEntries = knownRecent, deltaEntries = info),
        pastBest = pastBest,
        newBest = newBest,
        pastRating = pastBest.sumOf { it.rating() },
        newRating = newBest.sumOf { it.rating() },
        updateTime = formatUpdateTime(info.lastOrNull()?.timestamp, is24Hour),
        recommendList = recommend,
        levelInfo = levelInfo,
    )
}

fun buildChunithmSnapshot(
    info: List<UserChunithmPlayerInfoEntry>,
    best: List<UserChunithmBestScoreEntry>,
    recent: List<UserChunithmRecentScoreEntry>,
    rating: UserChunithmRatingList,
    extra: UserChunithmExtraInfo?,
    musicList: List<ChunithmMusicEntry>,
    musicMap: Map<Int, ChunithmMusicEntry>,
    is24Hour: Boolean,
): ChunithmSnapshot {
    val extraInfo = extra ?: UserChunithmExtraInfo()
    val isExtraEmpty = extra == null
    if (musicList.isEmpty()) {
        return ChunithmSnapshot(info, best, recent, rating, extraInfo, isExtraEmpty, log = null)
    }

    // Entries whose song is unknown, or which are WORLD'S END songs, are dropped.
    val knownBest = best.filter { entry ->
        musicMap[entry.musicId]?.takeUnless { it.isWE }?.let { entry.associate(it) } != null
    }
    val knownRecent = recent.filter { entry ->
        musicMap[entry.musicId]?.takeUnless { it.isWE }?.let { entry.associate(it) } != null
    }
    val knownRating = rating.copy(
        best = rating.best.filter { entry ->
            musicMap[entry.musicId]?.takeUnless { it.isWE }?.let { entry.associate(it) } != null
        },
        new = rating.new.filter { entry ->
            musicMap[entry.musicId]?.takeUnless { it.isWE }?.let { entry.associate(it) } != null
        },
        candidate = rating.candidate.filter { entry ->
            musicMap[entry.musicId]?.takeUnless { it.isWE }?.let { entry.associate(it) } != null
        },
    )

    val bestSlice = knownRating.best
    val newSlice = knownRating.new
    val bestRating =
        if (bestSlice.isEmpty()) 0.0 else (bestSlice.sumOf { it.rating() } / 30).cutForRating()
    val newRating =
        if (newSlice.isEmpty()) 0.0 else (newSlice.sumOf { it.rating() } / 20).cutForRating()

    val mostRecent = knownRecent.take(30).toMutableList()
    val recommend = mutableListOf<ChunithmRecentLineup>()
    mostRecent.firstOrNull { it.score == 1010000 }
        ?.also { recommend.add(ChunithmRecentLineup(it, "理论值")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.firstOrNull { it.judgeStatus == "alljustice" }
        ?.also { recommend.add(ChunithmRecentLineup(it, "AJ")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.firstOrNull { it.judgeStatus.contains("fullcombo") || it.chainStatus.contains("fullchain") }
        ?.also { recommend.add(ChunithmRecentLineup(it, "FC")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.maxByOrNull { it.score }
        ?.also { recommend.add(ChunithmRecentLineup(it, "高分")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.maxByOrNull { it.timestamp }
        ?.also { recommend.add(ChunithmRecentLineup(it, "最近一首")) }
        ?.also { mostRecent.remove(it) }
    mostRecent.filter { it.newRecord }
        .maxByOrNull { it.timestamp }
        ?.also { recommend.add(ChunithmRecentLineup(it, "新纪录")) }

    val levelInfo = CHUNITHM_LEVEL_STRINGS.mapIndexed { index, level ->
        val levelMusicEntries = musicList.filter { it.charts.levels.contains(level) }
        val playedBestEntries =
            knownBest.filter { it.associatedMusicEntry.charts.levels.getOrNull(it.levelIndex) == level }
        val playedMusicEntries = playedBestEntries.mapTo(HashSet()) { it.associatedMusicEntry }
        val notPlayedMusicEntries = levelMusicEntries.filterNot { playedMusicEntries.contains(it) }
        val entryPerRate = mutableListOf<Int>()
        RATE_STRINGS_CHUNITHM.forEach { rate ->
            if (rate == "其他") {
                entryPerRate.add(playedBestEntries.count { it.score < 975000 })
            } else {
                entryPerRate.add(playedBestEntries.count { it.score.toRateString() == rate })
            }
        }
        entryPerRate.add(notPlayedMusicEntries.size)

        ChunithmLevelInfo(
            levelString = level,
            levelIndex = index,
            playedBestEntries = playedBestEntries,
            notPlayedMusicEntries = notPlayedMusicEntries,
            musicCount = levelMusicEntries.size,
            entryPerRate = entryPerRate,
        )
    }

    return ChunithmSnapshot(
        info = info,
        best = knownBest,
        recent = knownRecent,
        rating = knownRating,
        extra = extraInfo,
        isExtraEmpty = isExtraEmpty,
        log = ChunithmLogData(recentEntries = knownRecent, deltaEntries = info),
        bestList = bestSlice,
        newList = newSlice,
        bestRating = bestRating,
        newRating = newRating,
        updateTime = formatUpdateTime(info.lastOrNull()?.timestamp, is24Hour),
        recommendList = recommend,
        levelInfo = levelInfo,
    )
}

// --- association helpers (fill the transient fields; return the entry for chaining) ---

private fun UserMaimaiBestScoreEntry.associate(music: MaimaiMusicEntry): UserMaimaiBestScoreEntry {
    associatedMusicEntry = music
    cachedConstant = music.constants.getOrElse(levelIndex) { 0.0 }
    return this
}

private fun UserMaimaiRecentScoreEntry.associate(music: MaimaiMusicEntry): UserMaimaiRecentScoreEntry {
    associatedMusicEntry = music
    cachedConstant = music.constants.getOrElse(levelIndex) { 0.0 }
    return this
}

private fun UserChunithmBestScoreEntry.associate(music: ChunithmMusicEntry): UserChunithmBestScoreEntry {
    associatedMusicEntry = music
    cachedConstant = music.charts.constants.getOrElse(levelIndex) { 0.0 }
    return this
}

private fun UserChunithmRecentScoreEntry.associate(music: ChunithmMusicEntry): UserChunithmRecentScoreEntry {
    associatedMusicEntry = music
    cachedConstant = music.charts.constants.getOrElse(levelIndex) { 0.0 }
    return this
}

private fun UserChunithmRatingListEntry.associate(music: ChunithmMusicEntry): UserChunithmRatingListEntry {
    associatedMusicEntry = music
    cachedConstant = music.charts.constants.getOrElse(levelIndex) { 0.0 }
    return this
}
