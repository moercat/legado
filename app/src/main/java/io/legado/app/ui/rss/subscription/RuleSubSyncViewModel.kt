package io.legado.app.ui.rss.subscription

import android.app.Application
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.data.entities.RuleSub
import io.legado.app.model.RepositorySourceKind
import io.legado.app.model.RuleSubscriptionSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RuleSubSyncViewModel(application: Application) : BaseViewModel(application) {
    val busy = MutableLiveData(false)
    val message = MutableLiveData<String>()

    @Deprecated("普通源仓库入口已移除，仅兼容旧页面状态")
    fun connect(kind: RepositorySourceKind, automatic: Boolean, collections: Boolean = false) = runSync {
        RuleSubscriptionSync.repository(kind, automatic, collections)
    }

    fun sync(rule: RuleSub) = runSync { rule }

    private fun runSync(subscription: () -> RuleSub) {
        if (busy.value == true) return
        busy.value = true
        message.value = "正在获取规则并去重，请稍候…"
        viewModelScope.launch {
            try {
                val result = withContext(IO) { RuleSubscriptionSync.syncNow(subscription()) }
                message.value = "同步完成：${result.summary()}。导入成功不代表源站已通过可用性检测。"
            } catch (error: TimeoutCancellationException) {
                message.value = "同步超时，请检查网络后点「立即同步」重试"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message.value = "同步失败：${error.localizedMessage ?: "请检查网络后重试"}"
            } finally {
                busy.value = false
            }
        }
    }
}
