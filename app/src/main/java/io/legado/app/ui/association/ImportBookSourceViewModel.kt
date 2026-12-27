package io.legado.app.ui.association

import android.app.Application
import android.net.Uri
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.BookSourceCleaning
import io.legado.app.model.ReadBook
import io.legado.app.model.RuleUpdate
import io.legado.app.model.jsSource.JsSourceConfig
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.isUri
import io.legado.app.utils.runCatchingCancellable
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.coroutineContext


internal data class ImportBookSourceStatus(
    val isNew: Boolean,
    val isUpdate: Boolean,
) {
    val shouldSelect: Boolean
        get() = isNew || isUpdate
}

internal fun resolveImportBookSourceStatus(
    importedLastUpdateTime: Long,
    localLastUpdateTime: Long?,
): ImportBookSourceStatus {
    return ImportBookSourceStatus(
        isNew = localLastUpdateTime == null,
        isUpdate = localLastUpdateTime != null && localLastUpdateTime < importedLastUpdateTime,
    )
}

internal fun resolveImportSourceSelection(
    status: ImportBookSourceStatus,
    manualSelection: Boolean?,
    selectExisting: Boolean = false,
): Boolean {
    return manualSelection ?: (selectExisting || status.shouldSelect)
}

class ImportBookSourceViewModel(app: Application) : BaseViewModel(app) {
    init {
        AppConfig.migrateImportLastGroups()
    }
    private val groupType = AppConfig.ImportGroupType.BOOK_SOURCE
    var isAddGroup = AppConfig.importRememberGroup && AppConfig.importLastGroupAdd(groupType)
    var groupName: String? = AppConfig.importLastGroup(groupType)
        .takeIf { AppConfig.importRememberGroup }
    var searchQuery = ""
    val errorLiveData = MutableLiveData<String>()
    val successLiveData = MutableLiveData<Int>()
    val sourceUpdatePending = MutableLiveData(false)
    val importFinished = MutableLiveData(false)
    val importSummary = MutableLiveData<String>()
    private var reimportBookUrl: String? = null
    private var reimportSourceUrl: String? = null

    val allSources = arrayListOf<BookSource>()
    private val sourceCandidates = arrayListOf<BookSourceImportCandidate>()
    val checkSources = arrayListOf<BookSourcePart?>()
    val selectStatus = arrayListOf<Boolean>()
    val newSourceStatus = arrayListOf<Boolean>()
    val updateSourceStatus = arrayListOf<Boolean>()
    private val manualSelections = arrayListOf<Boolean?>()
    private val importReviews = arrayListOf<BookSourceImportReview>()
    private val importProbeResults = hashMapOf<Int, Pair<String, BookSourceImportProbeResult>>()
    private var importStarted = false
    var automaticSourceReplacement = AppConfig.importReplaceSource
        private set
    private val manualRuleIds = hashMapOf<Int, List<Long>>()
    val useSourceReplacement: Boolean
        get() = automaticSourceReplacement || manualRuleIds.isNotEmpty()

    val isSelectAll: Boolean
        get() {
            selectStatus.forEachIndexed { index, selected ->
                if (canImportSource(index) && !selected) {
                    return false
                }
            }
            return true
        }

    val isSelectAllNew: Boolean
        get() {
            newSourceStatus.forEachIndexed { index, b ->
                if (b && canImportSource(index) && !selectStatus[index]) {
                    return false
                }
            }
            return true
        }

    val isSelectAllUpdate: Boolean
        get() {
            updateSourceStatus.forEachIndexed { index, b ->
                if (b && canImportSource(index) && !selectStatus[index]) {
                    return false
                }
            }
            return true
        }

    val selectCount: Int
        get() {
            var count = 0
            selectStatus.forEach {
                if (it) {
                    count++
                }
            }
            return count
        }

