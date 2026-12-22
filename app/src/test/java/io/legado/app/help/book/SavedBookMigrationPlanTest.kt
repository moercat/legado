package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SavedBookMigrationPlanTest {
    @get:Rule val root = TemporaryFolder()

    private fun folder(name: String, body: String): File = root.newFolder(name).apply {
        resolve("chapter.nb").writeText(body)
    }

    private fun plan(old: File, target: File, staging: File) = SavedBookMigrationPlan(
        emptyList(), staging, old, target, File(root.root, "old-backup"), File(root.root, "target-backup"))

    @Test fun `database failure rolls back target while keeping the original collection`() {
        val old = folder("old", "original")
        val target = folder("target", "previous target")
        val staging = folder("staging", "merged")
        val plan = plan(old, target, staging)
        plan.publish()
        assertEquals("original", old.resolve("chapter.nb").readText())
        assertEquals("merged", target.resolve("chapter.nb").readText())
        plan.rollback()
        assertEquals("original", old.resolve("chapter.nb").readText())
        assertEquals("previous target", target.resolve("chapter.nb").readText())
        assertFalse(staging.exists())
    }

    @Test fun `successful commit leaves only the merged collection`() {
        val old = folder("old", "original")
        val target = File(root.root, "target")
        val plan = plan(old, target, folder("staging", "merged"))
        plan.publish()
        assertTrue(old.exists())
        plan.finish()
        assertFalse(old.exists())
        assertEquals("merged", target.resolve("chapter.nb").readText())
    }

    @Test fun `same book reconciliation can roll back the directory replacement`() {
        val old = folder("old", "original")
        val plan = plan(old, old, folder("staging", "merged"))
        plan.publish()
        plan.rollback()
        assertEquals("original", old.resolve("chapter.nb").readText())
    }

    @Test fun `failed publication restores the previous target immediately`() {
        val old = folder("old", "original")
        val target = folder("target", "previous target")
        val plan = plan(old, target, File(root.root, "missing-staging"))
        assertTrue(runCatching { plan.publish() }.isFailure)
        plan.rollback()
        assertEquals("original", old.resolve("chapter.nb").readText())
        assertEquals("previous target", target.resolve("chapter.nb").readText())
    }
}
