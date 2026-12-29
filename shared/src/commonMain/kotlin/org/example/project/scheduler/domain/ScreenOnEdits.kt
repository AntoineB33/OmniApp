package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord

/**
 * *"When a device of the account has the screen on → "screen on" (but can be edited later by the user)"*
 * (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-27): what the user says, on the calendar, of the screens BEHIND
 * the chip wins over what the devices recorded ([away]). What the modes asked of the chip there is read from it ([LineModes.passed]), so
 * the breaks behind the chip are walked again.
 *
 * - "screen on" ([PeriodKinds.SCREEN_ON]): one was on, whatever the devices say.
 * - "x -> no screen on" (a removal of it), and an older build's "no screen": none was.
 * - "no computer unlocked", "not on a computer", and the same of the phone: none of that kind was; the other kind is as it was recorded.
 *
 * The one said last wins. Only what was behind the chip when it was said ([TaskPanel.statedAtMillis]) is "later": a period laid ahead
 * is a plan, and the screens are what they turn out to be. At the chip itself the devices alone are read.
 */
object ScreenOnEdits {

    /** The user says over `[startMillis, endMillis)` that a screen was [on], or that none of a kind was ([computer], [phone]). */
    data class Said(val startMillis: Long, val endMillis: Long, val on: Boolean, val computer: Boolean, val phone: Boolean)

    /** What the user said of the screens on [panels], in the order they said it. */
    fun of(panels: List<TaskPanel>): List<Said> =
        panels.filter { it.restrictiveKind in KINDS && it.statedAtMillis != null && SchedulerDomain.isUserPlaced(it) && SchedulerDomain.isPinnedByUser(it) }
            .sortedWith(compareBy({ it.statedAtMillis }, { it.tmLevel }))
            .mapNotNull { p ->
                val end = minOf(p.endEpochMillis, p.statedAtMillis!!)
                val kind = p.restrictiveKind
                if (end <= p.startEpochMillis) null
                else Said(
                    p.startEpochMillis, end, on = kind == PeriodKinds.SCREEN_ON,
                    computer = kind in NONE_ON || kind == PeriodKinds.NO_COMPUTER_UNLOCKED || kind == PeriodKinds.NOT_ON_A_COMPUTER,
                    phone = kind in NONE_ON || kind == PeriodKinds.NO_PHONE_UNLOCKED || kind == PeriodKinds.NOT_ON_A_PHONE,
                )
            }

    private val NONE_ON = setOf(PeriodKinds.NO_SCREEN, PeriodKinds.noPeriodKind(PeriodKinds.SCREEN_ON))
    private val KINDS = PeriodKinds.LAYER_KINDS + NONE_ON + PeriodKinds.SCREEN_ON

    /**
     * Where every screen of the account was off over `[sinceMillis, untilMillis)`: [recorded]
     * ([DeviceAssociation.awayStretches] of [rows]) as [said] corrects it.
     */
    fun away(recorded: List<TaskTimeRange>, rows: List<ActiveSessionRecord>, said: List<Said>, sinceMillis: Long, untilMillis: Long): List<TaskTimeRange> {
        val window = listOf(TaskTimeRange(sinceMillis, untilMillis))
        val here = said.filter { it.startMillis < untilMillis && it.endMillis > sinceMillis }
        if (here.isEmpty() || untilMillis <= sinceMillis) return recorded
        var on = emptyList<TaskTimeRange>()
        var noComputer = emptyList<TaskTimeRange>()
        var noPhone = emptyList<TaskTimeRange>()
        for (s in here) {
            val span = SchedulerDomain.intersectRegions(listOf(TaskTimeRange(s.startMillis, s.endMillis)), window)
            if (s.on) {
                on = SchedulerDomain.mergeOccupied(on + span)
                noComputer = SchedulerDomain.subtractRegions(noComputer, span)
                noPhone = SchedulerDomain.subtractRegions(noPhone, span)
            } else {
                on = SchedulerDomain.subtractRegions(on, span)
                if (s.computer) noComputer = SchedulerDomain.mergeOccupied(noComputer + span)
                if (s.phone) noPhone = SchedulerDomain.mergeOccupied(noPhone + span)
            }
        }
        fun lit(layer: SchedulerDomain.ActivityLayer) =
            SchedulerDomain.mergeOccupied(rows.filter { DeviceAssociation.layerOfKind(it.kind) == layer && it.endMillis > it.startMillis }.map { TaskTimeRange(it.startMillis, it.endMillis) })
        val off =
            SchedulerDomain.intersectRegions(noComputer, noPhone) +
                SchedulerDomain.subtractRegions(noComputer, lit(SchedulerDomain.ActivityLayer.NoPhoneUnlocked)) +
                SchedulerDomain.subtractRegions(noPhone, lit(SchedulerDomain.ActivityLayer.NoComputerUnlocked))
        return SchedulerDomain.subtractRegions(SchedulerDomain.mergeOccupied(recorded + off), on).filter { it.endEpochMillis > it.startEpochMillis }
    }
}
