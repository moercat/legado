package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/** Device-local evidence, separate from imported/exported source rules and manual weights. */
@Entity(tableName = "book_source_usage", foreignKeys = [ForeignKey(
    entity = BookSource::class, parentColumns = ["bookSourceUrl"],
    childColumns = ["bookSourceUrl"], onDelete = ForeignKey.CASCADE,
)])
data class BookSourceUsage(
    @PrimaryKey val bookSourceUrl: String,
    val sourceRevision: String,
    val searchScore: Double = 0.0,
    val contentScore: Double = 0.0,
    val lastSearchAt: Long = 0,
    val lastContentAt: Long = 0,
    val lastFailureAt: Long = 0,
    val lastSearchKey: String = "",
    val lastContentKey: String = "",
)
