package io.legado.app.help.update

import com.google.gson.JsonParser
import io.legado.app.help.http.newCallResponse
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream

internal enum class GitHubUpdateChannel(val prefix: String, val manifestName: String, val prerelease: Boolean) {
    FORMAL("formal-vc", "legado-formal-latest.json", false),
    TEST("test-vc", "legado-test-latest.json", true),
}

internal data class GitHubManifestAsset(val url: String, val versionCode: Long)

/** Only accept our own published channel manifests; ignore drafts and unrelated upstream assets. */
internal object GitHubUpdateCatalog {
    const val REPOSITORY = "moercat/legado"
    private const val MAX_CATALOG_BYTES = 4 * 1024 * 1024

    fun select(json: String, channel: GitHubUpdateChannel): GitHubManifestAsset? {
        val tagPattern = Regex("${channel.prefix}([1-9][0-9]{0,9})")
        return JsonParser.parseString(json).asJsonArray.mapNotNull { entry ->
            val release = entry.asJsonObject
            if (release["draft"]?.asBoolean != false ||
                release["prerelease"]?.asBoolean != channel.prerelease) return@mapNotNull null
            val tag = release["tag_name"]?.asString ?: return@mapNotNull null
            val match = tagPattern.matchEntire(tag) ?: return@mapNotNull null
            val code = match.groupValues[1].toLong()
            if (code > 2_100_000_000L) return@mapNotNull null
            val expected = "https://github.com/$REPOSITORY/releases/download/$tag/${channel.manifestName}"
            val assets = release["assets"]?.asJsonArray ?: return@mapNotNull null
            val asset = assets.map { it.asJsonObject }.singleOrNull {
                it["name"]?.asString == channel.manifestName
            } ?: return@mapNotNull null
            if (asset["state"]?.asString != "uploaded" ||
                asset["size"]?.asLong !in 1..128 * 1024L ||
                asset["browser_download_url"]?.asString != expected) return@mapNotNull null
            GitHubManifestAsset(expected, code)
        }.maxByOrNull { it.versionCode }
    }

    suspend fun latest(client: OkHttpClient, channel: GitHubUpdateChannel): GitHubManifestAsset {
        // A busy test channel must not hide an older formal release on a later page.
        for (page in 1..10) {
            val body = client.newCallResponse {
                url("https://api.github.com/repos/$REPOSITORY/releases?per_page=100&page=$page")
                header("Accept", "application/vnd.github+json")
                header("Cache-Control", "no-cache")
            }.use { response ->
                check(response.isSuccessful) { "GitHub 更新检查失败（${response.code}）" }
                response.body.byteStream().use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(out.size() + count <= MAX_CATALOG_BYTES) { "GitHub 更新列表过大" }
                        out.write(buffer, 0, count)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }
            select(body, channel)?.let { return it }
            if (JsonParser.parseString(body).asJsonArray.size() < 100) break
        }
        error(if (channel == GitHubUpdateChannel.FORMAL) "尚未发布 GitHub 正式版" else "尚未发布 GitHub 测试版")
    }
}
