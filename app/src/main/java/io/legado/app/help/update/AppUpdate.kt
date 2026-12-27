package io.legado.app.help.update

import io.legado.app.help.coroutine.Coroutine
import io.legado.app.BuildConfig
import kotlinx.coroutines.CoroutineScope

object AppUpdate {

    val isTestChannel: Boolean get() = BuildConfig.DEBUG
    val isVerifiedDistribution: Boolean get() = true

    /** The test build can fetch the separately installable formal build. */
    fun checkFormal(scope: CoroutineScope): Coroutine<UpdateInfo> =
        AppUpdateManifest.checkFormal(scope)

    val defaultUpdate: AppUpdateInterface by lazy {
        AppUpdateManifest
    }

    fun checkBeta(scope: CoroutineScope): Coroutine<UpdateInfo> =
        AppUpdateManifest.checkTest(scope)

    data class UpdateInfo(
        val tagName: String,
        val updateLog: String,
        val downloadUrl: String,
        val fileName: String,
        val backupDownloadUrl: String? = null,
        val mirrorDownloadUrl: String? = null,
        val alternateMirrorDownloadUrl: String? = null,
        val size: Long = 0L,
        val createdAt: Long = 0L,
        val isBeta: Boolean = false,
        val sha256: String? = null
    )

    interface AppUpdateInterface {

        fun check(scope: CoroutineScope): Coroutine<UpdateInfo>

    }

}
