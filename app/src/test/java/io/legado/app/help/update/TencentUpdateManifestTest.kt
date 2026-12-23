package io.legado.app.help.update

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TencentUpdateManifestTest {
    private val base = "http://124.220.71.133:8081/var/"
    private val file = FormalApkName(38521, "ab".repeat(32)).fileName

    private fun json(changes: Map<String, Any> = emptyMap()): String = Gson().toJson(mapOf(
        "schemaVersion" to 1,
        "packageName" to "com.legado.app.release",
        "versionCode" to 38521,
        "versionName" to "3.26121100",
        "downloadUrl" to base + file,
        "fileName" to file,
        "sha256" to "ab".repeat(32),
        "size" to 21969151,
        "minSdk" to 23,
        "createdAt" to 1796910000000,
        "changelog" to "正式版更新"
    ) + changes)

    @Test fun `formal manifest points to the independent release package`() {
        val manifest = TencentUpdateManifest.parse(json(), base + "legado-formal-latest.json")
        val info = manifest.select("com.legado.app.release", 0L, 34)
        assertEquals(base + file, info?.downloadUrl)
        assertFalse(info?.isBeta == true)
        assertEquals("3.26121100", info?.tagName)
        assertEquals("ab".repeat(32), info?.sha256)
    }

    @Test fun `formal manifest rejects package and directory mismatches`() {
        assertThrows(IllegalArgumentException::class.java) {
            TencentUpdateManifest.parse(json(mapOf("packageName" to "com.legado.app.debug")), base + "legado-formal-latest.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TencentUpdateManifest.parse(json(mapOf("downloadUrl" to "https://other.invalid/$file")), base + "legado-formal-latest.json")
        }
    }

    @Test fun `formal manifest keeps version selection independent from test package`() {
        val manifest = TencentUpdateManifest.parse(json(), base + "legado-formal-latest.json")
        assertTrue(manifest.select("com.legado.app.release", 0L, 23) != null)
        assertFalse(manifest.select("com.legado.app.release", 38521L, 23) != null)
    }

    @Test fun `formal short checksum filename is accepted and bound to full checksum`() {
        val short = FormalApkName(38521, "ab".repeat(32)).shortFileName
        val manifest = TencentUpdateManifest.parse(
            json(mapOf("fileName" to short, "downloadUrl" to base + short)),
            base + "legado-formal-latest.json"
        )
        assertEquals(base + short, manifest.select("com.legado.app.release", 0L, 34)?.downloadUrl)
        assertEquals("ab".repeat(32), manifest.select("com.legado.app.release", 0L, 34)?.sha256)
        assertThrows(IllegalArgumentException::class.java) {
            TencentUpdateManifest.parse(
                json(mapOf("fileName" to short, "downloadUrl" to base + short,
                    "sha256" to "cd".repeat(32))),
                base + "legado-formal-latest.json"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TencentUpdateManifest.parse(
                json(mapOf("fileName" to short, "downloadUrl" to base + short,
                    "sha256" to "ab".repeat(6))),
                base + "legado-formal-latest.json"
            )
        }
    }

    @Test fun `formal filename must bind version code and checksum`() {
        for (changes in listOf(mapOf("versionCode" to 38522), mapOf("sha256" to "00".repeat(32)),
            mapOf("fileName" to "../release.apk"), mapOf("size" to 0))) {
            assertThrows(IllegalArgumentException::class.java) {
                TencentUpdateManifest.parse(json(changes), base + "legado-formal-latest.json")
            }
        }
    }
}
