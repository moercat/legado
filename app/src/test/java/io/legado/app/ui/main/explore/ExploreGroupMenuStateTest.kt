package io.legado.app.ui.main.explore

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.book.source.manage.BookSourceCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExploreGroupMenuStateTest {
    @Test fun `discovery uses one type tab row and defaults to novels`() {
        val layout = readProjectFile("src/main/res/layout/fragment_explore.xml")
        val source = readProjectFile("src/main/java/io/legado/app/ui/main/explore/ExploreFragment.kt")
        assertFalse(layout.contains("@+id/group_filter_tabs"))
        assertTrue(layout.contains("@+id/source_type_tabs"))
        assertTrue(source.contains("renderFilterTabs()"))
        assertFalse(source.contains("selectedGroup"))
        assertTrue(source.contains("selectedCategory = BookSourceCategory.NOVEL"))
        assertTrue(source.contains("selectedCategory.matches(part.bookSourceType)"))
    }

    @Test fun `type filtering uses existing source type values`() {
        val sources = listOf(
            BookSourcePart(bookSourceType = BookSourceType.default),
            BookSourcePart(bookSourceType = BookSourceType.image),
            BookSourcePart(bookSourceType = BookSourceType.video),
            BookSourcePart(bookSourceType = BookSourceType.audio),
            BookSourcePart(bookSourceType = BookSourceType.file),
        )
        assertEquals(listOf(sources[0]), sources.filter { BookSourceCategory.NOVEL.matches(it.bookSourceType) })
        assertEquals(listOf(sources[1]), sources.filter { BookSourceCategory.IMAGE.matches(it.bookSourceType) })
        assertEquals(sources, sources.filter { BookSourceCategory.ALL.matches(it.bookSourceType) })
        assertFalse(BookSourceCategory.AUDIO.matches(BookSourceType.image))
    }

    @Test fun `source management remains reachable from discovery`() {
        val source = readProjectFile("src/main/java/io/legado/app/ui/main/explore/ExploreFragment.kt")
        val menu = readProjectFile("src/main/res/menu/main_explore.xml")
        assertTrue(source.contains("item.itemId == R.id.menu_source_manage"))
        assertTrue(source.contains("startActivity<BookSourceActivity>()"))
        assertTrue(menu.contains("android:id=\"@+id/menu_source_manage\""))
    }

    private fun readProjectFile(path: String): String =
        sequenceOf(File(path), File("app/$path")).firstOrNull(File::isFile)?.readText().orEmpty()
}
