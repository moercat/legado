package io.legado.app.help.update

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class GitHubUpdateChannel(val prefix: String, val manifestName: String) {
    FORMAL("formal-vc", "legado-formal-latest.json"),
    TEST("test-vc", "legado-test-latest.json");

    val manifestUrl: String
        get() = "https://github.com/moercat/legado/releases/latest/download/$manifestName"
}

/** Fixed manifest attachments avoid unauthenticated GitHub API rate limits. */
internal fun isAllowedUpdateDownload(
    endpoint: HttpUrl, download: HttpUrl, fileName: String, versionCode: Long,
    channel: GitHubUpdateChannel,
): Boolean {
    if (download == endpoint.resolve(fileName)) return true
    // A channel pointer in the latest formal release may point to an immutable APK in
    // another release, but only in this repository and with the exact channel/version/name.
    if (endpoint != channel.manifestUrl.toHttpUrl()) return false
    val expected = "https://github.com/moercat/legado/releases/download/${channel.prefix}$versionCode/$fileName"
    return download == expected.toHttpUrl()
}
