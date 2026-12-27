package io.legado.app.help.update

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class GitHubUpdateCatalogTest {
    private val hash = "ab".repeat(32)
    private fun fields(channel: GitHubUpdateChannel, code: Long = 900): Map<String, Any> {
        val file = if (channel == GitHubUpdateChannel.TEST) TestApkName(code, hash).shortFileName
            else FormalApkName(code, hash).shortFileName
        return mapOf("schemaVersion" to 1,
            "packageName" to if (channel == GitHubUpdateChannel.TEST) "com.legado.app.debug" else "com.legado.app.release",
            "versionCode" to code, "versionName" to "3.github.$code", "fileName" to file,
            "downloadUrl" to "https://github.com/moercat/legado/releases/download/${channel.prefix}$code/$file",
            "sha256" to hash, "size" to 1234, "minSdk" to 26, "createdAt" to 1, "changelog" to "migration")
    }

    private fun parse(channel: GitHubUpdateChannel, data: Map<String, Any>): AppUpdate.UpdateInfo? =
        if (channel == GitHubUpdateChannel.TEST)
            TestUpdateManifest.parse(Gson().toJson(data), channel.manifestUrl).select("com.legado.app.debug", 899, 34)
        else FormalUpdateManifest.parse(Gson().toJson(data), channel.manifestUrl).select("com.legado.app.release", 899, 34)

    @Test fun fixedChannelAttachmentsResolveToTheirOwnVersionedApk() {
        for (channel in GitHubUpdateChannel.entries) {
            val fields = fields(channel)
            assertEquals(fields["downloadUrl"], parse(channel, fields)?.downloadUrl)
        }
    }

    @Test fun channelPointersCannotRedirectToAnotherOwnerTagOrVersion() {
        for (channel in GitHubUpdateChannel.entries) {
            val fields = fields(channel)
            val original = fields["downloadUrl"].toString()
            for (bad in listOf(original.replace("/moercat/", "/other/"),
                original.replace("vc900/", "vc899/"), original + "?redirect=1",
                original.replace(channel.prefix, if (channel == GitHubUpdateChannel.TEST) "formal-vc" else "test-vc"))) {
                assertThrows(IllegalArgumentException::class.java) { parse(channel, fields + ("downloadUrl" to bad)) }
            }
        }
    }

    @Test fun manifestAndChecksumStillBindTheApkFileEvenForGithubPointers() {
        for (channel in GitHubUpdateChannel.entries) {
            assertThrows(IllegalArgumentException::class.java) {
                parse(channel, fields(channel) + ("sha256" to "cd".repeat(32)))
            }
            assertThrows(IllegalArgumentException::class.java) {
                parse(channel, fields(channel) + ("versionCode" to 901))
            }
        }
    }
}
