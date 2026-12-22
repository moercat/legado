package io.legado.app.model

import io.legado.app.data.appDb
import io.legado.app.data.entities.RuleSub
import io.legado.app.help.config.LocalConfig
import io.legado.app.service.AutoTaskScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The same saved subscription is reused when the repository is connected again. */
object RuleSubscriptionSync {
    private const val PREMIUM_INSTALLED = "premiumSourceRepository:1"

    /** Seed once on upgrade/first launch; later edits, disabling and deletion remain the user's choice. */
    @Synchronized
    fun ensureDefaults() {
        var changed = false
        appDb.runInTransaction {
            // Repeat after restores too; deleting a RuleSub does not delete imported RSS rules or articles.
            appDb.ruleSubDao.all.filter(RuleSubscriptionPolicy::isRetired).forEach {
                appDb.ruleSubDao.delete(it)
                changed = true
            }
            // 精品书源单独发种，避免影响用户对源仓库默认项的增删
            if (!LocalConfig.getBoolean(PREMIUM_INSTALLED, false)) {
                val preset = SourceRepositoryDefaults.premiumBooks
                if (findExisting(preset.url, 0) == null) {
                    appDb.ruleSubDao.insert(newSubscription(preset, 0).copy(
                        autoUpdate = true, silentUpdate = true, updateInterval = 24))
                    changed = true
                }
            }
        }
        LocalConfig.edit()
            .putBoolean(PREMIUM_INSTALLED, true)
            .commit()
        if (changed) AutoTaskScheduler.refresh()
    }

    private fun findExisting(url: String, type: Int) = appDb.ruleSubDao.all.firstOrNull {
        it.type == type && it.url.trim().toHttpUrlOrNull() == url.toHttpUrlOrNull()
    }

    private fun newSubscription(preset: RepositoryPreset, type: Int) = RuleSub(
        id = maxOf(System.currentTimeMillis(), (appDb.ruleSubDao.all.maxOfOrNull { it.id } ?: 0L) + 1),
        name = preset.name, url = preset.url, type = type, update = 0,
        customOrder = appDb.ruleSubDao.maxOrder + 1,
    )

    /** Compatibility for old callers and restored data. No current screen exposes this path. */
    @Deprecated("普通源仓库入口已移除，请使用手动规则订阅或精品源导入")
    fun repository(kind: RepositorySourceKind, automatic: Boolean, collections: Boolean = false): RuleSub {
        val type = if (kind == RepositorySourceKind.BOOK) 0 else 1
        val preset = SourceRepositoryDefaults.catalogs.filter { it.kind == kind }[if (collections) 1 else 0]
        lateinit var result: RuleSub
        appDb.runInTransaction {
            val previous = findExisting(preset.url, type)
            result = (previous ?: newSubscription(preset, type)).copy(
                autoUpdate = automatic,
                silentUpdate = automatic,
                updateInterval = if (automatic) 24 else 0,
            )
            appDb.ruleSubDao.insert(result)
        }
        return result
    }

    /** 精品书源订阅：不存在就建，存在则复用用户的自动更新设置。 */
    @Synchronized
    fun premiumBooks(automatic: Boolean = true): RuleSub {
        val type = 0
        val preset = SourceRepositoryDefaults.premiumBooks
        lateinit var result: RuleSub
        appDb.runInTransaction {
            val previous = findExisting(preset.url, type)
            result = previous ?: newSubscription(preset, type).copy(
                autoUpdate = automatic, silentUpdate = automatic,
                updateInterval = if (automatic) 24 else 0,
            )
            if (previous == null) appDb.ruleSubDao.insert(result)
        }
        return result
    }

    fun lastResult(id: Long): String? = LocalConfig.getString(BookSourceSubscription.resultKey(id), null)

    fun record(id: Long, text: String) {
        LocalConfig.edit().putString(BookSourceSubscription.resultKey(id), text).apply()
    }

    suspend fun syncNow(rule: RuleSub): SourceSyncResult {
        check(!RuleSubscriptionPolicy.isRetired(rule)) { "精品订阅源已移除，请按需添加订阅源" }
        try {
            val result = withTimeout(180_000) {
                when (rule.type) {
                    0 -> BookSourceSubscription.sync(rule, force = true)
                    1 -> RssSourceSubscription.sync(rule, force = true)
                    else -> error("此订阅类型请使用原有导入流程")
                } ?: error("订阅已删除或修改，请重试")
            }
            record(rule.id, "同步完成：${result.summary()}")
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            record(rule.id, "同步失败：${error.localizedMessage ?: "请检查网络后重试"}")
            throw error
        } finally {
            AutoTaskScheduler.refresh()
        }
    }
}
