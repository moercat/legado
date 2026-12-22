package io.legado.app.ui.association

import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.lib.dialogs.alert
import io.legado.app.model.PremiumSourceSync
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 精品书源同步。
 * 清单托管在文件服务上，由仓库 tools/source-governance 生成。
 */
fun ComponentActivity.confirmSyncPremiumSources() {
    alert(R.string.premium_source_sync) {
        setMessage(getString(R.string.premium_source_sync_confirm))
        okButton {
            toastOnUi(R.string.premium_source_syncing)
            lifecycleScope.launch {
                val message = try {
                    withContext(IO) { PremiumSourceSync.syncBooks() }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    getString(
                        R.string.premium_source_sync_failed,
                        error.localizedMessage ?: "网络异常"
                    )
                }
                toastOnUi(message)
            }
        }
        cancelButton()
    }
}
