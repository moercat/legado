package io.legado.app.service

/** Spread repeated site rules through the queue so waiting sites do not occupy every worker. */
internal fun <T> interleaveSourceChecks(items: List<T>, host: (T) -> String): List<T> {
    val queues = items.groupBy(host).values.map { ArrayDeque(it) }.toMutableList()
    return buildList(items.size) {
        while (queues.isNotEmpty()) {
            val iterator = queues.iterator()
            while (iterator.hasNext()) {
                val queue = iterator.next()
                add(queue.removeFirst())
                if (queue.isEmpty()) iterator.remove()
            }
        }
    }
}
