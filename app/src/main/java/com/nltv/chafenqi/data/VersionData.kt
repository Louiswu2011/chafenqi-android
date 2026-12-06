package com.nltv.chafenqi.data

import com.nltv.chafenqi.BuildConfig
import kotlinx.serialization.Serializable

@Serializable
data class VersionData(
    val androidVersionCode: String = "",
    val androidBuild: String = ""
) {
    fun isLatest(versionCode: String, buildNumber: Int): Boolean {
        return buildNumber >= (androidBuild.toIntOrNull() ?: 0)
    }

    companion object {
        /** Parses a `"<name> (<build>)"` version name such as `1.2.12 (1801)`. */
        fun fromVersionName(versionName: String): VersionData {
            val parts = versionName.split(" ")
            val build = parts[1].removePrefix("(").removeSuffix(")").toInt()
            return VersionData(parts[0], build.toString())
        }

        val current = fromVersionName(BuildConfig.VERSION_NAME)
    }
}
