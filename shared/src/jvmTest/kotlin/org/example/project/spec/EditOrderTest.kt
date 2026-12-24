package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md` on the user's edits, read together:
 * - R96–R100: *"Edits from the user (including mode switches) win over what is on the line. The fewest older elements are
 *   changed."* — and its example: `"A → B 100% or C 100%"`, A and B on [1, 2], the user removes B at 1.5: B on
 *   [1, 1.5) ∪ (1.5, 2] and C at 1.5.
 * - R103–R105: *"Where edits contradict each other, directly or through the rules, the newer one wins. An older edit
 *   gives way only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies
 *   again."* `OlderEditAppliesAgainTest` is the block-then-period order; here the period-then-block order.
 * - R78 with the user's reading (2026-12-10: *"Unpinning a block means the new published generated script can remove
 *   it"*): a block the user placed, pinned, outlives every re-plan.
 */
class EditOrderTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val m = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * h

    private fun account(): Pair<SchedulerState, org.example.project.scheduler.model.TaskId> {
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        return state to state.tasks.entries.first { it.value.title == "Work" }.key
    }

    private fun spans(state: SchedulerState, pick: (org.example.project.scheduler.model.TaskPanel) -> Boolean) =
        state.panels.filter(pick).map { (it.startEpochMillis - now) / m to (it.endEpochMillis - now) / m }.sortedBy { it.first }

    @Test
    fun the_requirements_example_the_removed_operand_gives_way_to_the_other_only_where_removed() {
        val (base, _) = account()
        var state = SchedulerReducer.reduce(base, SchedulerIntent.AddPeriodKind("gym"))
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetUserRules("- \"gym\" → \"no screen\" or \"Work\""))
        assertEquals(null, state.categoryRuleError)
        val out =
            UserRules.outputs(
                state,
                listOf(
                    UserRules.Item("gym", now, now + 2 * h, usersEdit = true),
                    // The user's removal of "no screen" on [30 min, 60 min] ("x -> no B").
                    UserRules.Item("no screen", now + 30 * m, now + 60 * m, usersEdit = true, present = false),
                ),
                now, now + day, DynamicPeriods.MODE_AT_SCREEN,
            )
        val noScreen = out.periods.filter { it.kind == PeriodKinds.NO_SCREEN }.map { (it.startMillis - now) / m to (it.endMillis - now) / m }
        // (Work required at 100 %: nobody else may be there — `UserRules.Outputs.periods`)
        val work = out.periods.filter { it.only != null }.map { (it.startMillis - now) / m to (it.endMillis - now) / m }
        // B everywhere but where it was removed (the fewest older elements changed), C only there.
        assertEquals(listOf(0L to 30L, 60L to 120L), noScreen.sortedBy { it.first })
        assertEquals(listOf(30L to 60L), work)
    }

    @Test
    fun a_period_cut_by_a_newer_block_applies_again_when_the_block_is_taken_back() {
        var (state, work) = account()
        state = state.copy(focusedWindow = org.example.project.scheduler.state.HistoryWindow.Calendar)
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, now + 2 * h, now + 4 * h))
        fun periods(s: SchedulerState) = spans(s) { it.isRestrictivePeriod && it.restrictiveKind == PeriodKinds.NO_SCREEN }
        val before = periods(state)
        // Newer: a block of a task refusing "no screen", over the period's middle hour.
        val withBlock = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", now + 150 * m, now + 210 * m, PanelPins(existence = true)))
        assertEquals(listOf(150L to 210L), spans(withBlock) { it.taskId == work }, "the newer block did not win")
        val cut = periods(withBlock)
        assertTrue(cut.none { (a, b) -> a < 210 && 150 < b }, "the older period still lies under the newer block: $cut")
        // The fewest older elements changed: the period kept everywhere the block is not.
        assertEquals(listOf(120L to 150L, 210L to 240L), cut)
        // The contradiction gone (the block taken back), the older period applies again over all of its span.
        val back = SchedulerReducer.reduce(withBlock, SchedulerIntent.Undo)
        assertEquals(before, periods(back))
    }

    @Test
    fun a_pinned_block_the_user_placed_outlives_a_replan() {
        val (base, work) = account()
        val placed = SchedulerReducer.reduce(base, SchedulerIntent.AddTaskPanel(work, "Work", now + 2 * h, now + 3 * h, PanelPins(existence = true)))
        SchedulerReducer.scheduleHorizonEndMillis = { it + day }
        val replanned =
            try {
                SchedulerReducer.reduce(placed, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + day))
            } finally {
                SchedulerReducer.releaseEngineSeams()
            }
        assertTrue(
            replanned.panels.any { it.taskId == work && SchedulerDomain.isUsersEdit(it) && it.startEpochMillis == now + 2 * h && it.endEpochMillis == now + 3 * h },
            "the re-plan removed the user's pinned block",
        )
    }
}
