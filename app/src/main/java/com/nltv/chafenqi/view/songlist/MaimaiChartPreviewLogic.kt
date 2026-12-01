package com.nltv.chafenqi.view.songlist

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Message sent by the chart player through `ChartPlayerAndroid.postMessage`. */
sealed interface PlayerMessage {
    data object Ready : PlayerMessage
    data object Close : PlayerMessage
    data class Error(val message: String) : PlayerMessage
    /** Result of the auto bench mode; [reportJson] is the player's `report` object serialized as-is. */
    data class Bench(val reportJson: String) : PlayerMessage
}

/** Pure logic of the maimai chart preview prototype (URL building, message parsing, type mapping). */
object MaimaiChartPreviewLogic {
    const val ASSET_HOST = "appassets.androidplatform.net"
    const val BASE_URL = "https://$ASSET_HOST/assets/chart-player/index.html"

    /** Maps [MaimaiMusicEntry.type][com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry] to the player's `SD`/`DX`. */
    fun normalizeType(raw: String): String? = when (raw.trim().uppercase()) {
        "SD", "STD", "STANDARD" -> "SD"
        "DX", "DELUXE" -> "DX"
        else -> null
    }

    fun buildUrl(musicId: Int, type: String, levelIndex: Int,
        debug: Boolean = false,
        bench: Boolean = false,
        scale: Double? = null
    ): String {
        val sb = StringBuilder(BASE_URL)
            .append("?musicId=").append(musicId)
            .append("&type=").append(type)
            .append("&levelIndex=").append(levelIndex)
            .append("&fallback=sample")
        // The player only honours bench=1 together with debug=1.
        if (bench) sb.append("&bench=1")
        if (debug || bench) sb.append("&debug=1")
        if (scale != null) sb.append("&scale=").append(scale)
        return sb.toString()
    }

    fun parseMessage(json: String): PlayerMessage? {
        val obj: JsonObject = try {
            Json.parseToJsonElement(json).jsonObject
        } catch (e: Exception) {
            return null
        }
        val type = try {
            obj["type"]?.jsonPrimitive?.contentOrNull
        } catch (e: Exception) {
            null
        }
        return when (type) {
            "ready" -> PlayerMessage.Ready
            "close" -> PlayerMessage.Close
            "error" -> PlayerMessage.Error(
                try {
                    obj["message"]?.jsonPrimitive?.contentOrNull ?: ""
                } catch (e: Exception) {
                    ""
                }
            )
            "bench" -> obj["report"]?.let { PlayerMessage.Bench(it.toString()) }
            else -> null
        }
    }
}
