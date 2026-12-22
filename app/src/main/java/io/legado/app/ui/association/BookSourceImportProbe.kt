package io.legado.app.ui.association

import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.source.NonInteractiveSourceCheck
import io.legado.app.help.source.SuppressSourceNavigation
import io.legado.app.help.source.SourceUsageProbe
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.selectCheckSourceChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ensureActive

internal data class BookSourceImportProbeResult(val passed: Boolean, val detail: String)

internal interface BookSourceImportProbeSteps {
    suspend fun findBook(source: BookSource, keyword: String): Book?
    suspend fun info(source: BookSource, book: Book)
    suspend fun chapters(source: BookSource, book: Book): List<BookChapter>
    suspend fun content(source: BookSource, book: Book, chapter: BookChapter, nextUrl: String): String
}

private object WebImportProbeSteps : BookSourceImportProbeSteps {
    override suspend fun findBook(source: BookSource, keyword: String): Book? {
        val books = if (source.isJsSource() || !source.searchUrl.isNullOrBlank()) {
            WebBook.searchBookAwait(source, source.getCheckKeyword(keyword))
        } else {
            val explore = source.exploreKinds().firstOrNull { !it.url.isNullOrBlank() }?.url
            check(!explore.isNullOrBlank()) { "没有搜索或发现入口，请单独检查" }
            WebBook.exploreBookAwait(source, explore)
        }
        return books.firstOrNull()?.toBook()
    }

    override suspend fun info(source: BookSource, book: Book) { WebBook.getBookInfoAwait(source, book) }
    override suspend fun chapters(source: BookSource, book: Book): List<BookChapter> =
        WebBook.getChapterListAwait(source, book).getOrThrow()
    override suspend fun content(source: BookSource, book: Book, chapter: BookChapter, nextUrl: String): String =
        WebBook.getContentAwait(source, book, chapter, nextUrl, needSave = false)
}

internal suspend fun probeBookSourceImport(
    source: BookSource, keyword: String, steps: BookSourceImportProbeSteps = WebImportProbeSteps,
): BookSourceImportProbeResult = try {
    withTimeout(30_000) {
        withContext(SuppressSourceNavigation + NonInteractiveSourceCheck + SourceUsageProbe) {
            val book = checkNotNull(steps.findBook(source, keyword)) { "本次关键词无结果，请换词复查" }
            book.type = book.type or BookType.notShelf
            if (book.tocUrl.isBlank()) steps.info(source, book)
            check(source.bookSourceType != BookSourceType.file) { "文件下载源需要单独验证下载，不能按正文判断" }
            val chapter = selectCheckSourceChapter(steps.chapters(source, book), "没有有效目录")
            val content = steps.content(source, book, chapter.chapter, chapter.nextChapterUrl)
            check(content.isNotBlank()) { "正文或资源地址为空" }
            BookSourceImportProbeResult(true, "搜索/发现、目录、正文规则通过（抽查一本，未验证媒体播放）")
        }
    }
} catch (_: TimeoutCancellationException) {
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    BookSourceImportProbeResult(false, "本次试读超时，暂不导入，可重试")
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    BookSourceImportProbeResult(false, error.localizedMessage ?: "本次试读未通过")
}
