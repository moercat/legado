package io.legado.app.ui.book.local

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.replaceBookAfterSourceChange
import io.legado.app.databinding.ActivityLocalChapterOrganizerBinding
import io.legado.app.databinding.DialogEditTextBinding
import io.legado.app.databinding.ItemLocalChapterOrganizerBinding
import io.legado.app.help.book.SavedBookHelp
import io.legado.app.model.webBook.WebBook
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.ui.widget.number.NumberPickerDialog
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocalChapterOrganizerActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLocalChapterOrganizerBinding
    private val items = arrayListOf<BookChapter>()
    private val selected = linkedSetOf<String>()
    private lateinit var adapter: ChapterAdapter
    private var book: Book? = null
    private var draggingUrls: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLocalChapterOrganizerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.titleBar.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        updateSelectionTitle()
        adapter = ChapterAdapter()
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition
                val b = to.bindingAdapterPosition
                if (a !in items.indices || b !in items.indices) return false
                val dragged = items[a]
                val groupUrls = draggingUrls.ifEmpty {
                    if (selected.contains(dragged.url)) {
                        items.filter { selected.contains(it.url) }.map { it.url }
                    } else listOf(dragged.url)
                }
                if (groupUrls.size == 1) {
                    val item = items.removeAt(a)
                    items.add(b.coerceIn(0, items.size), item)
                    adapter.notifyItemMoved(a, b)
                    return true
                }
                val originalTarget = items.getOrNull(b) ?: return false
                if (originalTarget.url in groupUrls) return false
                val originalFrom = items.indexOfFirst { it.url in groupUrls }
                val movingDown = b > originalFrom
                val group = items.filter { it.url in groupUrls }
                items.removeAll { it.url in groupUrls }
                val targetIndex = items.indexOfFirst { it.url == originalTarget.url }
                val insertAt = if (targetIndex < 0) items.size
                else (if (movingDown) targetIndex + 1 else targetIndex).coerceIn(0, items.size)
                items.addAll(insertAt, group)
                adapter.notifyDataSetChanged()
                return true
            }
            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    val position = viewHolder.bindingAdapterPosition
                    val chapter = items.getOrNull(position)
                    draggingUrls = if (chapter != null && selected.contains(chapter.url)) {
                        items.filter { selected.contains(it.url) }.map { it.url }
                    } else chapter?.let { listOf(it.url) }.orEmpty()
                } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                    draggingUrls = emptyList()
                }
            }
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
        }).attachToRecyclerView(binding.recyclerView)
        loadBook()
    }

    private fun loadBook() {
        val url = intent.getStringExtra("bookUrl") ?: run { finish(); return }
        lifecycleScope.launch {
            val loaded = withContext(IO) { appDb.bookDao.getBook(url) }
            if (loaded == null) { finish(); return@launch }
            book = loaded
            withContext(IO) { SavedBookHelp.prepare(loaded) }
            items.clear()
            items.addAll(withContext(IO) { SavedBookHelp.localChapters(loaded) })
            adapter.notifyDataSetChanged()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.local_chapter_organizer, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> { finish(); true }
            R.id.menu_select_all_local_chapters -> {
                selected.clear(); selected.addAll(items.map { it.url }); adapter.notifyDataSetChanged(); updateSelectionTitle(); true
            }
            R.id.menu_invert_local_chapters -> {
                items.forEach { if (!selected.add(it.url)) selected.remove(it.url) }
                adapter.notifyDataSetChanged(); updateSelectionTitle(); true
            }
            R.id.menu_move_selected_local_chapters -> { moveSelected(); true }
            R.id.menu_delete_selected_local_chapters -> { confirmDelete(); true }
            R.id.menu_reset_local_chapters_from_source -> { confirmResetFromSource(); true }
            R.id.menu_save_local_chapters -> { save(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun confirmDelete() {
        if (selected.isEmpty()) {
            toastOnUi(getString(R.string.organize_local_empty))
            return
        }
        alert(R.string.organize_local_delete, R.string.organize_local_delete_confirm) {
            okButton {
                items.removeAll { selected.contains(it.url) }
                selected.clear()
                adapter.notifyDataSetChanged(); updateSelectionTitle()
            }
            cancelButton()
        }
    }

    private fun confirmResetFromSource() {
        alert(R.string.organize_local_reset_from_source,
            R.string.organize_local_reset_from_source_confirm) {
            okButton { resetFromSource() }
            cancelButton()
        }
    }

    private fun resetFromSource() {
        val url = intent.getStringExtra("bookUrl") ?: return
        lifecycleScope.launch {
            val result = withContext(IO) {
                runCatching {
                    val current = requireNotNull(appDb.bookDao.getBook(url)) { "书籍不存在" }
                    val source = appDb.bookSourceDao.getBookSource(current.origin)
                        ?: error(getString(R.string.organize_local_no_source))
                    val newBook = current.copy()
                    val toc = WebBook.getChapterListAwait(source, newBook).getOrThrow()
                    require(toc.isNotEmpty()) { "书源目录为空" }
                    replaceBookAfterSourceChange(current, newBook, toc, preferCurrentToc = true)
                    newBook
                }
            }
            result.onSuccess { rebuilt ->
                book = rebuilt
                items.clear()
                items.addAll(withContext(IO) { SavedBookHelp.localChapters(rebuilt) })
                selected.clear()
                adapter.notifyDataSetChanged()
                updateSelectionTitle()
                toastOnUi(R.string.organize_local_reset_from_source_done)
            }.onFailure { error ->
                AppLog.put("按书源目录重建本地藏书失败", error)
                toastOnUi(getString(R.string.organize_local_reset_from_source_failed,
                    error.localizedMessage ?: "未知错误"))
            }
        }
    }

    private fun save() {
        val current = book ?: return
        lifecycleScope.launch {
            withContext(IO) { SavedBookHelp.organize(current, items.toList()) }
            toastOnUi(getString(R.string.organize_local_saved))
            finish()
        }
    }

    private fun updateSelectionTitle() {
        binding.titleBar.title = if (selected.isEmpty()) {
            getString(R.string.organize_local_chapters)
        } else {
            "${getString(R.string.organize_local_chapters)}（已选 ${selected.size}）"
        }
    }

    private fun moveSelected() {
        if (selected.isEmpty()) {
            toastOnUi(getString(R.string.organize_local_empty))
            return
        }
        val picked = items.filter { selected.contains(it.url) }
        val remaining = items.filterNot { selected.contains(it.url) }
        NumberPickerDialog(this)
            .setTitle(getString(R.string.organize_local_move))
            .setMinValue(1)
            .setMaxValue(remaining.size + 1)
            .setValue((remaining.indexOfFirst { it.index >= picked.first().index } + 1)
                .coerceIn(1, remaining.size + 1))
            .show { value ->
                val position = (value - 1).coerceIn(0, remaining.size)
                items.clear()
                items.addAll(remaining.take(position))
                items.addAll(picked)
                items.addAll(remaining.drop(position))
                adapter.notifyDataSetChanged()
                updateSelectionTitle()
            }
    }

    private inner class ChapterAdapter : RecyclerView.Adapter<ChapterHolder>() {
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ChapterHolder =
            ChapterHolder(ItemLocalChapterOrganizerBinding.inflate(layoutInflater, parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: ChapterHolder, position: Int) = holder.bind(items[position], position)
    }

    private inner class ChapterHolder(private val view: ItemLocalChapterOrganizerBinding) :
        RecyclerView.ViewHolder(view.root) {
        fun bind(chapter: BookChapter, position: Int) {
            view.tvIndex.text = (position + 1).toString()
            view.tvTitle.text = chapter.title
            view.tvStatus.text = chapter.url
            view.checkBox.setOnCheckedChangeListener(null)
            view.checkBox.isChecked = selected.contains(chapter.url)
            view.checkBox.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(chapter.url) else selected.remove(chapter.url)
                updateSelectionTitle()
            }
            view.tvTitle.setOnClickListener {
                val edit = DialogEditTextBinding.inflate(layoutInflater).apply {
                    editView.hint = getString(R.string.organize_local_title_hint)
                    editView.setText(chapter.title)
                    editView.setSelection(editView.text?.length ?: 0)
                }
                alert(title = getString(R.string.organize_local_title_hint)) {
                    customView { edit.root }
                    okButton {
                        val title = edit.editView.text?.toString()?.trim().orEmpty()
                        if (title.isNotEmpty()) {
                            val index = items.indexOfFirst { it.url == chapter.url }
                            if (index >= 0) {
                                items[index] = items[index].copy(title = title)
                                adapter.notifyItemChanged(index)
                            }
                        }
                    }
                    cancelButton()
                }
            }
            view.tvStatus.setOnClickListener {
                lifecycleScope.launch(IO) {
                    val content = book?.let { SavedBookHelp.localChapterContent(it, chapter) }
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        showDialogFragment(TextDialog(chapter.title, content ?: "正文未保存"))
                    }
                }
            }
        }
    }
}
