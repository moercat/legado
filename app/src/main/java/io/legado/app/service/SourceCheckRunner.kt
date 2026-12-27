package io.legado.app.service

import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.ContentEmptyException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.source.NonInteractiveSourceCheck
import io.legado.app.help.source.SuppressSourceNavigation
import io.legado.app.help.source.SourceUsageProbe
import io.legado.app.help.source.SourceCheckHttpException
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.CheckSourceResult
import io.legado.app.model.CheckSourceStatus
import io.legado.app.model.SourceCheckOptions
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

internal interface SourceCheckSteps {
    suspend fun domain(source: BookSource): String
    suspend fun search(source: BookSource, keyword: String): List<Book>
    suspend fun discoveryUrls(source: BookSource): List<String>
    suspend fun discover(source: BookSource, url: String): List<Book>
    suspend fun info(source: BookSource, book: Book)
    suspend fun chapters(source: BookSource, book: Book): List<BookChapter>
    suspend fun content(source: BookSource, book: Book, selection: CheckSourceChapterSelection): String
}

internal object WebSourceCheckSteps : SourceCheckSteps {
    override suspend fun domain(source: BookSource): String {
        val (host, port) = parseCheckSourceEndpoint(source.bookSourceUrl)
            ?: throw SourceCheckInconclusive("源地址不是http链接，可能只是书源标识")
        withTimeout(2_000) {
            runInterruptible(Dispatchers.IO) {
                Socket().use { it.connect(InetSocketAddress(host, port), 1_600) }
            }
        }
        return "源地址端口可连接（不代表规则可用）"
    }

    override suspend fun search(source: BookSource, keyword: String) =
        WebBook.searchBookAwait(source, keyword).map { it.toBook() }

    override suspend fun discoveryUrls(source: BookSource): List<String> = source.exploreKinds()
        .filter { !it.title.startsWith("ERROR:") && it.type == "url" }
        .mapNotNull { it.url?.takeIf(String::isNotBlank) }.distinct().take(2)

    override suspend fun discover(source: BookSource, url: String) =
        WebBook.exploreBookAwait(source, url).map { it.toBook() }

    override suspend fun info(source: BookSource, book: Book) { WebBook.getBookInfoAwait(source, book) }
    override suspend fun chapters(source: BookSource, book: Book) =
        WebBook.getChapterListAwait(source, book).getOrThrow()

    override suspend fun content(source: BookSource, book: Book, selection: CheckSourceChapterSelection) =
        WebBook.getContentAwait(source, book, selection.chapter, selection.nextChapterUrl, needSave = false)
}

private class SourceCheckInconclusive(message: String) : NoStackTraceException(message)

/** Conservative classification: transport/authentication errors cannot establish a broken rule. */
internal fun sourceCheckErrorStatus(error: Throwable): CheckSourceStatus {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    val message = causes.joinToString(" ") { it.localizedMessage.orEmpty() }
    val http = causes.filterIsInstance<SourceCheckHttpException>().firstOrNull()
    return when {
        http != null -> if (http.code == 404 || http.code == 410) CheckSourceStatus.FAILED
            else CheckSourceStatus.UNCHECKABLE
        causes.any { it is SourceCheckInconclusive || it is IOException || it is TimeoutCancellationException } ->
            CheckSourceStatus.UNCHECKABLE
        Regex("登录|验证|付费|购买|授权|限流|超时|login|captcha|cloudflare|unauthori|forbidden|too many requests", RegexOption.IGNORE_CASE)
            .containsMatchIn(message) -> CheckSourceStatus.UNCHECKABLE
        else -> CheckSourceStatus.FAILED
    }
}

