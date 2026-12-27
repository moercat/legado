package io.legado.app.model

/** A batch keeps the settings it started with, even when the settings dialog changes. */
internal data class SourceCheckOptions(
    val keyword: String,
    val timeout: Long,
    val detailedErrors: Boolean,
    val domain: Boolean,
    val search: Boolean,
    val discovery: Boolean,
    val info: Boolean,
    val category: Boolean,
    val content: Boolean,
    val parallelism: Int,
) {
    val needsBook get() = info || category || content
}
