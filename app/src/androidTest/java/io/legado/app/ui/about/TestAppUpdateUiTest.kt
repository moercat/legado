package io.legado.app.ui.about

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.app.Instrumentation
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.help.update.AppUpdateManifest
import io.legado.app.help.update.AppUpdate
import io.legado.app.help.update.TestApkName
import io.legado.app.help.update.TestApkVerifier
import io.legado.app.utils.GSON
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class TestAppUpdateUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val apk get() = File(context.applicationInfo.sourceDir)
    private val hash by lazy { apk.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } }
    private val name get() = TestApkName(AppConst.appInfo.versionCode, hash).fileName
    @Volatile private var code = 200
    @Volatile private var payload = ""
    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            if (session.uri.endsWith(".apk")) return newFixedLengthResponse(Response.Status.OK,
                "application/vnd.android.package-archive", apk.inputStream(), apk.length())
            return newFixedLengthResponse(if (code == 200) Response.Status.OK else Response.Status.SERVICE_UNAVAILABLE,
                "application/json; charset=utf-8", payload)
        }
    }
    private val base get() = "http://127.0.0.1:${server.listeningPort}/"

    @Before fun setUp() {
        server.start()
        payload = GSON.toJson(mapOf("schemaVersion" to 1, "packageName" to context.packageName,
            "versionCode" to AppConst.appInfo.versionCode, "versionName" to "本地测试版本",
            "downloadUrl" to base + name, "fileName" to name, "sha256" to hash,
            "size" to apk.length(), "minSdk" to 26, "createdAt" to System.currentTimeMillis(),
            "changelog" to "更新流程验证"))
    }

    @After fun tearDown() {
        context.stopService(Intent(context, io.legado.app.service.DownloadService::class.java))
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query()).use { cursor ->
            while (cursor.moveToNext()) {
                val url = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))
                if (url.startsWith(base)) manager.remove(cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
            }
        }
        server.stop()
        File(context.cacheDir, "test_updates").deleteRecursively()
    }

    @Test fun httpManifestOffersOnlyNewerVersionAndReportsNetworkFailure() = runBlocking {
        val current = AppConst.appInfo.versionCode
        assertNotNull(AppUpdateManifest.fetch(base + "latest.json", context.packageName, current - 1, 34))
        assertNull(AppUpdateManifest.fetch(base + "latest.json", context.packageName, current, 34))
        code = 503
        val error = runCatching { AppUpdateManifest.fetch(base + "latest.json", context.packageName, current - 1, 34) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("503"))
    }

    @Test fun verifierAcceptsCurrentSignatureAndRejectsHashAndVersionMismatch() = runBlocking {
        val file = TestApkVerifier.verify(context, Uri.fromFile(apk), name)
        assertTrue(file.isFile)
        val badHash = TestApkName(AppConst.appInfo.versionCode, "00".repeat(32)).fileName
        assertTrue(runCatching { TestApkVerifier.verify(context, Uri.fromFile(apk), badHash) }.isFailure)
        val badCode = TestApkName(AppConst.appInfo.versionCode + 1, hash).fileName
        assertTrue(runCatching { TestApkVerifier.verify(context, Uri.fromFile(apk), badCode) }.isFailure)
    }

    @Test fun updateButtonDownloadsVerifiesAndOffersSystemInstaller(): Unit = runBlocking {
        org.junit.Assume.assumeTrue(AppUpdate.isTestChannel)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow").close()
        val launched = AtomicReference<Intent?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.type != "application/vnd.android.package-archive") return null
                launched.set(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            val info = checkNotNull(AppUpdateManifest.fetch(base + "latest.json", context.packageName,
                AppConst.appInfo.versionCode - 1, 34))
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity { UpdateDialog(info).show(it.supportFragmentManager, "test-update") }
                onView(withId(R.id.btn_beta_update)).perform(click())
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                await {
                    launched.get() != null || notificationManager.activeNotifications.any {
                        it.notification.extras.getString("io.legado.app.download.file_name") == name &&
                            it.notification.contentIntent?.isActivity == true
                    }
                }
                val verified = File(context.cacheDir, "test_updates/$name")
                assertTrue(verified.isFile)
                launched.get()?.let { intent ->
                    assertEquals("content", intent.data?.scheme)
                    assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        error("No verified installer or installation notification")
    }
}
