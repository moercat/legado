package io.legado.app.model

/** Built-in premium source feed. Ordinary repository catalogs are no longer exposed as app features. */
data class RepositoryPreset(val name: String, val url: String, val kind: RepositorySourceKind)

object SourceRepositoryDefaults {
    /** Legacy browse URL retained only so old saved subscriptions and tests can be read. */
    @Deprecated("普通源仓库入口已移除")
    const val home = "https://www.yckceo.com/yuedu/index/index.html"
    /**
     * 精品源：在 legado 本体上实机跑过「搜索 → 详情 → 目录 → 正文」的清单，
     * 由仓库里的 tools/source-governance 生成，托管在文件服务上。
     */
    const val premiumBooksUrl = "http://124.220.71.133:8081/var/legado-premium-books.json"
    /** Retained only for removing the retired subscription on upgrade. */
    const val legacyPremiumRssUrl = "http://124.220.71.133:8081/var/legado-premium-rss.json"

    @Deprecated("普通源仓库入口已移除，仅兼容旧订阅数据")
    val bookList = RepositoryPreset(
        "源仓库 · 书源", "https://www.yckceo.com/yuedu/shuyuan/index.html", RepositorySourceKind.BOOK
    )
    @Deprecated("普通源仓库入口已移除，仅兼容旧订阅数据")
    val bookCollections = RepositoryPreset(
        "源仓库 · 书源合集", "https://www.yckceo.com/yuedu/shuyuans/index.html", RepositorySourceKind.BOOK
    )
    @Deprecated("普通源仓库入口已移除，仅兼容旧订阅数据")
    val rssList = RepositoryPreset(
        "源仓库 · 订阅源", "https://www.yckceo.com/yuedu/rss/index.html", RepositorySourceKind.RSS
    )
    @Deprecated("普通源仓库入口已移除，仅兼容旧订阅数据")
    val rssCollections = RepositoryPreset(
        "源仓库 · 订阅源合集", "https://www.yckceo.com/yuedu/rsss/index.html", RepositorySourceKind.RSS
    )

    val premiumBooks = RepositoryPreset("精品源 · 书源", premiumBooksUrl, RepositorySourceKind.BOOK)

    @Deprecated("普通源仓库入口已移除，仅兼容旧订阅数据")
    val catalogs = listOf(bookList, bookCollections, rssList, rssCollections)
}
