package io.legado.app.service

import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.help.IntentData
import io.legado.app.model.CheckSource
import io.legado.app.model.SourceCheckOptions
import io.legado.app.model.CheckSourceResult
import io.legado.app.model.CheckSourceStatus
import io.legado.app.model.Debug
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.mapParallel
import io.legado.app.utils.postEvent
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.net.URI
import java.util.concurrent.Executors

internal fun parseCheckSourceEndpoint(domain: String): Pair<String, Int>? {
    val rawUrl = domain.substringBefore('#')
    val uri = kotlin.runCatching { URI(rawUrl) }.getOrNull() ?: return null
    if (uri.rawAuthority.isNullOrBlank()) return null
    val url = rawUrl.toHttpUrlOrNull() ?: return null
    return url.host to url.port
}

/**
 * 校验书源
 */
class CheckSourceService : BaseService() {
    private val threadCount = 8
    private val searchCoroutine =
        Executors.newFixedThreadPool(threadCount).asCoroutineDispatcher()
    private var notificationMsg = appCtx.getString(R.string.service_starting)
    private var checkJob: Job? = null
    private var checkSessionId: Long? = null
    @Volatile
    private var latestStartId = 0
    @Volatile
    private var checkJobFinished = false
    @Volatile
    private var serviceDestroyed = false
    private var originSize = 0
    private var finishCount = 0

