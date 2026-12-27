package io.legado.app.data.entities

import io.legado.app.data.appDb
import io.legado.app.constant.BookType
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.addType
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook

/** Commit the new book, its chapters and memo together after source loading has succeeded. */
fun replaceBookAfterSourceChange(
    oldBook: Book?, newBook: Book, chapters: List<BookChapter>, clearActiveReader: Boolean = true,
    preferCurrentToc: Boolean = false,
    validateCurrent: (List<BookChapter>) -> Unit = {},
) = BookHelp.withContentPublication {
    val oldFolderBook = oldBook?.copy()
    val oldChapters = oldBook?.let { appDb.bookChapterDao.getChapterList(it.bookUrl) }.orEmpty()
    val preferSourceToc = preferCurrentToc ||
        (oldBook != null && oldBook.bookUrl != newBook.bookUrl &&
            AppConfig.preferSourceTocOnSourceChange)
    val migration = BookHelp.stageSavedBookSourceChange(
        oldBook, newBook, chapters, preferSourceToc
    )
    val committedChapters = migration?.chapters ?: chapters
    // Carry shelf ownership, groups and reading progress across every source
    // switch, even when there is no local collection to migrate.
    oldBook?.migrateTo(newBook, committedChapters)
    if (committedChapters.isNotEmpty()) {
        newBook.totalChapterNum = committedChapters.size
    }
    if (migration != null) {
        newBook.addType(BookType.locallySaved)
    }
    oldBook?.saveReadRecordSnapshot()
    try {
        migration?.publish()
        appDb.runInTransaction {
            validateCurrent(committedChapters)
            if (oldBook == null) appDb.bookDao.insert(newBook)
            else appDb.bookDao.replace(oldBook, newBook)
            if (oldBook != null) appDb.bookChapterDao.delByBook(newBook.bookUrl)
            appDb.bookChapterDao.insert(*committedChapters.toTypedArray())
        }
    } catch (error: Throwable) {
        runCatching { migration?.rollback() }
        throw error
    }
    if (migration != null) {
        BookHelp.discardCachesAfterSavedMigration(oldFolderBook, newBook, oldChapters, committedChapters)
    } else if (oldBook != null && oldBook.bookUrl != newBook.bookUrl) {
        // Keep ordinary temporary cache files reachable when a refresh script
        // changes the book URL but there is no saved local collection yet.
        BookHelp.updateCacheFolder(oldBook, newBook)
    }
    BookHelp.finishSavedBookSourceChange(migration, newBook)
    if (clearActiveReader && oldBook != null && ReadBook.book?.bookUrl == oldBook.bookUrl) ReadBook.book = null
    committedChapters
}
