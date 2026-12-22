package io.legado.app.help.source

import com.google.gson.JsonParseException
import io.legado.app.exception.NoStackTraceException
import org.junit.Assert.*
import org.junit.Test

class RssSourceCollectionTest {
    @Test fun blankTrailingRecordDoesNotRejectTheOtherSeventyFourSources() {
        val items = (1..74).map {
            """{"sourceUrl":"https://example.com/feed/$it","sourceName":"Feed $it","singleUrl":true}"""
        } + """{"sourceUrl":"","sourceName":"","singleUrl":true}"""
        val result = parseRssSourceCollection(items.joinToString(",", "[", "]"))
        assertEquals(74, result.sources.size)
        assertEquals(1, result.invalid)
        assertTrue(result.sources.all { it.singleUrl })
    }

    @Test fun trimsOnlyTheSourceKeyAndKeepsExecutableRulesUnchanged() {
        val result = parseRssSourceCollection("""[
            {"sourceUrl":"  https://example.com/feed  ","sourceName":"Feed",
             "ruleContent":"  @js: result + ' ';  ","header":"  header  "}
        ]""")
        val source = result.sources.single()
        assertEquals("https://example.com/feed", source.sourceUrl)
        assertEquals("  @js: result + ' ';  ", source.ruleContent)
        assertEquals("  header  ", source.header)
        assertEquals(0, result.invalid)
    }

    @Test fun skipsOnlyMalformedEntriesAndCountsThem() {
        val result = parseRssSourceCollection("""[
            {"sourceUrl":"https://example.com/valid"},
            null, "not a source", 7, [], {},
            {"sourceUrl":null},{"sourceUrl":"   "},{"sourceUrl":17},
            {"sourceUrl":{}},{"sourceUrl":[]},
            {"sourceUrl":"https://example.com/bad-field","enabled":[]},
            {"sourceUrl":"custom-source-key","sourceName":"Custom"}
        ]""")
        assertEquals(listOf("https://example.com/valid", "custom-source-key"), result.sources.map { it.sourceUrl })
        assertEquals(11, result.invalid)
    }

    @Test fun allInvalidOrEmptyCollectionFailsInsteadOfReportingSuccess() {
        for (json in listOf("[]", """[{"sourceUrl":""},null]""")) {
            val error = assertThrows(NoStackTraceException::class.java) { parseRssSourceCollection(json) }
            assertTrue(error.message.orEmpty().contains("没有有效条目"))
        }
    }

    @Test fun invalidJsonStillFailsAsAWhole() {
        assertThrows(JsonParseException::class.java) { parseRssSourceCollection("[{\"sourceUrl\":]") }
    }
}
