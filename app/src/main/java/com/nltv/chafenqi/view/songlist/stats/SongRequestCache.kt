package com.nltv.chafenqi.view.songlist.stats

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class SongChartKey(
    val mode: Int,
    val musicId: Int,
    val difficulty: Int,
    val type: String = "SD",
    val statsMusicId: Int = musicId
)

// Each cache tracks one data type and is accessed by the ViewModel on Main.
internal class SongRequestCache<T : Any> {
    private val loaded = MutableStateFlow<Map<SongChartKey, Result<T>>>(emptyMap())
    private val inFlight = mutableSetOf<SongChartKey>()
    val results = loaded.asStateFlow()

    suspend fun load(chart: SongChartKey, fetch: suspend () -> T) {
        if (loaded.value[chart]?.isSuccess == true || !inFlight.add(chart)) return

        try {
            val result = try {
                Result.success(fetch())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            currentCoroutineContext().ensureActive()
            loaded.value = loaded.value + (chart to result)
        } finally {
            inFlight.remove(chart)
        }
    }
}
