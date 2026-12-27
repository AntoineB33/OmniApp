package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.NotificationSource
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/default constraints and optimization goals.md` renamed its elements on 2026-12-27 ("high eye-strain", "light eye-strain",
 * "eye rest and moving"): what an account wrote with the names of before means the same.
 */
class FormerElementNamesTest {
    private fun ruled(rules: String): SchedulerState {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Read"))
        return SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules(rules))
    }

    @Test
    fun a_rule_is_read_with_either_names() {
        for (rule in listOf(
            "\"eye rest and moving\" → \"inactivity\"", "\"away from screen and moving\" → \"inactivity\"", "\"5min break\" → \"inactivity\"",
            "\"Read\" → \"high eye-strain\"", "\"Read\" → \"intensive screen tasks\"",
            "mode \"high eye-strain when screen on\" → \"Read\"", "mode \"intensive screen tasks when screen on\" → \"Read\"",
            "mode \"light eye-strain when screen on\" → \"Read\"", "mode \"less intensive screen tasks when screen on\" → \"Read\"",
            "mode \"light eye-strain\" → \"Read\"", "mode \"less intensive screen tasks\" → \"Read\"",
        )) {
            val s = ruled("- $rule")
            assertNull(s.categoryRuleError, rule)
            assertEquals("- $rule", s.userRules.trimEnd(), "kept as it was written")
        }
    }

    @Test
    fun every_former_mode_has_its_name_of_now() {
        assertEquals(
            listOf("high eye-strain when screen on", "light eye-strain when screen on", "light eye-strain"),
            LineModes.FORMER_TITLES.values.map(LineMode::title),
        )
    }

    /** The user's category keeps its title, and is what "light eye-strain" is. */
    @Test
    fun a_category_of_the_former_name_is_still_the_one_the_modes_read() {
        for (title in listOf("light eye-strain", "less intensive screen tasks", "Less intensive screen tasks")) {
            val s = SchedulerReducer.reduce(ruled(""), SchedulerIntent.CreateCategory(title))
            val id = s.categories.single { it.title == title }.id
            val read = s.tasks.values.single { it.title == "Read" }
            val of = s.copy(tasks = s.tasks + (read.id to read.copy(categoryIds = read.categoryIds + id)))
            assertEquals(setOf(read.id), SchedulerDomain.lessIntensiveTasks(of), title)
            if (title == title.lowercase()) {
                assertNull(SchedulerReducer.reduce(of, SchedulerIntent.SetUserRules("- \"light eye-strain\" → \"inactivity\"")).categoryRuleError, title)
            }
        }
    }

    /** What an older build stored: a period's title is the one of now, and a logged notification has its source. */
    @Test
    fun what_was_stored_reads_under_the_names_of_now() {
        val old = TaskPanel("panel/1", null, "Away from screen and moving", 0, 300_000, periodKind = PeriodKinds.BREAK_5MIN)
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty().copy(panels = listOf(old))))!!
        assertEquals("Eye rest and moving", decoded.panels.single { it.id == "panel/1" }.title)
        for (title in listOf("Screen break", "Screen break over", "Eye break", "Eye break over")) assertEquals(NotificationSource.ScreenBreak, NotificationSource.of(title), title)
    }
}
