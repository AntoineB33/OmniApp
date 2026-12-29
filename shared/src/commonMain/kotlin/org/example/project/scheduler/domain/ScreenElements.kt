package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord

/**
 * **Where the devices of the account had their screen on, as the calendar shows it** (`docs/scheduler/default constraints and
 * optimization goals.md`): *"When a device of the account has the screen on → "screen on" (but can be edited later by the user)"*, *"When a
 * computer of the account has the screen on → "computer""*, and the same of a phone. Said of what IS there and never of what is not: a
 * stretch where nothing is known of a device has no element of it, and neither has anything ahead of the line.
 *
 * Derived for the display and never stored; the user's word on it is a period of theirs ("screen on", or a removal's "x -> no screen
 * on"), which the breaks behind the chip read too ([ScreenOnEdits]).
 */
object ScreenElements {
    /**
     * The stretches of each of [PeriodKinds.DEVICE_KINDS] over `[sinceMillis, untilMillis)`, less those a period of [panels] already
     * says ([stated]: they are drawn as the user's) or refuses. This device is read off its OS record ([ownLocked], as
     * [DeviceAssociation.layerLocked] takes it), or off its own sessions where the OS tells nothing; the others off [rows].
     */
    fun regions(
        ownLayer: SchedulerDomain.ActivityLayer,
        ownLocked: List<TaskTimeRange>?,
        ownScanned: Boolean,
        ownAssociated: List<TaskTimeRange>,
        rows: List<ActiveSessionRecord>,
        ownDeviceId: String,
        panels: List<TaskPanel>,
        sinceMillis: Long,
        untilMillis: Long,
    ): Map<String, List<TaskTimeRange>> {
        if (untilMillis <= sinceMillis) return emptyMap()
        val on =
            SchedulerDomain.ActivityLayer.entries.associateWith { layer ->
                // (its record not read yet: nothing is known of this device, which is not to say it was on)
                if (layer == ownLayer && !ownScanned) return@associateWith emptyList()
                val locked =
                    DeviceAssociation.layerLocked(
                        layer, ownLayer, ownLocked, ownScanned, ownAssociated, rows,
                        ownDeviceId = if (ownLocked == null) "" else ownDeviceId, sinceMillis, untilMillis,
                    )
                SchedulerDomain.knownUnlockedRegions(locked, sinceMillis, untilMillis)
            }
        val said = ScreenOnEdits.of(panels)
        val window = listOf(TaskTimeRange(sinceMillis, untilMillis))
        val anyOn = SchedulerDomain.mergeOccupied(on.values.flatten())
        val screenOn = SchedulerDomain.subtractRegions(window, ScreenOnEdits.away(SchedulerDomain.subtractRegions(window, anyOn), rows, said, sinceMillis, untilMillis))
        // Where the user says none of a kind was on: the one said last wins, "screen on" said over it included.
        fun off(which: (ScreenOnEdits.Said) -> Boolean) =
            said.fold(emptyList<TaskTimeRange>()) { none, it ->
                val span = listOf(TaskTimeRange(it.startMillis, it.endMillis))
                if (it.on) SchedulerDomain.subtractRegions(none, span) else if (which(it)) SchedulerDomain.mergeOccupied(none + span) else none
            }
        fun of(kind: String, regions: List<TaskTimeRange>, off: List<TaskTimeRange>): Pair<String, List<TaskTimeRange>> {
            val stated =
                panels.filter { it.endEpochMillis > it.startEpochMillis && (it.restrictiveKind == kind || PeriodKinds.refusedPeriodOf(it.restrictiveKind) == kind) }
                    .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
            return kind to SchedulerDomain.subtractRegions(SchedulerDomain.mergeOccupied(regions), SchedulerDomain.mergeOccupied(stated + off)).filter { it.endEpochMillis > it.startEpochMillis }
        }
        return mapOf(
            of(PeriodKinds.SCREEN_ON, screenOn, emptyList()),
            of(PeriodKinds.COMPUTER, on.getValue(SchedulerDomain.ActivityLayer.NoComputerUnlocked), off { it.computer }),
            of(PeriodKinds.PHONE, on.getValue(SchedulerDomain.ActivityLayer.NoPhoneUnlocked), off { it.phone }),
        )
    }
}
