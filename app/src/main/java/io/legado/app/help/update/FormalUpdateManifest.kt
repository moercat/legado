package io.legado.app.help.update

import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Manifest for the separately installable formal APK in the same GitHub Release as its installer. */
internal data class FormalUpdateManifest(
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
        require(this.packageName == packageName) { "正式包包名不匹配" }
        if (currentCode > 0L && versionCode <= currentCode) return null
        require(minSdk <= sdk) { "正式包需要 Android API $minSdk 或更高版本" }
        return AppUpdate.UpdateInfo(
            tagName = versionName,
            updateLog = changelog,
            downloadUrl = downloadUrl,
            fileName = fileName,
            size = size,
            createdAt = createdAt,
            isBeta = false,
            sha256 = sha256,
        )
    }

    companion object {
        fun parse(json: String, manifestUrl: String): FormalUpdateManifest {
            val obj = JsonParser.parseString(json).asJsonObject
            require(obj["schemaVersion"].asInt == 1) { "不支持的正式版更新格式" }
            val packageName = obj["packageName"].asString
            require(packageName == "com.legado.app.release") { "正式包包名无效" }
            val code = obj["versionCode"].asLong
            val fileName = obj["fileName"].asString
            val hash = obj["sha256"].asString
            val parsed = FormalApkName.parse(fileName)
            require(isValidFullApkSha256(hash) && parsed?.versionCode == code &&
                hash.startsWith(parsed.sha256)) {
                "正式包文件名或校验码无效"
            }
            val endpoint = manifestUrl.toHttpUrl()
            val download = obj["downloadUrl"].asString.toHttpUrl()
            require(isAllowedUpdateDownload(endpoint, download, fileName, code, GitHubUpdateChannel.FORMAL)) { "正式包下载地址不属于当前更新目录" }
            val size = obj["size"].asLong
            val sdk = obj["minSdk"].asInt
            require(size in 1..300L * 1024 * 1024 && sdk in 23..100) { "正式包信息无效" }
            val versionName = obj["versionName"].asString
            require(versionName.isNotBlank() && versionName.length < 100) { "正式包版本名无效" }
            return FormalUpdateManifest(
                packageName, code, versionName, download.toString(), fileName, size, sdk,
                obj["createdAt"].asLong, obj["changelog"].asString.take(32_000), hash
            )
        }
    }
}
