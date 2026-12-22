package io.legado.app.ui.main.explore

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewConfiguration
import androidx.appcompat.widget.SearchView
import androidx.core.view.isGone
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import io.legado.app.R
import io.legado.app.base.VMBaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.databinding.FragmentExploreBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.SourceAffinity
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.ui.book.explore.ExploreShowActivity
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.book.source.manage.BookSourceCategory
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.utils.applyTint
import io.legado.app.utils.flowWithLifecycleAndDatabaseChange
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

internal fun exploreScrollState(
    pending: Pair<Int, Int>?,
    position: Int,
    currentTop: Int?,
): Pair<Pair<Int, Int>?, Int> {
    val offset = pending?.takeIf { it.first == position }?.second ?: currentTop ?: 0
    val nextPending: Pair<Int, Int>? = if (pending?.first == position) null else position to offset
    return nextPending to offset
}

/**
 * 发现界面
 */
class ExploreFragment() : VMBaseFragment<ExploreViewModel>(R.layout.fragment_explore),
    MainFragmentInterface,
    ExploreAdapter.CallBack {

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    override val position: Int? get() = arguments?.getInt("position")

    override val viewModel by viewModels<ExploreViewModel>()
    private val binding by viewBinding(FragmentExploreBinding::bind)
    private val adapter by lazy { ExploreAdapter(requireContext(), this) }
    private val linearLayoutManager by lazy { LinearLayoutManager(context) }
    private val searchView: SearchView by lazy {
        binding.titleBar.findViewById(R.id.search_view)
    }
    private val diffItemCallBack = ExploreDiffItemCallBack()
    private var exploreFlowJob: Job? = null
    private var selectedCategory = BookSourceCategory.NOVEL
    private var searchKey = ""
    private var renderingTabs = false
    private var pendingExploreScroll: Pair<Int, Int>? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        savedInstanceState?.let {
            selectedCategory = BookSourceCategory.entries.firstOrNull { category ->
                category.name == it.getString("exploreType")
            } ?: BookSourceCategory.NOVEL
            searchKey = it.getString("exploreQuery").orEmpty()
        }
        setSupportToolbar(binding.titleBar.toolbar)
        initSearchView()
        initRecyclerView()
        renderFilterTabs()
        upExploreData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("exploreType", selectedCategory.name)
        outState.putString("exploreQuery", searchKey)
        super.onSaveInstanceState(outState)
    }

    override fun onCompatCreateOptionsMenu(menu: Menu) {
        super.onCompatCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.main_explore, menu)
    }

    private fun initSearchView() {
        searchView.applyTint(primaryTextColor)
        searchView.isSubmitButtonEnabled = true
        searchView.queryHint = getString(R.string.screen_find)
        searchView.setQuery(searchKey, false)
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                return false
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                upExploreData(newText)
                return false
            }
        })
    }

    private fun initRecyclerView() {
        binding.rvFind.setEdgeEffectColor(primaryColor)
        binding.rvFind.layoutManager = linearLayoutManager
        // Category height changes immediately; moving the following rows would overlap it.
        binding.rvFind.itemAnimator = null
        binding.rvFind.adapter = adapter
        binding.fastScroller.attachRecyclerView(binding.rvFind)
        upFastScrollerBar()
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                super.onItemRangeInserted(positionStart, itemCount)
                if (positionStart == 0) {
                    binding.rvFind.scrollToPosition(0)
                }
            }
        })
    }

    private fun upFastScrollerBar() {
        val show = AppConfig.showDiscoveryFastScroller
        binding.fastScroller.isEnabled = show
        binding.rvFind.scrollBarSize = if (show) {
            0
        } else {
            ViewConfiguration.get(requireContext()).scaledScrollBarSize
        }
    }

    private fun upExploreData(searchKey: String? = null) {
        if (searchKey != null) this.searchKey = searchKey.trim()
        exploreFlowJob?.cancel()
        exploreFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            val query = this@ExploreFragment.searchKey
            val sources = if (query.isEmpty()) appDb.bookSourceDao.flowExplore()
                else appDb.bookSourceDao.flowExplore(query)
            sources.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.BOOK_SOURCE_TABLE_NAME
            ).catch {
                AppLog.put("发现界面更新数据出错", it)
            }.conflate().flowOn(IO).collect {
                val filtered = it.filter { part -> selectedCategory.matches(part.bookSourceType) }
                binding.tvEmptyMsg.isGone = filtered.isNotEmpty()
                binding.tvEmptyMsg.setText(if (query.isEmpty()) R.string.explore_empty_type else R.string.explore_empty_search)
                val ranked = withContext(IO) { SourceAffinity.order(filtered) }
                adapter.setItems(ranked, diffItemCallBack)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        upFastScrollerBar()
        upExploreData()
        adapter.upResumed(true)
    }

    override fun onPause() {
        adapter.upResumed(false)
        searchView.clearFocus()
        adapter.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        binding.fastScroller.detachRecyclerView()
        super.onDestroyView()
    }

    private fun renderFilterTabs() {
        if (renderingTabs || !isAdded) return
        renderingTabs = true
        try {
            val categories = listOf(
                BookSourceCategory.NOVEL to R.string.explore_type_novel,
                BookSourceCategory.ALL to R.string.explore_type_all,
                BookSourceCategory.IMAGE to R.string.explore_type_image,
                BookSourceCategory.VIDEO to R.string.explore_type_video,
                BookSourceCategory.AUDIO to R.string.explore_type_audio,
                BookSourceCategory.FILE to R.string.explore_type_file,
                BookSourceCategory.OTHER to R.string.explore_type_other,
            )
            binding.sourceTypeTabs.clearOnTabSelectedListeners()
            binding.sourceTypeTabs.removeAllTabs()
            categories.forEach { (category, label) ->
                binding.sourceTypeTabs.addTab(binding.sourceTypeTabs.newTab().setText(label).setTag(category), category == selectedCategory)
            }
            binding.sourceTypeTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    val category = tab.tag as BookSourceCategory
                    if (selectedCategory != category) {
                        selectedCategory = category
                        binding.rvFind.scrollToPosition(0)
                        upExploreData(searchView.query?.toString())
                    }
                }
                override fun onTabUnselected(tab: TabLayout.Tab) = Unit
                override fun onTabReselected(tab: TabLayout.Tab) = Unit
            })
        } finally {
            renderingTabs = false
        }
    }

    override val scope: CoroutineScope
        get() = viewLifecycleOwner.lifecycleScope

    override fun onCompatOptionsItemSelected(item: MenuItem) {
        super.onCompatOptionsItemSelected(item)
        when {
            item.itemId == R.id.menu_source_manage -> startActivity<BookSourceActivity>()
        }
    }

    override fun scrollTo(pos: Int) {
        val layoutManager = binding.rvFind.layoutManager as LinearLayoutManager
        val currentTop = layoutManager.findViewByPosition(pos)?.let { layoutManager.getDecoratedTop(it) }
        val (nextPending, offset) = exploreScrollState(pendingExploreScroll, pos, currentTop)
        pendingExploreScroll = nextPending
        layoutManager.scrollToPositionWithOffset(pos, offset)
    }

    override fun openExplore(sourceUrl: String, title: String, exploreUrl: String?) {
        if (exploreUrl.isNullOrBlank()) return
        startActivity<ExploreShowActivity> {
            putExtra("exploreName", title)
            putExtra("sourceUrl", sourceUrl)
            putExtra("exploreUrl", exploreUrl)
            putExtra("showExploreCategories", true)
        }
    }

    override fun editSource(sourceUrl: String) {
        startActivity<BookSourceEditActivity> {
            putExtra("sourceUrl", sourceUrl)
        }
    }

    override fun toTop(source: BookSourcePart) {
        viewModel.topSource(source)
    }

    override fun deleteSource(source: BookSourcePart) {
        alert(R.string.draw) {
            setMessage(getString(R.string.sure_del) + "\n" + source.bookSourceName)
            noButton()
            yesButton {
                viewModel.deleteSource(source)
            }
        }
    }

    override fun searchBook(bookSource: BookSourcePart) {
        SearchActivity.start(requireContext(), bookSource)
    }

    fun compressExplore() {
        if (!adapter.compressExplore()) {
            if (AppConfig.isEInkMode) {
                binding.rvFind.scrollToPosition(0)
            } else {
                binding.rvFind.smoothScrollToPosition(0)
            }
        }
    }

}