    fun importSelect(finally: () -> Unit = {}) {
        if (sourceUpdatePending.value == true || importFinished.value == true) return
        sourceUpdatePending.value = true
        execute {
            val group = groupName?.trim()
            val keepName = AppConfig.importKeepName
            val keepGroup = AppConfig.importKeepGroup
            val keepEnable = AppConfig.importKeepEnable
            val selectSource = arrayListOf<BookSource>()
            var clearedPublisherGroups = 0
            selectStatus.forEachIndexed { index, b ->
                if (b && canImportSource(index)) {
                    val incoming = allSources[index]
                    val source = incoming.let {
                        val local = checkSources[index]?.let { part ->
                            appDb.bookSourceDao.getBookSource(part.bookSourceUrl)
                        }
                        BookSourceCleaning.forImport(incoming, local, AppConfig.importKeepGroup)
                    }
                    if (checkSources[index] == null && !incoming.bookSourceGroup.isNullOrBlank() && source.bookSourceGroup.isNullOrBlank()) {
                        clearedPublisherGroups++
                    }
                    checkSources[index]?.let {
                        // Retain the local primary key, including books' references to it.
                        source.bookSourceUrl = it.bookSourceUrl
                        if (keepName) {
                            source.bookSourceName = it.bookSourceName
                        }
                        if (keepEnable) {
                            source.enabled = it.enabled
                            source.enabledExplore = it.enabledExplore
                        }
                        source.customOrder = it.customOrder
                    }
                    if (!group.isNullOrEmpty()) {
                        if (isAddGroup) {
                            val groups = linkedSetOf<String>()
                            source.bookSourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.let {
                                groups.addAll(it)
                            }
                            groups.add(group)
                            source.bookSourceGroup = groups.joinToString(",")
                        } else {
                            source.bookSourceGroup = group
                        }
                    }
                    selectSource.add(source)
                }
            }
            // Once confirmed, finish publication even if the dialog is destroyed after the DB write.
            withContext(NonCancellable) {
                SourceHelp.insertBookSource(*selectSource.toTypedArray())
                ContentProcessor.upReplaceRules()
                val source = reimportSourceUrl?.takeIf { url ->
                    selectSource.any { it.bookSourceUrl == url }
                }?.let { appDb.bookSourceDao.getBookSource(it) }
                withContext(Main) {
                    importSummary.value = "共 ${allSources.size} 个，已导入 ${selectSource.size} 个；新增 ${newSourceStatus.count { it }}，更新 ${updateSourceStatus.count { it }}，重复 ${importReviews.count { it.identical || it.batchDuplicate }}，冲突 ${importReviews.count { it.ambiguousIdentity || it.batchConflict }}，已清理源分组 $clearedPublisherGroups 个"
                    val current = ReadBook.book
                    if (source != null && current != null && current.bookUrl == reimportBookUrl &&
                        current.origin == reimportSourceUrl) {
                        ReadBook.bookSource = source
                    }
                    importFinished.value = true
                }
            }
        }.onError {
            errorLiveData.value = "ImportError:${it.localizedMessage}"
            AppLog.put("ImportError:${it.localizedMessage}", it)
        }.onFinally {
            sourceUpdatePending.value = false
            finally.invoke()
        }
    }

    fun importSource(text: String, reimportBookUrl: String? = null, reimportSourceUrl: String? = null) {
        if (importStarted) return
        importStarted = true
        this.reimportBookUrl = reimportBookUrl
        this.reimportSourceUrl = reimportSourceUrl
        executeLazy {
            val mText = text.trim()
            when {
                mText.isJsonObject() || mText.isJsonArray() ->
                    importBookSourceJson(parseBookSourceJson(mText))

                mText.isAbsUrl() -> {
                    importSourceUrl(mText)
                }

                mText.isUri() -> {
                    val uri = Uri.parse(mText)
                    uri.inputStream(context).getOrThrow().use { inputS ->
                        importSourceText(inputS.bufferedReader().readText())
                    }
                }

                else -> runCatchingCancellable {
                    allSources.add(JsSourceConfig.extract(mText, coroutineContext))
                }.getOrElse {
                    throw NoStackTraceException(
                        "${context.getString(R.string.wrong_format)}\n${it.localizedMessage}"
                    )
                }
            }
        }.onError {
            errorLiveData.postValue("ImportError:${it.localizedMessage}")
            AppLog.put("ImportError:${it.localizedMessage}", it)
        }.onSuccess {
            prepareSourceCandidates()
        }.start()
    }

