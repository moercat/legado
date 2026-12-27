package io.legado.app.help.update

import android.content.pm.PackageManager
import android.os.Build
import io.legado.app.BuildConfig
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.newCallResponse
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object AppUpdateManifest : AppUpdate.AppUpdateInterface {
    // Separate from book-source proxies, cookies and JavaScript HTTP interceptors.
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    private suspend fun readManifest(manifestUrl: String): String = client.newCallResponse {
        url(manifestUrl)
        header("Cache-Control", "no-cache, no-store")
    }.use { response ->
        if (!response.isSuccessful) throw NoStackTraceException("更新检查失败（${response.code}）")
        response.body.byteStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 128 * 1024) { "更新信息过大" }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    internal suspend fun fetch(manifestUrl: String, packageName: String, currentCode: Long, sdk: Int,
                               expectedCode: Long? = null): AppUpdate.UpdateInfo? {
        val manifest = TestUpdateManifest.parse(readManifest(manifestUrl), manifestUrl)
        require(expectedCode == null || manifest.versionCode == expectedCode) { "测试版清单与 Release 版本不一致" }
        return manifest.select(packageName, currentCode, sdk)
    }

    override fun check(scope: CoroutineScope): Coroutine<AppUpdate.UpdateInfo> =
        if (AppUpdate.isTestChannel) checkTest(scope) else checkFormal(scope)

    fun checkTest(scope: CoroutineScope): Coroutine<AppUpdate.UpdateInfo> = Coroutine.async(scope) {
        val github = if (BuildConfig.TEST_UPDATE_URL.isBlank())
            GitHubUpdateCatalog.latest(client, GitHubUpdateChannel.TEST) else null
        fetch(github?.url ?: BuildConfig.TEST_UPDATE_URL, "com.legado.app.debug",
            installedVersionCode("com.legado.app.debug"), Build.VERSION.SDK_INT, github?.versionCode)
            ?: throw NoStackTraceException("已是最新测试版")
    }.timeout(20_000)

    fun checkFormal(scope: CoroutineScope): Coroutine<AppUpdate.UpdateInfo> = Coroutine.async(scope) {
        val github = if (BuildConfig.FORMAL_UPDATE_URL.isBlank())
            GitHubUpdateCatalog.latest(client, GitHubUpdateChannel.FORMAL) else null
        fetchFormal(github?.url ?: BuildConfig.FORMAL_UPDATE_URL,
            installedVersionCode("com.legado.app.release"), Build.VERSION.SDK_INT, github?.versionCode)
            ?: throw NoStackTraceException("已是最新正式版")
    }.timeout(20_000)

    @Suppress("DEPRECATION")
    private fun installedVersionCode(packageName: String): Long = try {
        val info = appCtx.packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    } catch (_: PackageManager.NameNotFoundException) {
        0L
    }

    internal suspend fun fetchFormal(manifestUrl: String, currentCode: Long, sdk: Int,
                                     expectedCode: Long? = null): AppUpdate.UpdateInfo? {
        val manifest = FormalUpdateManifest.parse(readManifest(manifestUrl), manifestUrl)
        require(expectedCode == null || manifest.versionCode == expectedCode) { "正式版清单与 Release 版本不一致" }
        return manifest.select("com.legado.app.release", currentCode, sdk)
    }
}
