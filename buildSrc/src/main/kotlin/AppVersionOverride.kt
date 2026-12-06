/** Version info injected by CI through -PappVersionName / -PappVersionBuild. */
data class AppVersionOverride(val name: String, val build: Int) {
    val displayName: String get() = "$name ($build)"
}

private val VERSION_NAME_REGEX = Regex("""^\d+\.\d+\.\d+$""")
private val BUILD_REGEX = Regex("""^[1-9]\d{0,8}$""")

/**
 * Returns null when neither property is given (local build keeps the auto-increment logic).
 * Both must be provided together, otherwise the build fails with a clear message.
 */
fun parseVersionOverride(name: String?, build: String?): AppVersionOverride? {
    if (name == null && build == null) return null
    require(name != null && build != null) {
        "appVersionName and appVersionBuild must be provided together (got name=$name, build=$build)"
    }
    require(VERSION_NAME_REGEX.matches(name)) {
        "appVersionName must match <major>.<minor>.<patch>, got '$name'"
    }
    require(BUILD_REGEX.matches(build)) {
        "appVersionBuild must be a positive integer, got '$build'"
    }
    return AppVersionOverride(name, build.toInt())
}