    private fun prepareSourceCandidates() {
        executeLazy {
            val rules = appDb.replaceRuleDao.findEnabledBySourceScope()
            allSources.mapIndexed { index, source ->
                prepareBookSourceImportCandidate(source, selectedRules(index, rules))
            }
        }.onSuccess { candidates ->
            sourceCandidates.clear()
            sourceCandidates.addAll(candidates)
            applyCandidateSources()
            comparisonSource()
        }.onError {
            errorLiveData.value = "ImportError:${it.localizedMessage}"
            AppLog.put("ImportError:${it.localizedMessage}", it)
        }.start()
    }

    private fun applyCandidateSources() {
        allSources.clear()
        allSources.addAll(sourceCandidates.map { it.source(useSourceReplacement) })
    }

    fun setUseSourceReplacement(enabled: Boolean) {
        if (enabled == automaticSourceReplacement) return
        refreshSourceReplacements(automatic = enabled)
    }

    private suspend fun importSourceUrl(url: String) {
        RuleUpdate.cacheBookSourceMap[url]?.also {
            allSources.addAll(it)
            RuleUpdate.cacheBookSourceMap.remove(url)
            return
        }
        okHttpClient.newCallResponseBody {
            if (url.endsWith("#requestWithoutUA")) {
                url(url.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else {
                url(url)
            }
        }.decompressed().byteStream().use {
            importSourceText(it.bufferedReader().readText())
        }
    }

    private suspend fun importSourceText(text: String) {
        val content = text.trim()
        when {
            content.isJsonArray() || content.isJsonObject() ->
                importBookSourceJson(parseBookSourceJson(content, allowSourceUrls = false))

            else -> allSources.add(JsSourceConfig.extract(content, coroutineContext))
        }
    }

    private suspend fun importBookSourceJson(importJson: BookSourceImportJson) {
        when (importJson) {
            is BookSourceImportJson.Sources -> allSources.addAll(importJson.items)
            is BookSourceImportJson.SourceUrls -> importJson.items.forEach {
                importSourceUrl(it)
            }
        }
    }

    private fun comparisonSource(
        preserveManualSelections: Boolean = false,
        onError: () -> Unit = {},
        finally: () -> Unit = {},
    ) {
        val savedManualSelections = manualSelections.toList()
        executeLazy {
            appDb.runInTransaction<List<BookSourceImportReview>> {
                val index = BookSourceImportReviewIndex(appDb.bookSourceDao.all, appDb.bookSourceDao.allPart)
                index.reviewAll(allSources)
            }
        }.onSuccess { comparisons ->
            importReviews.clear()
            importReviews.addAll(comparisons)
            checkSources.clear()
            selectStatus.clear()
            newSourceStatus.clear()
            updateSourceStatus.clear()
            manualSelections.clear()
            comparisons.forEachIndexed { index, review ->
                val localSource = review.local
                val status = review.status
                val manualSelection = if (preserveManualSelections) {
                    savedManualSelections.getOrNull(index)
                } else {
                    null
                }
                checkSources.add(localSource)
                selectStatus.add(
                    canImportSource(index) &&
                        (manualSelection ?: (review.selectByDefault ||
                            reimportSourceUrl == allSources[index].bookSourceUrl))
                )
                newSourceStatus.add(status.isNew)
                updateSourceStatus.add(status.isUpdate)
                manualSelections.add(manualSelection)
            }
            successLiveData.value = allSources.size
        }.onError {
            onError()
            errorLiveData.value = "ImportError:${it.localizedMessage}"
            AppLog.put("ImportError:${it.localizedMessage}", it)
        }.onFinally {
            finally()
        }.start()
    }

    fun setSelection(index: Int, selected: Boolean) {
        if (index !in selectStatus.indices || index !in manualSelections.indices) return
        if (sourceUpdatePending.value == true || !canImportSource(index)) return
        if (selected) {
            val identity = BookSourceCleaning.identity(allSources[index].bookSourceUrl)
            allSources.indices.filter { it != index && BookSourceCleaning.identity(allSources[it].bookSourceUrl) == identity }
                .forEach { selectStatus[it] = false; manualSelections[it] = false }
        }
        selectStatus[index] = selected
        manualSelections[index] = selected
    }

    fun updateSource(index: Int, source: BookSource) {
        if (sourceUpdatePending.value == true) return
        sourceUpdatePending.value = true
        executeLazy {
            val rules = appDb.replaceRuleDao.findEnabledBySourceScope()
            val candidate = prepareBookSourceImportCandidate(source, selectedRules(index, rules))
            val activeSource = candidate.source(useSourceReplacement)
            val reviews = appDb.runInTransaction<List<BookSourceImportReview>> {
                BookSourceImportReviewIndex(appDb.bookSourceDao.all, appDb.bookSourceDao.allPart)
                    .reviewAll(allSources.mapIndexed { at, existing -> if (at == index) activeSource else existing })
            }
            candidate to reviews
        }.onSuccess { (candidate, reviews) ->
            if (index !in allSources.indices) return@onSuccess
            importReviews.clear()
            importReviews.addAll(reviews)
            importProbeResults.remove(index)
            sourceCandidates[index] = candidate
            allSources[index] = candidate.source(useSourceReplacement)
            reviews.forEachIndexed { at, review ->
                checkSources[at] = review.local
                selectStatus[at] = canImportSource(at) &&
                    (manualSelections[at] ?: (review.selectByDefault || reimportSourceUrl == allSources[at].bookSourceUrl))
                newSourceStatus[at] = review.status.isNew
                updateSourceStatus[at] = review.status.isUpdate
            }
            successLiveData.value = allSources.size
        }.onError {
            errorLiveData.value = "ImportError:${it.localizedMessage}"
            AppLog.put("ImportError:${it.localizedMessage}", it)
        }.onFinally {
            sourceUpdatePending.value = false
        }.start()
    }

    var pendingReplacementDialog: Pair<Boolean, Int>? = null

    fun refreshSourceReplacements(
        index: Int = -1,
        source: BookSource? = null,
        ids: List<Long>? = null,
        openDialog: Boolean? = null,
        automatic: Boolean = automaticSourceReplacement,
    ): Boolean {
        if (sourceUpdatePending.value == true || (index != -1 && index !in sourceCandidates.indices)) return false
        if (automatic && (ids != null || openDialog == true)) return false
        val previousCandidates = sourceCandidates.toList()
        val previousIds = manualRuleIds.toMap()
        val previousMode = automaticSourceReplacement
        importProbeResults.clear()
        automaticSourceReplacement = automatic
        fun restorePreviousState() {
            automaticSourceReplacement = previousMode
            sourceCandidates.clear()
            sourceCandidates.addAll(previousCandidates)
            manualRuleIds.clear()
            manualRuleIds.putAll(previousIds)
            applyCandidateSources()
        }
        if (ids != null) {
            if (index == -1) sourceCandidates.indices.forEach { manualRuleIds[it] = ids }
            else manualRuleIds[index] = ids
        }
        val selectedIds = manualRuleIds.toMap().takeUnless { automatic }
        sourceUpdatePending.value = true
        executeLazy {
            refreshBookSourceImportCandidates(
                previousCandidates,
                index,
                source,
                appDb.replaceRuleDao.findEnabledBySourceScope(),
                selectedIds,
            )
        }.onSuccess { candidates ->
            var comparisonSucceeded = true
            sourceCandidates.clear()
            sourceCandidates.addAll(candidates)
            applyCandidateSources()
            comparisonSource(
                preserveManualSelections = true,
                onError = {
                    comparisonSucceeded = false
                    restorePreviousState()
                },
            ) {
                if (comparisonSucceeded) {
                    AppConfig.importReplaceSource = automatic
                    if (openDialog != null) pendingReplacementDialog = openDialog to index
                }
                sourceUpdatePending.value = false
            }
        }.onError {
            errorLiveData.value = "ImportError:${it.localizedMessage}"
            AppLog.put("ImportError:${it.localizedMessage}", it)
            restorePreviousState()
            sourceUpdatePending.value = false
        }.start()
        return true
    }

    private fun selectedRules(index: Int, rules: List<io.legado.app.data.entities.ReplaceRule>) =
        if (automaticSourceReplacement) rules else rules.filter { it.id in manualRuleIds[index].orEmpty() }

    fun selectedManualRuleIds(index: Int = -1): List<Long> = if (index >= 0) manualRuleIds[index].orEmpty()
        else sourceCandidates.indices.map { manualRuleIds[it].orEmpty().toSet() }
            .reduceOrNull { all, ids -> all.intersect(ids) }?.toList().orEmpty()

    fun effectiveRuleIds(index: Int = -1): List<Long> = if (!useSourceReplacement) emptyList() else
        (if (index >= 0) listOfNotNull(sourceCandidates.getOrNull(index)) else sourceCandidates)
            .flatMap { it.effectiveRuleIds }.distinct()

    fun importReviewHint(index: Int): String? = importReviews.getOrNull(index)?.let { review ->
        buildList {
            importProbeResults[index]?.takeIf { it.first == allSources[index].checkContent() }?.second?.let {
                add((if (it.passed) "试读通过：" else "试读未通过：") + it.detail)
            }
            when {
                review.ambiguousIdentity -> add(context.getString(R.string.source_import_identity_conflict))
                review.batchConflict -> add(context.getString(R.string.source_import_batch_conflict))
                review.batchDuplicate -> add(context.getString(R.string.source_import_batch_duplicate))
                review.identical -> add(context.getString(R.string.source_import_identical))
                review.changedWithoutNewerTime -> add(context.getString(R.string.source_import_changed_rules))
            }
            if (review.failedLocal && importProbeResults[index]?.second?.passed != true) {
                add(context.getString(R.string.source_import_old_failed))
            }
            if (review.sameSiteCount > 0) add(context.getString(R.string.source_import_same_site,
                review.sameSiteCount, review.sameSiteFailed))
        }.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun probeSelectedImports() {
        if (sourceUpdatePending.value == true || importFinished.value == true) return
        val selected = allSources.indices.filter { selectStatus.getOrNull(it) == true && canImportSource(it) }
            .map { it to allSources[it].copy() }
        if (selected.isEmpty()) { errorLiveData.value = "请先勾选要校验的书源"; return }
        sourceUpdatePending.value = true
        executeLazy {
            val gate = Semaphore(4)
            coroutineScope { selected.map { (index, source) -> async {
                gate.withPermit { Triple(index, source.checkContent(), probeBookSourceImport(source, io.legado.app.model.CheckSource.keyword)) }
            } }.awaitAll() }
        }.onSuccess { results ->
            results.forEach { (index, revision, result) ->
                importProbeResults[index] = revision to result
                if (!result.passed) { selectStatus[index] = false; manualSelections[index] = false }
            }
            successLiveData.value = allSources.size
        }.onError { errorLiveData.value = "试读校验失败：${it.localizedMessage}" }
            .onFinally { sourceUpdatePending.value = false }.start()
    }

    fun canImportSource(index: Int): Boolean =
        sourceCandidates.getOrNull(index)?.canImport(useSourceReplacement) != false &&
            importReviews.getOrNull(index)?.ambiguousIdentity != true

    fun originalSourceJson(index: Int): String? =
        sourceCandidates.getOrNull(index)?.originalJson

    fun replacedSourceJson(index: Int): String? =
        sourceCandidates.getOrNull(index)?.replacedJson

    fun sourceReplacementError(index: Int): String? =
        sourceCandidates.getOrNull(index)?.replacementError

}
