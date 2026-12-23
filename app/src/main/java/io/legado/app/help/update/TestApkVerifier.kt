package io.legado.app.help.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal object TestApkVerifier {
    /** Copy to private storage before verification so public Download files cannot change afterwards. */
    @Suppress("DEPRECATION")
    suspend fun verify(
        context: Context,
        uri: Uri,
        name: String,
        expectedFullSha256: String? = null,
    ): File = withContext(Dispatchers.IO) {
        val expected = requireNotNull(TencentApkIdentity.parse(name)) { "安装包名称无效" }
        if (expectedFullSha256 != null) {
            require(isValidFullApkSha256(expectedFullSha256) &&
                expectedFullSha256.startsWith(expected.sha256)) { "安装包校验码无效" }
        }
        val directory = File(context.cacheDir, "test_updates").apply { mkdirs() }
        val target = File(directory, name)
        val part = File.createTempFile("download-", ".part", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "无法读取测试包" }
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= 300L * 1024 * 1024) { "测试包过大" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().hex()
            val valid = if (expectedFullSha256 != null) {
                actual == expectedFullSha256
            } else {
                actual.startsWith(expected.sha256)
            }
            require(valid) { "测试包校验失败，请重新下载" }
            // The platform parser expects an .apk extension on some Android versions.
            check(part.renameTo(target)) { "无法保存测试包" }
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                else PackageManager.GET_SIGNATURES
            val archive = context.packageManager.getPackageArchiveInfo(target.path, flags)
                ?: error("测试包无法解析")
            val installed = try {
                context.packageManager.getPackageInfo(expected.packageName, flags)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            expected.validate(archive.packageName, archive.code(), archive.signaturesSha256(),
                installed?.code() ?: 0L, installed?.signaturesSha256().orEmpty())
            // Keep one verified installer per channel so both notifications remain usable.
            directory.listFiles()?.filter {
                it != target && TencentApkIdentity.parse(it.name)?.packageName == expected.packageName
            }?.forEach { it.delete() }
            target
        } catch (error: Throwable) {
            target.delete()
            throw error
        } finally {
            part.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.code(): Long = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun PackageInfo.signaturesSha256(): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures)
            .orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}
