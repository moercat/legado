package io.legado.app.help.update

import org.junit.Assert.*
import org.junit.Test

class TencentApkIdentityTest {
    private val hash = "ab".repeat(32)
    private val test = TencentApkIdentity.parse(TestApkName(50000, hash).fileName)!!
    private val formal = TencentApkIdentity.parse(FormalApkName(38523, hash).fileName)!!

    @Test fun `test and formal package identities remain separate`() {
        assertEquals("com.legado.app.debug", test.packageName)
        assertEquals("com.legado.app.release", formal.packageName)
        assertNotEquals(test.signerSha256, formal.signerSha256)
        assertEquals(FormalApkName(38523, hash), FormalApkName.parse(FormalApkName(38523, hash).fileName))
    }

    @Test fun `first formal install is independent of a higher test version`() {
        formal.validate("com.legado.app.release", 38523, setOf(formal.signerSha256))
    }

    @Test fun `test upgrade accepts the established signature and newer version`() {
        test.validate(test.packageName, 50000, setOf(test.signerSha256), 49999, setOf(test.signerSha256))
    }

    @Test fun `release signer cannot replace the installed test application`() {
        assertThrows(IllegalArgumentException::class.java) {
            test.validate(test.packageName, 50000, setOf(formal.signerSha256), 49999, setOf(test.signerSha256))
        }
    }

    @Test fun `mismatched package version and installed signature are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            formal.validate(test.packageName, 38523, setOf(formal.signerSha256))
        }
        assertThrows(IllegalArgumentException::class.java) {
            formal.validate(formal.packageName, 38522, setOf(formal.signerSha256))
        }
        assertThrows(IllegalArgumentException::class.java) {
            formal.validate(formal.packageName, 38523, setOf(formal.signerSha256), 38524)
        }
        assertThrows(IllegalArgumentException::class.java) {
            formal.validate(formal.packageName, 38523, setOf(formal.signerSha256), 38522, setOf("other-signer"))
        }
    }

    @Test fun `short checksum filenames keep channel identity`() {
        val shortTest = TencentApkIdentity.parse(TestApkName(50000, hash).shortFileName)!!
        val shortFormal = TencentApkIdentity.parse(FormalApkName(38523, hash).shortFileName)!!
        assertEquals("com.legado.app.debug", shortTest.packageName)
        assertEquals("com.legado.app.release", shortFormal.packageName)
        assertEquals(hash.take(12), shortFormal.sha256)
        assertEquals(38523L, FormalApkName.parse(FormalApkName(38523, hash).shortFileName)?.versionCode)
    }

    @Test fun `unrecognized names and overlarge version codes are rejected`() {
        assertNull(TencentApkIdentity.parse("../../release.apk"))
        assertNull(TencentApkIdentity.parse("legado-formal-release-vc2147483648-$hash.apk"))
        assertNull(FormalApkName.parse("legado-formal-release-vc38523-invalid.apk"))
        assertNull(FormalApkName.parse("legado-formal-release-vc38523-${"a".repeat(13)}.apk"))
        assertNull(TestApkName.parse("legado-test-50000-${"a".repeat(63)}.apk"))
    }
}
