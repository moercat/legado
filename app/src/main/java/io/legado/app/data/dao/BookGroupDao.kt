package io.legado.app.data.dao

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import io.legado.app.constant.BookType
import io.legado.app.data.entities.BookGroup
import kotlinx.coroutines.flow.Flow

@Dao
interface BookGroupDao {

    @Query("select * from book_groups where groupId = :id")
    fun getByID(id: Long): BookGroup?

    @Query("select * from book_groups where groupName = :groupName")
    fun getByName(groupName: String): BookGroup?

    @Query("SELECT * FROM book_groups WHERE groupId NOT IN (-2, -3, -4, -5, -6, -11) ORDER BY `order`")
    fun flowAll(): Flow<List<BookGroup>>

    @get:Query(
        """
        SELECT book_groups.* FROM book_groups
        where show > 0 
        and groupId not in (-2, -3, -4, -5, -6, -11)
        and (
            (groupId >= 0 and exists (
                select 1 from books where `group` & book_groups.groupId > 0
                and type & ${BookType.notShelf} = 0
            ))
            or groupId = -1
            or (groupId = ${BookGroup.IdSaved} and exists (
                select 1 from books where type & ${BookType.locallySaved} > 0
                and type & ${BookType.notShelf} = 0
                and type & ${BookType.importing} = 0
                and type & ${BookType.importFailed} = 0
            ))
            or (groupId = ${BookGroup.IdImporting} and exists (
                select 1 from books where type & ${BookType.importing} > 0
            ))
            or (groupId = ${BookGroup.IdImportFailed} and exists (
                select 1 from books where type & ${BookType.importFailed} > 0
            ))
        )
        ORDER BY `order`"""
    )
    val show: LiveData<List<BookGroup>>

    @Query("SELECT * FROM book_groups where groupId >= 0 ORDER BY `order`")
    fun flowSelect(): Flow<List<BookGroup>>

    @get:Query("SELECT sum(groupId) FROM book_groups where groupId >= 0")
    val idsSum: Long

    @get:Query("SELECT MAX(`order`) FROM book_groups where groupId >= 0")
    val maxOrder: Int

    @get:Query("SELECT * FROM book_groups ORDER BY `order`")
    val all: List<BookGroup>

    @get:Query("select count(*) < 63 from book_groups where groupId > 0")
    val canAddGroup: Boolean

    @Query("update book_groups set show = 1 where groupId = :groupId")
    fun enableGroup(groupId: Long)

    @Query("select groupName from book_groups where groupId > 0 and (groupId & :id) > 0")
    fun getGroupNames(id: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg bookGroup: BookGroup)

    @Update
    fun update(vararg bookGroup: BookGroup)

    @Delete
    fun delete(vararg bookGroup: BookGroup)

    fun isInRules(id: Long): Boolean {
        if (id < 0) {
            return true
        }
        return id and (id - 1) == 0L
    }

    fun getUnusedId(): Long {
        var id = 1L
        val idsSum = idsSum
        while (id and idsSum != 0L) {
            id = id.shl(1)
        }
        return id
    }
}
