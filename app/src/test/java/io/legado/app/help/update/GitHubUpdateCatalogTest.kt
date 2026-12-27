package io.legado.app.help.update

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class GitHubUpdateCatalogTest {
    private fun release(channel: GitHubUpdateChannel, code: Long, draft: Boolean = false,
                        prerelease: Boolean = channel.prerelease, owner: String = "moercat",
                        uploaded: Boolean = true, duplicateAsset: Boolean = false): Map<String, Any> {
        val tag = "${channel.prefix}$code"
        val asset = mapOf("name" to channel.manifestName, "size" to 1024,
            "state" to if (uploaded) "uploaded" else "new",
            "browser_download_url" to "https://github.com/$owner/legado/releases/download/$tag/${channel.manifestName}")
        return mapOf("tag_name" to tag, "draft" to draft, "prerelease" to prerelease,
            "assets" to if (duplicateAsset) listOf(asset, asset) else listOf(asset))
    }

    private fun select(channel: GitHubUpdateChannel, vararg releases: Map<String, Any>) =
        GitHubUpdateCatalog.select(Gson().toJson(releases.toList()), channel)

    @Test fun channelsStayIndependentAndUseHighestVersionCode() {
        val formal = release(GitHubUpdateChannel.FORMAL, 900)
        val test = release(GitHubUpdateChannel.TEST, 901)
        assertEquals(900L, select(GitHubUpdateChannel.FORMAL, test, formal)?.versionCode)
        assertEquals(901L, select(GitHubUpdateChannel.TEST, formal, test)?.versionCode)
        assertEquals(903L, select(GitHubUpdateChannel.TEST,
            release(GitHubUpdateChannel.TEST, 902), release(GitHubUpdateChannel.TEST, 903))?.versionCode)
    }

    @Test fun ignoresDraftsWrongChannelFlagsAndUnrelatedRepositories() {
        for (candidate in listOf(
            release(GitHubUpdateChannel.FORMAL, 900, draft = true),
            release(GitHubUpdateChannel.FORMAL, 900, prerelease = true),
            release(GitHubUpdateChannel.FORMAL, 900, owner = "LegadoTeam"),
            release(GitHubUpdateChannel.FORMAL, 900, uploaded = false),
            release(GitHubUpdateChannel.FORMAL, 900, duplicateAsset = true),
            release(GitHubUpdateChannel.FORMAL, 2_100_000_001),
        )) assertNull(select(GitHubUpdateChannel.FORMAL, candidate))
        assertNull(GitHubUpdateCatalog.select("[]", GitHubUpdateChannel.TEST))
    }

    @Test fun githubManifestAndInstallerMustBelongToTheSameVersionedRelease() {
        val code = 900L
        val asset = select(GitHubUpdateChannel.TEST, release(GitHubUpdateChannel.TEST, code))!!
        val hash = "ab".repeat(32)
        val file = TestApkName(code, hash).shortFileName
        val base = asset.url.substringBeforeLast('/') + "/"
        val fields = mapOf("schemaVersion" to 1, "packageName" to "com.legado.app.debug",
            "versionCode" to code, "versionName" to "3.github.900debug", "fileName" to file,
            "downloadUrl" to base + file, "sha256" to hash, "size" to 1234,
            "minSdk" to 26, "createdAt" to 1, "changelog" to "migration")
        assertEquals(base + file,
            TestUpdateManifest.parse(Gson().toJson(fields), asset.url).select("com.legado.app.debug", 899, 34)?.downloadUrl)
        assertThrows(IllegalArgumentException::class.java) {
            TestUpdateManifest.parse(Gson().toJson(fields +
                ("downloadUrl" to (base.replace("test-vc900", "test-vc899") + file))), asset.url)
        }
    }
}
