package io.legado.app.help.update

import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Immutable APK names also carry the checksum into DownloadManager's result notification. */
internal data class TestApkName(val versionCode: Long, val sha256: String) {
    val fileName: String get() = "legado-test-$versionCode-$sha256.apk"
    val shortFileName: String get() = "legado-test-$versionCode-${sha256.take(12)}.apk"

    companion object {
        fun parse(name: String): TestApkName? {
            val match = Regex("legado-test-([1-9][0-9]{0,9})-([a-f0-9]{12}|[a-f0-9]{64})\\.apk")
                .matchEntire(name) ?: return null
            val code = match.groupValues[1].toLong()
            if (code > 2_100_000_000L) return null
            return TestApkName(code, match.groupValues[2])
        }
    }
}

internal data class FormalApkName(val versionCode: Long, val sha256: String) {
    val fileName: String get() = "legado-formal-release-vc$versionCode-$sha256.apk"
    val shortFileName: String get() = "legado-formal-release-vc$versionCode-${sha256.take(12)}.apk"

    companion object {
        fun parse(name: String): FormalApkName? {
            val match = Regex("legado-formal-release-vc([1-9][0-9]{0,9})-([a-f0-9]{12}|[a-f0-9]{64})\\.apk")
                .matchEntire(name) ?: return null
            val code = match.groupValues[1].toLong()
            if (code > 2_100_000_000L) return null
            return FormalApkName(code, match.groupValues[2])
        }
    }
}

internal fun isValidFullApkSha256(value: String): Boolean =
    value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

/** Both channels keep their established package and signer, including first-time installs. */
internal data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    val sha256: String,
    val signerSha256: String,
) {
    fun validate(packageName: String, versionCode: Long, signers: Set<String>,
                 installedCode: Long = 0, installedSigners: Set<String> = emptySet()) {
        require(this.packageName == packageName) { "安装包包名不匹配" }
        require(this.versionCode == versionCode && versionCode >= installedCode) { "安装包版本不匹配或低于已安装版本" }
        require(signers == setOf(signerSha256) && (installedSigners.isEmpty() || signers == installedSigners)) {
            "安装包签名不匹配，无法覆盖安装"
        }
    }

    companion object {
        fun parse(name: String): ApkIdentity? {
            TestApkName.parse(name)?.let {
                return ApkIdentity("com.legado.app.debug", it.versionCode, it.sha256,
                    "3bd5f9f720d5429ac89aa079ccb3613b3ca320c2fc4c92dfec93b93ae20f4f8a")
            }
            FormalApkName.parse(name)?.let {
                return ApkIdentity("com.legado.app.release", it.versionCode, it.sha256,
                    "93a28468b0f69e8d14c8a99ab45841cef902bbba3761bbfee02e67cba801563e")
            }
            return null
        }
    }
}

internal data class TestUpdateManifest(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val downloadUrl: String,
    val fileName: String,
    val size: Long,
    val minSdk: Int,
    val createdAt: Long,
    val changelog: String,
    val sha256: String,
) {
    fun select(packageName: String, currentCode: Long, sdk: Int): AppUpdate.UpdateInfo? {
        require(this.packageName == packageName) { "测试包包名不匹配" }
        if (versionCode <= currentCode) return null
        require(minSdk <= sdk) { "新测试包需要 Android API $minSdk 或更高版本" }
        return AppUpdate.UpdateInfo(versionName, changelog, downloadUrl, fileName,
            size = size, createdAt = createdAt, isBeta = true, sha256 = sha256)
    }

    companion object {
        fun parse(json: String, manifestUrl: String): TestUpdateManifest {
            val obj = JsonParser.parseString(json).asJsonObject
            require(obj["schemaVersion"].asInt == 1) { "不支持的测试更新格式" }
            require(obj["packageName"].asString == "com.legado.app.debug") { "测试包包名无效" }
            val code = obj["versionCode"].asLong
            val hash = obj["sha256"].asString
            val name = obj["fileName"].asString
            val parsed = TestApkName.parse(name)
            require(isValidFullApkSha256(hash) && parsed?.versionCode == code &&
                hash.startsWith(parsed.sha256)) {
                "测试包文件名或校验码无效"
            }
            val endpoint = manifestUrl.toHttpUrl()
            val download = obj["downloadUrl"].asString.toHttpUrl()
            require(isAllowedUpdateDownload(endpoint, download, name, code, GitHubUpdateChannel.TEST)) { "测试包下载地址不属于当前更新目录" }
            val size = obj["size"].asLong
            val sdk = obj["minSdk"].asInt
            require(size in 1..300L * 1024 * 1024 && sdk in 23..100) { "测试包信息无效" }
            val versionName = obj["versionName"].asString
            require(versionName.isNotBlank() && versionName.length < 100) { "测试包版本名无效" }
            return TestUpdateManifest(obj["packageName"].asString, code, versionName,
                download.toString(), name, size, sdk, obj["createdAt"].asLong,
                obj["changelog"].asString.take(32_000), hash)
        }
    }
}
