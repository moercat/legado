package io.legado.app.ui.main.explore

import androidx.recyclerview.widget.DiffUtil
import io.legado.app.data.entities.BookSourcePart


class ExploreDiffItemCallBack : DiffUtil.ItemCallback<BookSourcePart>() {

    override fun areItemsTheSame(oldItem: BookSourcePart, newItem: BookSourcePart): Boolean {
        return oldItem == newItem
    }

    override fun areContentsTheSame(oldItem: BookSourcePart, newItem: BookSourcePart): Boolean {
        return oldItem.bookSourceName == newItem.bookSourceName &&
            oldItem.bookSourceType == newItem.bookSourceType &&
            oldItem.bookSourceGroup == newItem.bookSourceGroup &&
            oldItem.lastUpdateTime == newItem.lastUpdateTime &&
            oldItem.sourceRevision == newItem.sourceRevision &&
            oldItem.hasLoginUrl == newItem.hasLoginUrl
    }

}
