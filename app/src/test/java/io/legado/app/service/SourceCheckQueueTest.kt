package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceCheckQueueTest {
    @Test fun `same host entries are interleaved`() {
        val result = interleaveSourceChecks(listOf("a1", "a2", "b1", "a3")) { it.substring(0, 1) }
        assertEquals(listOf("a1", "b1", "a2", "a3"), result)
    }
}
