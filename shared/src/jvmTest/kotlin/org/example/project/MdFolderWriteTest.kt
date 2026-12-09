package org.example.project

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.platform.JvmMdFolder

/**
 * User rule 2026-12-09: an account's md elements are one folder on the device, in step with the app both ways — what the
 * app holds written there, what is changed there read back, never written over unread, and only what the app wrote taken out.
 */
class MdFolderWriteTest {
    private fun withFolder(body: (File) -> Unit) {
        val folder = Files.createTempDirectory("md-folder").toFile()
        try {
            body(folder)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun the_app_writes_its_files_and_takes_out_only_those_it_wrote() = withFolder { dir ->
        val told = CopyOnWriteArrayList<List<MdDomain.FolderChange>>()
        val folder = JvmMdFolder(dir, { told += it }, watch = false)
        folder.write(mapOf("gone.md" to "old", "CLAUDE.md" to "guide 1"))
        folder.settle()
        File(dir, "notes.txt").writeText("kept")
        folder.write(mapOf("home.md" to "# Home é", "CLAUDE.md" to "guide 2"))
        folder.settle()
        assertFalse(File(dir, "gone.md").exists(), "a removed md element leaves no file")
        assertEquals("# Home é", File(dir, "home.md").readText(Charsets.UTF_8))
        assertEquals("guide 2", File(dir, "CLAUDE.md").readText())
        assertTrue(File(dir, "notes.txt").exists())
        assertTrue(told.isEmpty(), "the app's own writes are not read back: $told")
        folder.close()
    }

    @Test
    fun a_change_made_outside_the_app_is_read_back_before_anything_is_written_over_it() = withFolder { dir ->
        val told = CopyOnWriteArrayList<List<MdDomain.FolderChange>>()
        val folder = JvmMdFolder(dir, { told += it }, watch = false)
        folder.write(mapOf("a.md" to "# A", "b.md" to "# B"))
        folder.settle()
        File(dir, "a.md").writeText("# A edited")
        File(dir, "b.md").delete()
        File(dir, "new.md").writeText("# New")
        // The next write finds them first: it hands them over and writes nothing over them.
        folder.write(mapOf("a.md" to "# A", "b.md" to "# B"))
        folder.settle()
        assertEquals(
            setOf(MdDomain.FolderChange("a.md", "# A edited"), MdDomain.FolderChange("b.md", null), MdDomain.FolderChange("new.md", "# New")),
            told.single().toSet(),
        )
        assertEquals("# A edited", File(dir, "a.md").readText())
        // What the app then holds is written: new.md was read, so it is the app's to take out.
        folder.write(mapOf("a.md" to "# A edited", "new-2.md" to "# New"))
        folder.settle()
        assertFalse(File(dir, "new.md").exists())
        assertEquals(1, told.size)
        folder.close()
    }

    @Test
    fun a_file_edited_while_the_app_was_closed_is_read_back_at_the_next_start() = withFolder { dir ->
        val first = JvmMdFolder(dir, {}, watch = false)
        first.write(mapOf("a.md" to "# A"))
        first.settle()
        first.close()
        File(dir, "a.md").writeText("# A, edited while closed")
        val told = CopyOnWriteArrayList<List<MdDomain.FolderChange>>()
        val second = JvmMdFolder(dir, { told += it }, watch = false)
        second.write(mapOf("a.md" to "# A"))
        second.settle()
        assertEquals(listOf(MdDomain.FolderChange("a.md", "# A, edited while closed")), told.single())
        second.close()
    }

    @Test
    fun an_edit_is_found_on_the_systems_event() = withFolder { dir ->
        val told = java.util.concurrent.LinkedBlockingQueue<List<MdDomain.FolderChange>>()
        val folder = JvmMdFolder(dir, { told += it })
        folder.write(mapOf("a.md" to "# A"))
        folder.settle()
        File(dir, "a.md").writeText("# A by Claude")
        val changes = told.poll(20, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(listOf(MdDomain.FolderChange("a.md", "# A by Claude")), changes)
        folder.close()
    }
}
