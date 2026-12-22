package io.legado.app.model

/**
 * 精品书源同步入口；只拉取书源清单。
 */
object PremiumSourceSync {

    /** 返回可直接展示给用户的结果摘要，失败时抛出异常交由调用方提示。 */
    suspend fun syncBooks(): String {
        val subscription = RuleSubscriptionSync.premiumBooks()
        val result = RuleSubscriptionSync.syncNow(subscription)
        return result.summary()
    }
}
