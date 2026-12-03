package com.nltv.chafenqi.view.songlist

sealed interface RangeResult

/** Inclusive byte range. */
data class ByteRange(val start: Long, val end: Long) : RangeResult {
    val length: Long get() = end - start + 1
    fun contentRange(total: Long): String = "bytes $start-$end/$total"
}

object ByteRangeParser {
    /** Range starts beyond the end of the file (416). */
    data object Unsatisfiable : RangeResult

    /** Parses a single-range `Range` header. Returns null when the header is invalid (serve the full body). */
    fun parse(header: String, total: Long): RangeResult? {
        val spec = header.trim().removePrefix("bytes=").takeIf { header.trim().startsWith("bytes=") } ?: return null
        if (spec.contains(',')) return null
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val a = spec.substring(0, dash).trim()
        val b = spec.substring(dash + 1).trim()
        if (a.isEmpty()) {
            val n = b.toLongOrNull() ?: return null
            if (n <= 0) return null
            if (total == 0L) return Unsatisfiable
            return ByteRange(maxOf(0L, total - n), total - 1)
        }
        val start = a.toLongOrNull() ?: return null
        if (start < 0) return null
        val end = if (b.isEmpty()) Long.MAX_VALUE else (b.toLongOrNull() ?: return null)
        if (end < start) return null
        if (start >= total) return Unsatisfiable
        return ByteRange(start, minOf(end, total - 1))
    }
}
