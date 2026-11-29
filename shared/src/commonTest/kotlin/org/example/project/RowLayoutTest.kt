package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.domain.SearchDomain.SettingRole
import org.example.project.scheduler.domain.SearchDomain.RowPart

/**
 * User rule 2026-11-22: a search configuration, **"Row layout"**, says what a task row shows and in which order — e.g. the
 * expansion arrow, then the priority relative to the parent, then the title uncut, the list scrolling sideways for a wide
 * title. Empty is the default row.
 */
class RowLayoutTest {
    @Test
    fun a_layout_survives_the_store_and_an_older_configuration_has_the_default_row() {
        val config = SearchDomain.Config(rowLayout = RowPart.ARROW_RELATIVE_TITLE)
        val back = SearchDomain.Config.decode(config.encode())!!
        assertEquals(listOf(RowPart.Arrow, RowPart.RelativePriority, RowPart.Title), back.rowLayout)
        // Written by a build before the setting: no field, the default row.
        assertEquals(emptyList(), SearchDomain.Config.decode("{}")!!.rowLayout)
    }

    @Test
    fun a_part_this_build_does_not_know_is_skipped_and_a_repeated_one_kept_once() {
        assertEquals(
            listOf(RowPart.Title, RowPart.Arrow),
            RowPart.decode(listOf("Title", "Sparkline", "Arrow", "Title")),
        )
    }

    @Test
    fun parts_are_added_at_the_end_taken_out_and_moved() {
        val added = SearchDomain.withRowPart(RowPart.ARROW_RELATIVE_TITLE, RowPart.Path, on = true)
        assertEquals(listOf(RowPart.Arrow, RowPart.RelativePriority, RowPart.Title, RowPart.Path), added)
        assertEquals(added, SearchDomain.withRowPart(added, RowPart.Path, on = true), "a part is in the row once")
        assertEquals(RowPart.ARROW_RELATIVE_TITLE, SearchDomain.withRowPart(added, RowPart.Path, on = false))
        assertEquals(
            listOf(RowPart.Path, RowPart.Arrow, RowPart.RelativePriority, RowPart.Title),
            SearchDomain.movedRowPart(added, from = 3, to = 0),
        )
        assertEquals(added, SearchDomain.movedRowPart(added, from = 9, to = 0), "nothing at that place: unchanged")
    }

    @Test
    fun it_is_a_display_setting_of_every_row_on_only_when_a_layout_is_given() {
        assertEquals(SettingRole.Display, SearchDomain.roleOf(Setting.RowLayout))
        // User 2026-11-29 (*"Why only tasks?"*): every row's, each drawing the parts it has.
        assertEquals(null, Setting.RowLayout.section)
        assertTrue(RowPart.Path.tasksOnly && !RowPart.Id.tasksOnly && !RowPart.CategoryGiven.tasksOnly && !RowPart.AddedIn.tasksOnly)
        // Stored under its name of before: a layout written by an older build reads the same.
        val stored = SearchDomain.Config(rowLayout = listOf(RowPart.Id, RowPart.Title)).encode()
        assertTrue("\"taskRowLayout\"" in stored, stored)
        assertEquals(listOf(RowPart.Id, RowPart.Title), SearchDomain.Config.decode(stored)!!.rowLayout)
        assertTrue(Setting.RowLayout !in SearchDomain.activeSettings(SearchDomain.Config()))
        assertTrue(Setting.RowLayout in SearchDomain.activeSettings(SearchDomain.Config(rowLayout = listOf(RowPart.Title))))
    }
}
