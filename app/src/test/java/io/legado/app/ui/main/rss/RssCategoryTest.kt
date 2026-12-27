package io.legado.app.ui.main.rss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssCategoryTest {

    @Test
    fun `r18 content keeps both form and r18 marker`() {
        val image = "图片,精品,R18"
        val video = "视频,普通,R18"
        val comic = "漫画,普通,R18"
        val novel = "小说,普通,R18"

        assertTrue(RssCategory.IMAGE.matches(image))
        assertTrue(RssCategory.ADULT.matches(image))
        assertFalse(RssCategory.VIDEO.matches(image))

        assertTrue(RssCategory.VIDEO.matches(video))
        assertTrue(RssCategory.ADULT.matches(video))
        assertFalse(RssCategory.IMAGE.matches(video))

        assertTrue(RssCategory.COMIC.matches(comic))
        assertTrue(RssCategory.ADULT.matches(comic))
        assertTrue(RssCategory.NOVEL.matches(novel))
        assertTrue(RssCategory.ADULT.matches(novel))
    }

    @Test
    fun `plain sources stay out of r18 filter`() {
        assertTrue(RssCategory.NOVEL.matches("小说,普通"))
        assertFalse(RssCategory.ADULT.matches("小说,普通"))
        assertFalse(RssCategory.NOVEL.matches("软件,精品"))
        assertTrue(RssCategory.ALL.matches("小说,普通"))
        assertTrue(RssCategory.ALL.matches("软件,精品"))
    }

    @Test
    fun `type tabs cover content forms and r18`() {
        assertEquals(
            listOf(
                RssCategory.ALL, RssCategory.NOVEL, RssCategory.COMIC, RssCategory.IMAGE,
                RssCategory.VIDEO, RssCategory.ADULT,
            ),
            rssCategoryTabs.map { it.first },
        )
    }

    @Test
    fun `filter keeps source order`() {
        val sources = listOf("图片,精品,R18", "小说,普通", "图片,普通", "视频,普通,R18")
        assertEquals(
            listOf("图片,精品,R18", "图片,普通"),
            filterRssSources(sources.map { source(it) }, RssCategory.IMAGE).map { it.sourceGroup },
        )
        assertEquals(
            listOf("图片,精品,R18", "视频,普通,R18"),
            filterRssSources(sources.map { source(it) }, RssCategory.ADULT).map { it.sourceGroup },
        )
    }

    private fun source(group: String) = io.legado.app.data.entities.RssSource(
        sourceUrl = group,
        sourceName = group,
        sourceGroup = group,
    )

    @Test
    fun `rss page exposes type tabs and premium import`() {
        val layout = projectFile("src/main/res/layout/fragment_rss.xml").readText()
        val menu = projectFile("src/main/res/menu/main_rss.xml").readText()
        val sourceMenu = projectFile("src/main/res/menu/rss_source.xml").readText()
        val fragment = projectFile(
            "src/main/java/io/legado/app/ui/main/rss/RssFragment.kt",
        ).readText()
        val activity = projectFile(
            "src/main/java/io/legado/app/ui/rss/source/manage/RssSourceActivity.kt",
        ).readText()
        val options = projectFile("src/main/res/values/source_manage_options.xml").readText()

        assertTrue(layout.contains("android:id=\"@+id/source_type_tabs\""))
        assertTrue(fragment.contains("renderFilterTabs()"))
        assertTrue(fragment.contains("filterRssSources(it, selectedCategory)"))
        assertTrue(fragment.contains("R.id.menu_import_premium_rss"))
        assertTrue(menu.contains("android:id=\"@+id/menu_import_premium_rss\""))
        assertTrue(sourceMenu.contains("android:id=\"@+id/menu_sync_premium_rss_source\""))
        assertTrue(!activity.contains("const val PREMIUM_RSS_URL"))
        assertTrue(activity.contains("BuildConfig.PREMIUM_RSS_URL.isBlank()"))
        assertTrue(activity.contains("ImportRssSourceDialog(BuildConfig.PREMIUM_RSS_URL)"))
        assertTrue(fragment.contains("BuildConfig.PREMIUM_RSS_URL.isBlank()"))
        assertTrue(options.contains("name=\"rss_type_novel\">小说"))
        assertTrue(options.contains("name=\"rss_type_comic\">漫画"))
        assertTrue(options.contains("name=\"rss_type_image\">图片"))
        assertTrue(options.contains("name=\"rss_type_video\">视频"))
        assertTrue(options.contains("name=\"rss_type_r18\">R18"))
    }

    private fun projectFile(path: String) = listOf(java.io.File(path), java.io.File("app/$path"))
        .firstOrNull { it.isFile } ?: error("Missing project file: $path")
}