/** Executes only the selected workflow. No source deletion, rule writes or bookshelf inserts. */
internal class SourceCheckRunner(
    private val options: SourceCheckOptions,
    private val steps: SourceCheckSteps = WebSourceCheckSteps,
    private val onStage: (String) -> Unit = {},
) {
    private data class Finding(val status: CheckSourceStatus, val detail: String)
    private val findings = arrayListOf<Finding>()
    private val notes = arrayListOf<String>()
    private val bookResults = hashMapOf<String, Finding>()
    private var stage = "开始校验"

    suspend fun run(source: BookSource): CheckSourceResult =
        withContext(SuppressSourceNavigation + NonInteractiveSourceCheck + SourceUsageProbe) {
        try {
            withTimeout(options.timeout) { execute(source) }
        } catch (error: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            findings += Finding(CheckSourceStatus.UNCHECKABLE, "$stage：达到单源时限，需复查")
        }
        val status = when {
            findings.isEmpty() -> CheckSourceStatus.UNCHECKABLE
            findings.any { it.status == CheckSourceStatus.PASSED } &&
                findings.none { it.status == CheckSourceStatus.FAILED } -> CheckSourceStatus.PASSED
            findings.any { it.status == CheckSourceStatus.UNCHECKABLE || it.status == CheckSourceStatus.PASSED } ->
                CheckSourceStatus.UNCHECKABLE
            else -> CheckSourceStatus.FAILED
        }
        val details = findings.map { it.detail } + notes + listOfNotNull(
            if (findings.isEmpty()) "未完成搜索或发现检查，不能判定规则可用" else null,
            if (!options.needsBook) "未校验详情、目录和正文" else null,
            if (source.bookSourceType in listOf(BookSourceType.audio, BookSourceType.image, BookSourceType.video) && options.content)
                "仅检查资源规则返回值，未验证媒体下载或播放" else null,
        )
        CheckSourceResult(status, details.distinct().joinToString("；"))
    }

    private suspend fun execute(source: BookSource) {
        if (options.domain) {
            val domain = attempt("源地址") { steps.domain(source) }
            // The source ID may differ from its real API. Never veto successful rule requests.
            domain.fold(
                onSuccess = { notes += it },
                onFailure = { notes += "源地址参考：${message(it)}" },
            )
        }
        val searchAvailable = source.isJsSource() || !source.searchUrl.isNullOrBlank()
        val discoveryAvailable = !source.exploreUrl.isNullOrBlank()
        if (options.search && searchAvailable) {
            val keywords = listOf(source.getCheckKeyword(options.keyword), options.keyword).distinct().take(2)
            checkEntry(source, "搜索", keywords) { steps.search(source, it) }
        } else if (options.search) notes += "未配置搜索入口"
        if (options.discovery && discoveryAvailable) {
            val urls = attempt("发现分类") { steps.discoveryUrls(source) }
            urls.fold(
                onSuccess = {
                    if (it.isEmpty()) findings += Finding(CheckSourceStatus.UNCHECKABLE, "发现：未取得可检查的分类")
                    else checkEntry(source, "发现", it.take(2)) { url -> steps.discover(source, url) }
                },
                onFailure = { findings += failed("发现分类", it) },
            )
        } else if (options.discovery) notes += "未配置发现入口"
        if (findings.isEmpty() && (options.search || options.discovery)) {
            findings += Finding(CheckSourceStatus.FAILED, "所选项目没有可用的搜索或发现入口")
        }
    }

    private suspend fun checkEntry(
        source: BookSource, label: String, inputs: List<String>, load: suspend (String) -> List<Book>,
    ) {
        val errors = arrayListOf<Finding>()
        for ((index, input) in inputs.withIndex()) {
            val books = attempt("$label 列表 ${index + 1}") { load(input) }
            if (books.isFailure) {
                errors += failed("$label 列表", books.exceptionOrNull()!!)
                continue
            }
            val list = books.getOrThrow().filter { it.bookUrl.isNotBlank() }.distinctBy { it.bookUrl }.take(2)
            if (list.isEmpty()) {
                errors += Finding(CheckSourceStatus.UNCHECKABLE, "$label：本次无结果，请换关键词或分类复查")
                continue
            }
            if (!options.needsBook) {
                findings += Finding(CheckSourceStatus.PASSED, "$label 列表通过")
                return
            }
            for (book in list) {
                book.type = book.type or BookType.notShelf
                val result = bookResults.getOrPut(book.bookUrl) { checkBook(source, book) }
                if (result.status == CheckSourceStatus.PASSED) {
                    findings += result.copy(detail = "$label：${result.detail}")
                    if (errors.isNotEmpty()) notes += "$label 已换样本通过，前一个样本未通过"
                    return
                }
                errors += result.copy(detail = "$label：${result.detail}")
            }
        }
        findings += Finding(
            if (errors.any { it.status == CheckSourceStatus.UNCHECKABLE }) CheckSourceStatus.UNCHECKABLE
            else CheckSourceStatus.FAILED,
            errors.map { it.detail }.distinct().joinToString(" / "),
        )
    }

    private suspend fun checkBook(source: BookSource, book: Book): Finding {
        val passed = arrayListOf<String>()
        return try {
            if (options.info || ((options.category || options.content) && book.tocUrl.isBlank())) {
                attemptOrThrow("详情") { steps.info(source, book) }
                passed += "详情"
            }
            if (options.category || options.content) {
                if (source.bookSourceType == BookSourceType.file) {
                    throw SourceCheckInconclusive("文件源需单独验证下载，未校验目录或正文")
                }
                val chapters = attemptOrThrow("目录") { steps.chapters(source, book) }
                val selections = selectCheckSourceChapters(chapters, "目录为空或没有有效章节")
                passed += "目录"
                if (options.content) {
                    if (selections.isEmpty()) throw SourceCheckInconclusive("只有未购买的付费章节，需登录或购买后复查")
                    if (source.bookSourceType == BookSourceType.default && !source.isJsSource() && source.ruleContent?.content.isNullOrBlank()) {
                        throw NoStackTraceException("文本正文规则为空，章节链接不能当作正文")
                    }
                    val errors = arrayListOf<Throwable>()
                    var succeeded = false
                    for (selection in selections) {
                        val body = attempt("正文 ${selection.chapter.title}") {
                            steps.content(source, book, selection).also {
                                if (it.isBlank()) throw ContentEmptyException("正文或资源地址为空")
                            }
                        }
                        if (body.isSuccess) { succeeded = true; break }
                        errors += body.exceptionOrNull()!!
                    }
                    if (!succeeded) throw errors.firstOrNull { sourceCheckErrorStatus(it) == CheckSourceStatus.UNCHECKABLE }
                        ?: errors.first()
                    passed += "正文"
                }
            }
            Finding(CheckSourceStatus.PASSED, "${passed.joinToString("、")}通过（抽查）")
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is TimeoutCancellationException) return failed(stage, error)
            if (error is CancellationException) throw error
            failed("${passed.joinToString("、").let { if (it.isBlank()) "" else "$it 已通过，" }}$stage", error)
        }
    }

    private suspend fun <T> attempt(label: String, action: suspend () -> T): Result<T> = try {
        Result.success(attemptOrThrow(label, action))
    } catch (error: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        Result.failure(SourceCheckInconclusive("本步骤超时，需复查"))
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        if (error is CancellationException) throw error
        Result.failure(error)
    }

    private suspend fun <T> attemptOrThrow(label: String, action: suspend () -> T): T {
        stage = label
        onStage(label)
        return withTimeout(minOf(options.timeout, 20_000L)) { action() }
    }

    private fun failed(label: String, error: Throwable) = Finding(sourceCheckErrorStatus(error), "$label：${message(error)}")
    private fun message(error: Throwable): String = if (options.detailedErrors) {
        (error.localizedMessage ?: error.javaClass.simpleName).replace('\n', ' ').take(240)
    } else when (error) {
        is SourceCheckHttpException -> "HTTP ${error.code}"
        is IOException -> "网络连接异常，需复查"
        is TocEmptyException -> "目录为空"
        is ContentEmptyException -> "正文为空"
        is SourceCheckInconclusive -> error.message.orEmpty()
        else -> "规则执行未通过"
    }
}