    private val notificationBuilder by lazy {
        NotificationCompat.Builder(this, AppConst.channelIdReadAloud)
            .setSmallIcon(R.drawable.ic_network_check)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(getString(R.string.check_book_source))
            .setContentIntent(
                activityPendingIntent<BookSourceActivity>("activity")
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            IntentAction.start -> {
                val sessionId = intent.getLongExtra(CheckSource.EXTRA_SESSION_ID, 0L)
                val selectedSources = IntentData.get<List<BookSourcePart>>(
                    intent.getStringExtra(CheckSource.EXTRA_SELECTED_SOURCES_KEY)
                )
                val options = IntentData.get<SourceCheckOptions>(intent.getStringExtra(CheckSource.EXTRA_OPTIONS_KEY))
                if (sessionId > 0L && selectedSources != null && options != null) {
                    check(selectedSources, options, sessionId)
                } else {
                    if (sessionId > 0L) {
                        finishCheckSession(sessionId)
                    }
                    stopSelf(startId)
                }
            }

            IntentAction.resume -> {
                if (checkJob?.isActive == true) upNotification() else stopSelf(startId)
            }

            IntentAction.stop -> {
                val sessionId = intent.getLongExtra(CheckSource.EXTRA_SESSION_ID, 0L)
                if (sessionId > 0L && Debug.isChecking(sessionId)) {
                    if (checkSessionId == null) {
                        finishCheckSession(sessionId)
                    } else {
                        checkJob?.cancel()
                    }
                    stopSelf(startId)
                } else if (checkJob?.isActive != true) {
                    stopSelf(startId)
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        checkJob?.cancel()
        searchCoroutine.close()
        notificationManager.cancel(NotificationId.CheckSourceService)
        serviceDestroyed = true
        finishCheckSessionIfComplete()
    }

    private fun check(
        selectedSources: List<BookSourcePart>,
        options: SourceCheckOptions,
        sessionId: Long,
    ) {
        if (checkJob?.isActive == true) {
            toastOnUi("已有书源在校验,等完成后再试")
            return
        }
        if (!Debug.markCheckServiceStarted(sessionId)) {
            if (!Debug.isChecking) stopSelf(latestStartId)
            return
        }
        checkSessionId = sessionId
        notificationBuilder.clearActions()
        notificationBuilder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.cancel),
            servicePendingIntent<CheckSourceService>(IntentAction.stop, sessionId.hashCode()) {
                putExtra(CheckSource.EXTRA_SESSION_ID, sessionId)
            }
        )
        val hostLimits = java.util.concurrent.ConcurrentHashMap<String, Semaphore>()
        val job = lifecycleScope.launch(searchCoroutine) {
            originSize = selectedSources.size
            finishCount = 0
            notificationMsg = getString(R.string.progress_show, "", 0, originSize)
            upNotification()
            interleaveSourceChecks(selectedSources) { parseCheckSourceEndpoint(it.bookSourceUrl)?.first ?: it.bookSourceUrl }
                .asFlow().mapParallel(options.parallelism) { selected ->
                currentCoroutineContext().ensureActive()
                val source = appDb.bookSourceDao.getBookSource(selected.bookSourceUrl)
                val staleReason = when {
                    source == null -> "书源已删除"
                    source.lastUpdateTime != selected.lastUpdateTime ||
                        appDb.bookSourceDao.getCheckState(source.bookSourceUrl)?.revision != selected.checkRevision ->
                        "书源已变更，校验结果未写回"
                    else -> null
                }
                if (staleReason != null) {
                    CheckCompletion(selected, null, CheckSourceResult(CheckSourceStatus.NOT_COMPLETED, staleReason))
                } else {
                    val target = requireNotNull(source)
                    val host = parseCheckSourceEndpoint(target.bookSourceUrl)?.first ?: target.bookSourceUrl
                    val limit = hostLimits.getOrPut(host) { Semaphore(1) }
                    // Waiting for the same host does not consume a source's network time budget.
                    val result = limit.withPermit { checkSource(target, options, sessionId) }
                    CheckCompletion(selected, target, result)
                }
            }.onEach { (selected, source, outcome) ->
                finishCount++
                notificationMsg = getString(R.string.progress_show,
                    source?.bookSourceName ?: selected.bookSourceName, finishCount, originSize)
                upNotification()
                currentCoroutineContext().ensureActive()
                if (source == null) {
                    Debug.recordCheckResult(sessionId, selected.bookSourceUrl, outcome)
                    return@onEach
                }
                val detail = outcome.detail
                val updated = appDb.bookSourceDao.completeCheck(
                    selected, outcome.status.name, detail, source.respondTime,
                )
                if (!updated) {
                    val detail = "校验结果未写回：书源已变更或删除"
                    Debug.updateCheckMessage(
                        sessionId,
                        source.bookSourceUrl,
                        detail,
                    )
                    Debug.recordCheckResult(
                        sessionId,
                        source.bookSourceUrl,
                        CheckSourceResult(CheckSourceStatus.NOT_COMPLETED, detail),
                    )
                } else {
                    val label = when (outcome.status) {
                        CheckSourceStatus.PASSED -> "校验成功"
                        CheckSourceStatus.FAILED -> "校验失败"
                        else -> "需复查"
                    }
                    Debug.updateFinalMessage(sessionId, source.bookSourceUrl, "$label：${outcome.detail}")
                    Debug.recordCheckResult(
                        sessionId,
                        source.bookSourceUrl,
                        CheckSourceResult(outcome.status, detail),
                    )
                }
            }.collect()
        }
        checkJob = job
        job.invokeOnCompletion {
            stopSelf(latestStartId)
            checkJobFinished = true
            finishCheckSessionIfComplete()
        }
    }

    private fun finishCheckSessionIfComplete() {
        if (checkJobFinished && serviceDestroyed) {
            checkSessionId?.let(::finishCheckSession)
        }
    }

    private fun finishCheckSession(sessionId: Long) {
        if (Debug.finishChecking(sessionId)) {
            postEvent(EventBus.CHECK_SOURCE_DONE, sessionId)
        }
    }

    private data class CheckCompletion(
        val selected: BookSourcePart,
        val source: BookSource?,
        val result: CheckSourceResult,
    )

    private suspend fun checkSource(
        source: BookSource, options: SourceCheckOptions, sessionId: Long,
    ): CheckSourceResult {
        Debug.startChecking(sessionId, source)
        val started = android.os.SystemClock.elapsedRealtime()
        val result = SourceCheckRunner(options, onStage = {
            Debug.updateCheckMessage(sessionId, source.bookSourceUrl, "正在校验：$it")
        }).run(source)
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        source.respondTime = if (result.status == CheckSourceStatus.PASSED) elapsed
            else options.timeout.coerceAtMost(Long.MAX_VALUE - elapsed) + elapsed
        return result
    }

    private fun upNotification() {
        notificationBuilder.setContentText(notificationMsg)
        notificationBuilder.setProgress(originSize, finishCount, false)
        checkSessionId?.let {
            postEvent(EventBus.CHECK_SOURCE, it to notificationMsg)
        }
        notificationManager.notify(NotificationId.CheckSourceService, notificationBuilder.build())
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        notificationBuilder.setContentText(notificationMsg)
        notificationBuilder.setProgress(originSize, finishCount, false)
        checkSessionId?.let {
            postEvent(EventBus.CHECK_SOURCE, it to notificationMsg)
        }
        startForeground(NotificationId.CheckSourceService, notificationBuilder.build())
    }

}
