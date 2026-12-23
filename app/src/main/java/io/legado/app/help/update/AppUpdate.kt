package io.legado.app.help.update

import io.legado.app.help.coroutine.Coroutine
import io.legado.app.BuildConfig
import kotlinx.coroutines.CoroutineScope

object AppUpdate {

    val isTestChannel: Boolean get() = BuildConfig.DEBUG && BuildConfig.TEST_UPDATE_URL.isNotBlank()
    val isTencentChannel: Boolean get() = isTestChannel || BuildConfig.FORMAL_UPDATE_URL.isNotBlank()

    /** The test build can fetch the separately installable formal build. */
    fun checkFormal(scope: CoroutineScope): Coroutine<UpdateInfo> =
        if (isTencentChannel) AppUpdateTencent.checkFormal(scope) else defaultUpdate.check(scope)

    val defaultUpdate: AppUpdateInterface by lazy {
        if (isTencentChannel) AppUpdateTencent else AppUpdateGitHub
    }

    fun checkBeta(scope: CoroutineScope): Coroutine<UpdateInfo> =
        if (isTencentChannel) AppUpdateTencent.checkTest(scope) else AppUpdateGitHub.checkBeta(scope)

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
