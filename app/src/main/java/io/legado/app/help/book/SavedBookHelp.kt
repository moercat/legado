package io.legado.app.help.book

import android.util.AtomicFile
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import splitties.init.appCtx
import java.io.File

/** Shelf text is a local collection, separate from disposable book_cache files. */
object SavedBookHelp {
    private val root get() = File(appCtx.externalFiles, "saved_books")
    private val lock get() = SavedBookMigrationLock

    private fun eligible(book: Book) = book.isOnLineTxt && !book.isNotShelf &&
        !book.isImage && !book.isAudio && !book.isVideo && !book.isWebFile &&
        book.type and BookType.saveDisabled == 0

    private fun folder(book: Book) = File(root, MD5Utils.md5Encode(book.bookUrl))

    internal fun stageSourceChange(
        oldBook: Book,
        newBook: Book,
        currentToc: List<BookChapter>,
        preferCurrentToc: Boolean = false,
    ): SavedBookMigrationPlan? = synchronized(lock) {
        val oldDirectory = folder(oldBook)
        val targetDirectory = folder(newBook)
        if (!oldDirectory.isDirectory && !targetDirectory.isDirectory) return@synchronized null
        val saved = listOf(targetDirectory, oldDirectory).distinct().flatMapIndexed { index, directory ->
            readChapterEntries(directory, "$index:")
        }
        val currentWithContent = currentToc.mapNotNull { chapter ->
            val content = BookHelp.getContent(newBook, chapter)
                ?: read(File(targetDirectory, chapter.getFileName()))
            content?.let { chapter to it }
        }
        val merge = mergeSavedBookChapters(
            newBook.bookUrl, currentToc, saved, currentWithContent, preferCurrentToc
        )
        val currentManifest = read(File(targetDirectory, "directory.json"))?.let {
            GSON.fromJsonObject<List<BookChapter>>(it).getOrNull()
        }.orEmpty()
        val savedByKey = saved.associateBy { it.key }
        val directoriesEqual = sameDirectory(currentManifest, merge.chapters)
        val bodiesPresent = merge.savedToMerged.all { (key, target) ->
            savedByKey[key]?.content.isNullOrEmpty() || File(targetDirectory, target.getFileName()).isFile
        }
        if (oldDirectory == targetDirectory && directoriesEqual && bodiesPresent) return@synchronized null
        val staging = File(root, ".${MD5Utils.md5Encode(newBook.bookUrl)}-${System.nanoTime()}.pending")
        val oldBackup = File(root, ".${MD5Utils.md5Encode(oldBook.bookUrl)}-${System.nanoTime()}.backup")
        val targetBackup = File(root, ".${MD5Utils.md5Encode(newBook.bookUrl)}-${System.nanoTime()}.backup")
        try {
            check(staging.isDirectory || staging.mkdirs()) { "创建本地藏书暂存目录失败" }
            merge.chapters.forEach { chapter ->
                write(File(staging, chapter.getFileName("json")), GSON.toJson(chapter))
            }
            merge.savedToMerged.forEach { (key, targetChapter) ->
                val entry = savedByKey[key] ?: return@forEach
                val targetFile = File(staging, targetChapter.getFileName())
                if (!targetFile.isFile) entry.content?.let { write(targetFile, it) }
            }
            newBook.addType(BookType.locallySaved)
            write(File(staging, "book.json"), GSON.toJson(newBook))
            write(File(staging, "directory.json"), GSON.toJson(merge.chapters))
            SavedBookMigrationPlan(merge.chapters, staging, oldDirectory, targetDirectory, oldBackup, targetBackup)
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    internal fun savedDetails(book: Book): Book? = synchronized(lock) {
        read(File(folder(book), "book.json"))?.let { GSON.fromJsonObject<Book>(it).getOrNull() }
    }

    /** Chapters that belong to the durable local collection, excluding temporary DB-only rows. */
    fun localChapters(book: Book): List<BookChapter> = synchronized(lock) {
        val dir = folder(book)
        if (!dir.isDirectory) return@synchronized emptyList()
        val manifest = read(File(dir, "directory.json"))?.let {
            GSON.fromJsonObject<List<BookChapter>>(it).getOrNull()
        }.orEmpty()
        val metadata = dir.listFiles().orEmpty().filter {
            it.extension == "json" && it.name != "book.json" && it.name != "directory.json"
        }.mapNotNull { file ->
            read(file)?.let { GSON.fromJsonObject<BookChapter>(it).getOrNull() }
        }
        (manifest + metadata)
            .filter { it.bookUrl == book.bookUrl }
            .associateBy { it.url }
            .values
            .sortedBy { it.index }
    }

    fun localChapterContent(book: Book, chapter: BookChapter): String? = synchronized(lock) {
        read(File(folder(book), chapter.getFileName()))
    }

    internal fun delete(book: Book) = synchronized(lock) {
        folder(book).deleteRecursively()
    }

    private fun readChapterEntries(directory: File, prefix: String): List<SavedChapterEntry> {
        if (!directory.isDirectory) return emptyList()
        val entries = linkedMapOf<String, SavedChapterEntry>()
        val manifest = read(File(directory, "directory.json"))?.let {
            GSON.fromJsonObject<List<BookChapter>>(it).getOrNull()
        }.orEmpty()
        manifest.forEach { chapter ->
            val key = "$prefix${chapter.getFileName("json")}"
            entries[key] = SavedChapterEntry(key, chapter, null)
        }
        directory.listFiles().orEmpty().filter {
            it.extension == "json" && it.name != "book.json" && it.name != "directory.json"
        }.forEach { metadataFile ->
            val chapter = read(metadataFile)?.let { GSON.fromJsonObject<BookChapter>(it).getOrNull() }
                ?: return@forEach
            val key = "$prefix${metadataFile.name}"
            entries[key] = SavedChapterEntry(key, chapter, read(File(directory, metadataFile.nameWithoutExtension + ".nb")))
        }
        return entries.values.toList()
    }

    private fun write(file: File, text: String) {
        file.parentFile!!.let { check(it.isDirectory || it.mkdirs()) }
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private fun read(file: File): String? = runCatching {
        AtomicFile(file).openRead().bufferedReader().use { it.readText() }
    }.getOrNull()

    /** Called only after a successful cache write, inside the content publication fence. */
    fun saveChapter(book: Book, chapter: BookChapter, content: String) {
        if (!eligible(book) || content.isEmpty()) return
        runCatching {
            synchronized(lock) {
                val stored = appDb.bookDao.getBook(book.bookUrl)?.takeIf(::eligible)
                    ?: return@synchronized
                val dir = folder(book)
                write(File(dir, chapter.getFileName()), content)
                write(File(dir, chapter.getFileName("json")), GSON.toJson(chapter))
                stored.addType(BookType.locallySaved)
                write(File(dir, "book.json"), GSON.toJson(stored))
                if (!File(dir, "directory.json").isFile) {
                    write(File(dir, "directory.json"), GSON.toJson(
                        appDb.bookChapterDao.getChapterList(book.bookUrl)))
                }
                book.addType(BookType.locallySaved)
                if (stored.type != appDb.bookDao.getBook(book.bookUrl)?.type) {
                    appDb.bookDao.markLocallySaved(book.bookUrl)
                }
            }
        }.onFailure { AppLog.put("另存本地藏书失败 ${book.name} ${chapter.title}", it) }
    }

    /** Migrate existing shelf caches without fetching anything from a source. */
    fun preserve(book: Book) = BookHelp.withContentPublication {
        if (!eligible(book)) return@withContentPublication
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val dir = folder(book)
        val cachedFiles = BookHelp.getChapterFiles(book)
        val savedFiles = synchronized(lock) { dir.list().orEmpty().toHashSet() }
        chapters.forEach { chapter ->
            val fileName = chapter.getFileName()
            if (fileName in cachedFiles && fileName !in savedFiles) {
                BookHelp.preserveCachedContent(book, chapter)
            }
        }
        synchronized(lock) {
            if (dir.isDirectory) {
                val stored = appDb.bookDao.getBook(book.bookUrl)?.takeIf(::eligible)
                    ?: return@synchronized
                if (chapters.isNotEmpty() && !File(dir, "directory.json").isFile) {
                    write(File(dir, "directory.json"), GSON.toJson(chapters))
                }
                stored.addType(BookType.locallySaved)
                write(File(dir, "book.json"), GSON.toJson(stored))
                book.addType(BookType.locallySaved)
                appDb.bookDao.markLocallySaved(book.bookUrl)
            }
        }
    }

    fun preserveShelf() {
        appDb.bookDao.allShelfByOrder.forEach { book ->
            runCatching { preserve(book) }
                .onFailure { AppLog.put("整理本地藏书失败 ${book.name}", it) }
        }
    }

    /** Details and progress are saved without rescanning every chapter on a page turn. */
    fun saveDetails(book: Book, create: Boolean = false) {
        if (!eligible(book)) return
        runCatching {
            synchronized(lock) {
                val stored = appDb.bookDao.getBook(book.bookUrl)?.takeIf(::eligible)
                    ?: return@synchronized
                val dir = folder(book)
                if (!create && !dir.isDirectory) return@synchronized
                stored.addType(BookType.locallySaved)
                write(File(dir, "book.json"), GSON.toJson(stored))
                if (create && !File(dir, "directory.json").isFile) {
                    write(File(dir, "directory.json"), GSON.toJson(
                        appDb.bookChapterDao.getChapterList(book.bookUrl)))
                }
                book.addType(BookType.locallySaved)
                appDb.bookDao.markLocallySaved(book.bookUrl)
            }
        }.onFailure { AppLog.put("保存本地藏书详情失败 ${book.name}", it) }
    }

    /** Restore missing cache/TOC files before initializing the reader, without a BookSource. */
    fun prepare(book: Book) = BookHelp.withContentPublication {
        if (!eligible(book)) return@withContentPublication
        runCatching { reconcile(book) }
            .onFailure { AppLog.put("整理本地藏书失败 ${book.name}", it) }
        val dir = folder(book)
        if (!dir.isDirectory) return@withContentPublication
        if (appDb.bookChapterDao.getChapterCount(book.bookUrl) == 0) {
            val chapters = synchronized(lock) {
                val directory = read(File(dir, "directory.json"))?.let {
                    GSON.fromJsonObject<List<BookChapter>>(it).getOrNull()
                }.orEmpty()
                val saved = dir.listFiles().orEmpty().filter {
                    it.extension == "json" && it.name != "book.json" && it.name != "directory.json"
                }.mapNotNull { file ->
                    read(file)?.let { GSON.fromJsonObject<BookChapter>(it).getOrNull() }
                }
                (directory + saved).filter { it.bookUrl == book.bookUrl }
                    .associateBy { it.index }.values.sortedBy { it.index }
            }
            if (chapters.isNotEmpty()) {
                appDb.bookChapterDao.insert(*chapters.toTypedArray())
            }
        }
        appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
            if (!BookHelp.hasContent(book, chapter)) {
                val content = synchronized(lock) { read(File(dir, chapter.getFileName())) }
                if (!content.isNullOrEmpty()) BookHelp.restoreSavedContent(book, chapter, content)
            }
        }
        book.addType(BookType.locallySaved)
        appDb.bookDao.markLocallySaved(book.bookUrl)
    }

    private fun reconcile(book: Book) {
        preserve(book)
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val manifest = synchronized(lock) {
            read(File(folder(book), "directory.json"))?.let {
                GSON.fromJsonObject<List<BookChapter>>(it).getOrNull()
            }.orEmpty()
        }
        // Ordinary opens restore bodies lazily below; a full migration is only needed after TOC changes.
        if (sameDirectory(chapters, manifest)) return
        val plan = stageSourceChange(book, book, chapters) ?: return
        try {
            plan.publish()
            appDb.runInTransaction {
                appDb.bookChapterDao.delByBook(book.bookUrl)
                if (plan.chapters.isNotEmpty()) appDb.bookChapterDao.insert(*plan.chapters.toTypedArray())
                book.totalChapterNum = plan.chapters.size
                appDb.bookDao.update(book)
            }
            BookHelp.discardCachesAfterSavedMigration(book, book, chapters, plan.chapters)
            plan.finish()
        } catch (error: Throwable) {
            runCatching { plan.rollback() }
            throw error
        }
    }

    /** BookHelp holds its publication fence so late downloads cannot recreate this collection. */
    internal fun remove(book: Book) = synchronized(lock) {
        appDb.bookDao.changeFlags(listOf(book.bookUrl), BookType.saveDisabled, BookType.locallySaved)
        book.addType(BookType.saveDisabled)
        book.removeType(BookType.locallySaved)
        check(folder(book).deleteRecursively()) { "删除本地藏书失败" }
    }

    fun enable(book: Book) {
        book.removeType(BookType.saveDisabled)
        appDb.bookDao.changeFlags(listOf(book.bookUrl), 0, BookType.saveDisabled)
        saveDetails(book, create = true)
        preserve(book)
    }

    /** Rewrites one already-local directory in the exact order chosen by the user. */
    fun organize(book: Book, ordered: List<BookChapter>) = synchronized(lock) {
        check(eligible(book)) { "本书未启用本地藏书" }
        val oldDirectory = folder(book)
        check(oldDirectory.isDirectory) { "本地藏书不存在" }
        val oldChapters = localChapters(book)
        val staging = File(root, ".${MD5Utils.md5Encode(book.bookUrl)}-${System.nanoTime()}.organize")
        val oldBackup = File(root, ".${MD5Utils.md5Encode(book.bookUrl)}-${System.nanoTime()}.organize-backup")
        val normalized = ordered.mapIndexed { index, chapter ->
            chapter.copy(bookUrl = book.bookUrl, index = index)
        }
        try {
            check(staging.mkdirs()) { "创建本地目录暂存失败" }
            normalized.forEach { chapter ->
                write(File(staging, chapter.getFileName("json")), GSON.toJson(chapter))
                val old = oldChapters.firstOrNull { it.url == chapter.url }
                val content = old?.let { read(File(oldDirectory, it.getFileName())) }
                    ?: read(File(oldDirectory, chapter.getFileName()))
                if (!content.isNullOrEmpty()) write(File(staging, chapter.getFileName()), content)
            }
            val nextBook = book.copy(totalChapterNum = normalized.size).also { it.addType(BookType.locallySaved) }
            write(File(staging, "book.json"), GSON.toJson(nextBook))
            write(File(staging, "directory.json"), GSON.toJson(normalized))
            val plan = SavedBookMigrationPlan(
                normalized, staging, oldDirectory, oldDirectory, oldBackup, oldBackup
            )
            try {
                plan.publish()
                appDb.runInTransaction {
                    appDb.bookChapterDao.delByBook(book.bookUrl)
                    if (normalized.isNotEmpty()) appDb.bookChapterDao.insert(*normalized.toTypedArray())
                    appDb.bookDao.update(nextBook)
                }
                BookHelp.discardCachesAfterSavedMigration(book, nextBook, oldChapters, normalized)
                plan.finish()
            } catch (error: Throwable) {
                runCatching { plan.rollback() }
                throw error
            }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

}

private fun sameDirectory(first: List<BookChapter>, second: List<BookChapter>): Boolean =
    first.size == second.size && first.zip(second).all { (a, b) ->
        a.url == b.url && a.bookUrl == b.bookUrl && a.index == b.index &&
            a.title == b.title && a.isVolume == b.isVolume
    }
