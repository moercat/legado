package io.legado.app.ui.main.rss

import io.legado.app.R
import io.legado.app.data.entities.RssSource

/** 订阅源内容类型；R18 作为独立标记，同时保留内容形态。 */
enum class RssCategory {
    ALL, NOVEL, COMIC, IMAGE, VIDEO, SOFTWARE, ADULT;

    fun matches(sourceGroup: String?): Boolean {
        if (this == ALL) return true
        val groups = sourceGroup.orEmpty()
            .split(',', '，', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (this == ADULT) {
            return groups.any { group ->
                group.contains("R18", ignoreCase = true) || group.contains("18禁") ||
                    group.contains("成人") || group.contains("18+")
            }
        }
        return groups.any { group ->
            when (this) {
                NOVEL -> group.contains("小说")
                COMIC -> group.contains("漫画")
                IMAGE -> group.contains("图片") || group.contains("图集") || group.contains("图库") ||
                    group.contains("写真")
                VIDEO -> group.contains("视频")
                SOFTWARE -> group.contains("软件") || group.contains("工具")
                ALL, ADULT -> false
            }
        }
    }
}

internal val rssCategoryTabs: List<Pair<RssCategory, Int>> = listOf(
    RssCategory.ALL to R.string.explore_type_all,
    RssCategory.NOVEL to R.string.rss_type_novel,
    RssCategory.COMIC to R.string.rss_type_comic,
    RssCategory.IMAGE to R.string.rss_type_image,
    RssCategory.VIDEO to R.string.rss_type_video,
    RssCategory.SOFTWARE to R.string.rss_type_software,
    RssCategory.ADULT to R.string.rss_type_r18,
)

internal fun filterRssSources(
    sources: List<RssSource>,
    category: RssCategory,
): List<RssSource> = sources.filter { category.matches(it.sourceGroup) }
