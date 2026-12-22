package io.legado.app.ui.rss.subscription

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.RuleSub
import io.legado.app.databinding.ItemRuleSubBinding
import io.legado.app.ui.widget.popupActionMenu
import io.legado.app.ui.widget.recycler.ItemTouchCallback
import io.legado.app.model.RuleSubscriptionSync
import io.legado.app.model.SourceRepositoryDefaults
import androidx.core.view.isVisible


class RuleSubAdapter(context: Context, val callBack: Callback) :
    RecyclerAdapter<RuleSub, ItemRuleSubBinding>(context),
    ItemTouchCallback.Callback {

    private val typeArray = context.resources.getStringArray(R.array.rule_type)
    var syncing = false

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemRuleSubBinding,
        item: RuleSub,
        payloads: MutableList<Any>
    ) {
        binding.tvType.text = typeArray.getOrElse(item.type) { "" }
        binding.tvName.text = item.name
        binding.tvUrl.text = item.url
        val automatic = item.autoUpdate && item.silentUpdate
        val mode = if (automatic) context.getString(R.string.source_repository_auto_state,
            item.updateInterval.coerceAtLeast(1)) else context.getString(R.string.source_repository_manual_state)
        val scope = if (item.url.removeSuffix("/") == SourceRepositoryDefaults.premiumBooksUrl.removeSuffix("/")) {
            " · 精品源"
        } else ""
        binding.tvSyncStatus.text = "$mode$scope · ${RuleSubscriptionSync.lastResult(item.id)
            ?: context.getString(R.string.source_repository_result_empty)}"
        binding.btnSyncNow.isVisible = item.type in 0..1
        binding.btnSyncNow.isEnabled = !syncing
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemRuleSubBinding) {
        binding.root.setOnClickListener {
            callBack.openSubscription(getItem(holder.layoutPosition)!!)
        }
        binding.ivEdit.setOnClickListener {
            callBack.editSubscription(getItem(holder.layoutPosition)!!)
        }
        binding.ivMenuMore.setOnClickListener {
            showMenu(binding.ivMenuMore, holder.layoutPosition)
        }
        binding.btnSyncNow.setOnClickListener {
            getItem(holder.layoutPosition)?.let(callBack::syncSubscription)
        }
    }

    private fun showMenu(view: View, position: Int) {
        val source = getItem(position) ?: return
        popupActionMenu(context) {
            item(context.getString(R.string.delete), "delete")
            danger("delete")
        }.show(view) { action ->
            if (action == "delete") callBack.delSubscription(source)
        }
    }

    override fun getViewBinding(parent: ViewGroup): ItemRuleSubBinding {
        return ItemRuleSubBinding.inflate(inflater, parent, false)
    }

    override fun swap(srcPosition: Int, targetPosition: Int): Boolean {
        val srcItem = getItem(srcPosition)
        val targetItem = getItem(targetPosition)
        if (srcItem != null && targetItem != null) {
            if (srcItem.customOrder == targetItem.customOrder) {
                callBack.upOrder()
            } else {
                val srcOrder = srcItem.customOrder
                srcItem.customOrder = targetItem.customOrder
                targetItem.customOrder = srcOrder
                movedItems.add(srcItem)
                movedItems.add(targetItem)
            }
        }
        swapItem(srcPosition, targetPosition)
        return true
    }

    private val movedItems = hashSetOf<RuleSub>()

    override fun onClearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        if (movedItems.isNotEmpty()) {
            callBack.updateSourceSub(*movedItems.toTypedArray())
            movedItems.clear()
        }
    }

    interface Callback {
        fun openSubscription(ruleSub: RuleSub)
        fun editSubscription(ruleSub: RuleSub)
        fun delSubscription(ruleSub: RuleSub)
        fun updateSourceSub(vararg ruleSub: RuleSub)
        fun upOrder()
        fun syncSubscription(ruleSub: RuleSub)
    }

}
