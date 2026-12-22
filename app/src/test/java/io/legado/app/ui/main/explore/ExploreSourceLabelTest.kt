package io.legado.app.ui.main.explore

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourcePart
import org.junit.Assert.assertEquals
import org.junit.Test

class ExploreSourceLabelTest {
    @Test fun `long source names are shortened for discovery rows`() {
        val source = BookSourcePart(bookSourceName = "这是一个非常非常长的书源站点名称测试样例")
        assertEquals("这是一个非常非常长的书源站点名称测…", source.shortExploreName())
    }

    @Test fun `discovery rows expose the source media type`() {
        assertEquals("小说", BookSourcePart(bookSourceType = BookSourceType.default).exploreTypeLabel())
        assertEquals("漫画", BookSourcePart(bookSourceType = BookSourceType.image).exploreTypeLabel())
        assertEquals("影视", BookSourcePart(bookSourceType = BookSourceType.video).exploreTypeLabel())
        assertEquals("音频", BookSourcePart(bookSourceType = BookSourceType.audio).exploreTypeLabel())
        assertEquals("文件", BookSourcePart(bookSourceType = BookSourceType.file).exploreTypeLabel())
    }
}
