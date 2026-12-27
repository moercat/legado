package io.legado.app.help.update

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class TestUpdateManifestTest {
    private val hash = "ab".repeat(32)
    private val file = TestApkName(50000, hash).fileName
    private val base = "https://updates.example.invalid/var/"
    private fun json(changes: Map<String, Any> = emptyMap()): String = Gson().toJson(mapOf(
        "schemaVersion" to 1, "packageName" to "com.legado.app.debug", "versionCode" to 50000,
        "versionName" to "3.2612101600debug", "downloadUrl" to base + file, "fileName" to file,
        "sha256" to hash, "size" to 50000000, "minSdk" to 26, "createdAt" to 1796889600000,
        "changelog" to "修复和优化"
    ) + changes)
    private fun parse(changes: Map<String, Any> = emptyMap()) =
        TestUpdateManifest.parse(json(changes), base + "legado-test-latest.json")

    @Test fun `newer version uses verified download and retains metadata`() {
        val info = parse().select("com.legado.app.debug", 38521, 34)!!
        assertEquals(base + file, info.downloadUrl)
        assertEquals("修复和优化", info.updateLog)
        assertEquals(50000000L, info.size)
        assertTrue(info.isBeta)
        assertEquals(hash, info.sha256)
        assertNull(info.backupDownloadUrl)
    }

    @Test fun `equal or older manifest never offers downgrade`() {
        assertNull(parse().select("com.legado.app.debug", 50000, 34))
        assertNull(parse().select("com.legado.app.debug", 50001, 34))
    }

    @Test fun `package and minimum Android mismatch are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { parse().select("other.package", 1, 34) }
        assertThrows(IllegalArgumentException::class.java) { parse().select("com.legado.app.debug", 1, 25) }
    }

    @Test fun `download must stay in the manifest directory`() {
        for (url in listOf("https://other.invalid/$file", base + "../$file", base + file + "?x=1")) {
            assertThrows(IllegalArgumentException::class.java) { parse(mapOf("downloadUrl" to url)) }
        }
    }

    @Test fun `filename must match version code and checksum`() {
        for (changes in listOf(mapOf("sha256" to "bad"), mapOf("versionCode" to 50001),
            mapOf("fileName" to "../../test.apk"), mapOf("fileName" to "test.apk"))) {
            assertThrows(IllegalArgumentException::class.java) { parse(changes) }
        }
        assertNull(TestApkName.parse("legado-test-2147483648-$hash.apk"))
    }

    @Test fun `short checksum filename is accepted and bound to full checksum`() {
        val short = TestApkName(50000, hash).shortFileName
        val info = parse(mapOf("fileName" to short, "downloadUrl" to base + short))
            .select("com.legado.app.debug", 1, 34)!!
        assertEquals(base + short, info.downloadUrl)
        assertEquals(hash, info.sha256)
        assertThrows(IllegalArgumentException::class.java) {
            parse(mapOf("fileName" to short, "downloadUrl" to base + short, "sha256" to "cd".repeat(32)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse(mapOf("fileName" to short, "downloadUrl" to base + short, "sha256" to hash.take(12)))
        }
        assertNull(TestApkName.parse("legado-test-50000-abc.apk"))
    }

    @Test fun `invalid sizes and manifest schema are rejected`() {
        for (changes in listOf(mapOf("size" to 0), mapOf("size" to 400000000),
            mapOf("schemaVersion" to 2), mapOf("versionName" to ""))) {
            assertThrows(IllegalArgumentException::class.java) { parse(changes) }
        }
    }
}
