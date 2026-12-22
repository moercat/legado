package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedBookChapterMergeTest {
    @Test fun `chapters from separate sources merge into continuous local reading order`() {
        val sourceA = (1..10).map { chapter(it, "第${it}章 A") }
        val sourceB = (11..20).map { chapter(it, "第${it}章 B") }
        val entries = sourceA.mapIndexed { index, c -> SavedChapterEntry("a$index", c, "a$index body") } +
            sourceB.mapIndexed { index, c -> SavedChapterEntry("b$index", c, "b$index body") }

        val merged = mergeSavedBookChapters("local://saved", emptyList(), entries)

        assertEquals((1..20).toList(), merged.chapters.map { getChapterNum(it.title) })
        assertEquals(20, merged.savedToMerged.size)
        assertEquals("b0", entries[10].key)
        assertEquals(10, merged.savedToMerged.getValue("b0").index)
        assertTrue(merged.chapters.all { it.bookUrl == "local://saved" })
    }

    @Test fun `a source match attaches preserved body to the current source chapter`() {
        val saved = SavedChapterEntry("saved", chapter(11, "第十一章·甲"), "offline")
        val current = chapter(11, "第十一章 甲")

        val merged = mergeSavedBookChapters("book", listOf(current), listOf(saved))

        assertEquals(1, merged.chapters.size)
        assertEquals(current.title, merged.chapters.single().title)
        assertEquals(0, merged.savedToMerged.getValue("saved").index)
    }

    @Test fun `unmatched nonnumeric chapter is kept after the source directory`() {
        val saved = SavedChapterEntry("saved", BookChapter(title = "番外·旧版", url = "old", index = 0), "offline")
        val current = listOf(chapter(1, "第一章"), chapter(2, "第二章"))

        val merged = mergeSavedBookChapters("book", current, listOf(saved))

        assertEquals(listOf("第一章", "第二章", "番外·旧版"), merged.chapters.map { it.title })
        assertEquals(2, merged.savedToMerged.getValue("saved").index)
    }

    @Test fun `current source directory migration is idempotent`() {
        val current = (1..4).map { chapter(it, "第${it}章") }
        val first = mergeSavedBookChapters("book", current, emptyList()).chapters
        val second = mergeSavedBookChapters("book", first, emptyList()).chapters
        assertEquals(first.map { Triple(it.url, it.index, it.title) },
            second.map { Triple(it.url, it.index, it.title) })
    }

    @Test fun `repeated titles at different chapter numbers keep separate bodies`() {
        val entries = (1..3).map { n -> SavedChapterEntry("$n", chapter(n, "第${n}章 相同标题"), "body$n") }
        val merged = mergeSavedBookChapters("book", listOf(chapter(4, "第4章 相同标题")), entries)
        assertEquals((1..4).toList(), merged.chapters.map { getChapterNum(it.title) })
        assertEquals(listOf(0, 1, 2), entries.map { merged.savedToMerged.getValue(it.key).index })
    }

    @Test fun `same relative URLs from different sources never overwrite current chapters`() {
        val current = listOf(chapter(1, "第一章 新版"))
        val saved = SavedChapterEntry("old", chapter(1, "第一章 旧版"), "old body")
        val merged = mergeSavedBookChapters("new-source", current, listOf(saved))
        assertEquals(2, merged.chapters.size)
        assertEquals(2, merged.chapters.map { it.url }.distinct().size)
        assertTrue(merged.savedToMerged.getValue("old").url.startsWith("saved://chapter/"))
    }

    @Test fun `uncached old directory entries are excluded when replacing the source`() {
        val saved = SavedChapterEntry("old", chapter(1, "第一章 旧版"), null)
        val merged = mergeSavedBookChapters("new-source", listOf(chapter(2, "第二章 新版")), listOf(saved))
        assertEquals(1, merged.chapters.size)
        assertTrue(merged.savedToMerged.isEmpty())
    }

    @Test fun `cached content can match a renamed current chapter`() {
        val old = SavedChapterEntry("old", chapter(1, "旧标题"),
            "这是同一章节正文，包含足够多的文字用于可靠匹配。".repeat(8))
        val currentChapter = chapter(1, "新标题")
        val merged = mergeSavedBookChapters(
            "new-source",
            listOf(currentChapter),
            listOf(old),
            listOf(currentChapter to old.content!!),
        )
        assertEquals(1, merged.chapters.size)
        assertEquals(0, merged.savedToMerged.getValue("old").index)
    }

    @Test fun `preferCurrentToc keeps source order and drops unmatched local chapters`() {
        val current = (1..3).map { chapter(it, "第${it}章 新版") }
        val saved = (1..3).map { n ->
            SavedChapterEntry("old$n", chapter(n, "第${n}章 旧版"), "old body $n")
        } + SavedChapterEntry("extra", BookChapter(title = "番外·旧版", url = "old-extra",
            index = 4), "extra body")

        val merged = mergeSavedBookChapters("new-source", current, saved, preferCurrentToc = true)

        assertEquals(current.map { it.title }, merged.chapters.map { it.title })
        assertEquals((0..2).toList(), merged.chapters.map { it.index })
        assertTrue(merged.savedToMerged.isEmpty())
    }

    @Test fun `preferCurrentToc still attaches matched bodies to source chapters`() {
        val saved = SavedChapterEntry("saved", chapter(2, "第二章·甲"), "offline body")
        val current = listOf(chapter(1, "第一章"), chapter(2, "第二章 甲"), chapter(3, "第三章"))

        val merged = mergeSavedBookChapters("book", current, listOf(saved), preferCurrentToc = true)

        assertEquals(current.map { it.title }, merged.chapters.map { it.title })
        assertEquals(1, merged.savedToMerged.getValue("saved").index)
    }

    @Test fun `preferCurrentToc never reorders the source directory by chapter number`() {
        val current = listOf(chapter(3, "第3章"), chapter(1, "第1章"), chapter(2, "第2章"))
        val saved = listOf(chapter(4, "第4章"), chapter(5, "第5章"))
            .mapIndexed { n, c -> SavedChapterEntry("old$n", c, "body$n") }

        val merged = mergeSavedBookChapters("book", current, saved, preferCurrentToc = true)

        assertEquals(listOf(3, 1, 2), merged.chapters.map { getChapterNum(it.title) })
        assertEquals((0..2).toList(), merged.chapters.map { it.index })
        assertTrue(merged.savedToMerged.isEmpty())
    }

    private fun chapter(number: Int, title: String) =
        BookChapter(bookUrl = "source://fixture", url = "chapter/$number", title = title, index = number - 1)
}
