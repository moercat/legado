package io.legado.app.ui.rss.subscription

import android.annotation.SuppressLint
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isGone
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.activity.viewModels
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.RuleSub
import io.legado.app.databinding.ActivityRuleSubBinding
import io.legado.app.databinding.DialogRuleSubEditBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.association.ImportReplaceRuleDialog
import io.legado.app.ui.association.ImportRssSourceDialog
import io.legado.app.ui.widget.recycler.ItemTouchCallback
import io.legado.app.service.AutoTaskScheduler
import io.legado.app.model.RuleSubscriptionSync
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 规则订阅界面
 */
class RuleSubActivity : BaseActivity<ActivityRuleSubBinding>(),
    RuleSubAdapter.Callback {

    override val binding by viewBinding(ActivityRuleSubBinding::inflate)
    private val adapter by lazy { RuleSubAdapter(this, this) }
    private val syncModel by viewModels<RuleSubSyncViewModel>()
    private var subscriptionEditor: AlertDialog? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initView()
        initData()
        syncModel.message.observe(this) {
            binding.tvSyncResult.text = it
            binding.tvSyncResult.isGone = false
            adapter.notifyDataSetChanged()
        }
        syncModel.busy.observe(this) {
            binding.progressSync.isGone = !it
            adapter.syncing = it
            adapter.notifyDataSetChanged()
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.source_subscription, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_add -> {
                val order = appDb.ruleSubDao.maxOrder + 1
                editSubscription(RuleSub(customOrder = order))
            }
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun initView() {
        binding.recyclerView.adapter = adapter
        binding.recyclerView.applyNavigationBarPadding()
        val itemTouchCallback = ItemTouchCallback(adapter)
        itemTouchCallback.isCanDrag = true
        ItemTouchHelper(itemTouchCallback).attachToRecyclerView(binding.recyclerView)
    }

    override fun syncSubscription(ruleSub: RuleSub) = syncModel.sync(ruleSub)

    private fun initData() {
        lifecycleScope.launch {
            withContext(IO) { RuleSubscriptionSync.ensureDefaults() }
            appDb.ruleSubDao.flowAll().catch {
                AppLog.put("规则订阅界面获取数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).conflate().collect {
                binding.tvEmptyMsg.isGone = it.isNotEmpty()
                adapter.setItems(it)
            }
        }
    }

    override fun openSubscription(ruleSub: RuleSub) {
        if (ruleSub.type == 0 && ruleSub.url.removeSuffix("/") ==
            io.legado.app.model.SourceRepositoryDefaults.premiumBooksUrl.removeSuffix("/")) {
            syncSubscription(ruleSub)
            return
        }
        when (ruleSub.type) {
            0 -> showDialogFragment(
                ImportBookSourceDialog(ruleSub.url)
            )
            1 -> showDialogFragment(
                ImportRssSourceDialog(ruleSub.url)
            )
            2 -> showDialogFragment(
                ImportReplaceRuleDialog(ruleSub.url)
            )
        }
    }

    @SuppressLint("SetTextI18n")
    override fun editSubscription(ruleSub: RuleSub) {
        if (subscriptionEditor?.isShowing == true) return
        subscriptionEditor = alert(R.string.rule_subscription) {
            val alertBinding = DialogRuleSubEditBinding.inflate(layoutInflater).apply {
                if (ruleSub.type !in 0..<spType.count) {
                    ruleSub.type = 0
                }
                spType.setSelection(ruleSub.type)
                etName.setText(ruleSub.name)
                etUrl.setText(ruleSub.url)
                autoUpdate.isChecked = ruleSub.autoUpdate
                silentUpdate.isChecked = ruleSub.silentUpdate
                etUpdateInterval.setText(ruleSub.updateInterval.toString())
                etUpdateInterval.isEnabled = ruleSub.autoUpdate
                if (ruleSub.updateInterval > 0) {
                    silentUpdate.isEnabled = true
                }
                autoUpdate.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked && ruleSub.updateInterval == 0){
                        etUpdateInterval.setText("24")
                    }
                    else if (!isChecked) {
                        etUpdateInterval.setText("0")
                    }
                    etUpdateInterval.isEnabled = isChecked
                    silentUpdate.isEnabled = isChecked
                }
                etUpdateInterval.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                    }
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    }
                    override fun afterTextChanged(s: Editable?) {
                        if (s.toString().toIntOrNull() == 0) {
                            silentUpdate.isChecked = false
                            autoUpdate.isChecked = false
                            silentUpdate.isEnabled = false
                        }
                        else {
                            silentUpdate.isEnabled = true
                        }
                    }
                })
            }
            customView { alertBinding.root }
            okButton {
                lifecycleScope.launch {
                    ruleSub.type = alertBinding.spType.selectedItemPosition
                    ruleSub.name = alertBinding.etName.text?.toString() ?: ""
                    ruleSub.url = alertBinding.etUrl.text?.toString() ?: ""
                    ruleSub.url = ruleSub.url.trim()
                    ruleSub.autoUpdate = alertBinding.autoUpdate.isChecked
                    ruleSub.silentUpdate = alertBinding.silentUpdate.isChecked
                    val intervalText = alertBinding.etUpdateInterval.text?.toString()
                    ruleSub.updateInterval = if (intervalText.isNullOrEmpty()) {
                        0
                    } else {
                        intervalText.toIntOrNull() ?: 0
                    }
                    if (ruleSub.autoUpdate) ruleSub.updateInterval = ruleSub.updateInterval.coerceAtLeast(1)
                    if (ruleSub.url.isBlank()) {
                        toastOnUi(getString(R.string.null_url))
                        return@launch
                    }
                    val rs = withContext(IO) {
                        appDb.ruleSubDao.findByUrl(ruleSub.url)
                    }
                    if (rs != null && rs.id != ruleSub.id) {
                        toastOnUi("${getString(R.string.url_already)}(${rs.name})")
                        return@launch
                    }
                    val firstImport = withContext(IO) {
                        val firstImport = appDb.ruleSubDao.findById(ruleSub.id) == null
                        appDb.ruleSubDao.insert(ruleSub.copy(update = if (firstImport) 0 else ruleSub.update))
                        AutoTaskScheduler.refresh(this@RuleSubActivity)
                        firstImport
                    }
                    if (firstImport && ruleSub.type in 0..1 && ruleSub.silentUpdate) {
                        syncModel.sync(ruleSub)
                    }
                }
            }
            cancelButton()
        }
    }

    override fun onDestroy() {
        subscriptionEditor?.dismiss()
        subscriptionEditor = null
        super.onDestroy()
    }

    override fun delSubscription(ruleSub: RuleSub) {
        lifecycleScope.launch(IO) {
            appDb.ruleSubDao.delete(ruleSub)
            AutoTaskScheduler.refresh(this@RuleSubActivity)
        }
    }

    override fun updateSourceSub(vararg ruleSub: RuleSub) {
        lifecycleScope.launch(IO) {
            appDb.ruleSubDao.update(*ruleSub)
            AutoTaskScheduler.refresh(this@RuleSubActivity)
        }
    }

    override fun upOrder() {
        lifecycleScope.launch(IO) {
            val sourceSubs = appDb.ruleSubDao.all
            for ((index: Int, ruleSub: RuleSub) in sourceSubs.withIndex()) {
                ruleSub.customOrder = index + 1
            }
            appDb.ruleSubDao.update(*sourceSubs.toTypedArray())
            AutoTaskScheduler.refresh(this@RuleSubActivity)
        }
    }

}
