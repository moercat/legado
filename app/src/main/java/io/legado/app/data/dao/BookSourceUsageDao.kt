package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import io.legado.app.data.entities.BookSourceUsage

@Dao
interface BookSourceUsageDao {
    @Query("select * from book_source_usage where bookSourceUrl = :url")
    fun get(url: String): BookSourceUsage?

    @Query("""select u.* from book_source_usage u inner join book_source_check_states s
        on u.bookSourceUrl = s.bookSourceUrl and u.sourceRevision = s.sourceRevision""")
    fun current(): List<BookSourceUsage>

    @Query("""select u.* from book_source_usage u inner join book_source_check_states s
        on u.bookSourceUrl = s.bookSourceUrl and u.sourceRevision = s.sourceRevision
        where u.bookSourceUrl = :url""")
    fun current(url: String): BookSourceUsage?

    @Upsert
    fun save(usage: BookSourceUsage)
}
