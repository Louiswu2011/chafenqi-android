package com.nltv.chafenqi.updater

import java.net.URLEncoder

/**
 * Builds the portal link that is sent to WeChat. Returns null when there is no usable token.
 * Game 0 is CHUNITHM, anything else is maimai DX.
 */
fun buildUploadLink(portal: String, game: Int, token: String?, forwarding: Int? = null): String? {
    if (token.isNullOrBlank()) return null
    val base = if (portal.endsWith("/")) portal else "$portal/"
    val path = if (game == 0) "upload/chunithm" else "upload/maimai"
    val sb = StringBuilder(base).append(path)
        .append("?jwt=").append(URLEncoder.encode(token, "UTF-8"))
    if (forwarding != null) sb.append("&forwarding=").append(forwarding)
    return sb.toString()
}
