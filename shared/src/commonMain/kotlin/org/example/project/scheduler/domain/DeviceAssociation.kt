package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.DeviceAccountEntry
import org.example.project.scheduler.platform.DeviceSleepGap

/**
 * **Which device counts for which account, and when** (`docs/scheduler/scheduler_requirements.md`, 2026-12-19):
 *
 * > If the app looks at the records of locks and unlocks of the device, and for each period no device associated with
 * > the account at that time was unlocked, there is a no "exhausting the eyes" period.
 * > A device is associated with the account at t if there exist $t_a$ such that the device was logged to the account at
 * > $t_a > t$ and there is no $t_b$ such that the device was logged to another account at $t_b$ and $t < t_b < t_a$.
 *
 * The app is always in an account (a guest is one), so the first account a device is logged to after `t` is the one it
 * is logged to at `t` — or, before the device's first account, that first account. The device's activity rows (its
 * app sessions and the unlocked stretches its OS recorded, [osUnlockDeviceId]) are pushed to an account only where the
 * device was associated with it ([ownRowsFor]); the account's pauses are the complement of what its devices pushed.
 */
object DeviceAssociation {

    /**
     * The device id the stretches this device's OS recorded as unlocked are kept under: beside its app sessions, never
     * mixed with them — the app's own rows also say when the app ran (the line's walk over a stretch it did not run in
     * reads them), which an OS record does not.
     */
    fun osUnlockDeviceId(deviceId: String): String = deviceId + OS_UNLOCK_SUFFIX

    /** The device a row of [deviceId] belongs to: an OS record's is the device that recorded it. */
    fun deviceOf(deviceId: String): String = deviceId.removeSuffix(OS_UNLOCK_SUFFIX).removeSuffix(ACTIONS_SUFFIX)

    private const val OS_UNLOCK_SUFFIX = "/os"

    /**
     * **Where the line went in the user's mode "rest"** over `[sinceMillis, untilMillis]`, by the account's rows [counted]:
     *
     *  - *"for each period no device associated with the account at that time was unlocked, there is a no "exhausting the eyes"
     *    period"*;
     *  - *"when the app wakes up, the now line almost instantly catch up by advancing rapidly in mode "rest""*: a stretch the app
     *    was asleep or closed is one too, the device unlocked or not. A device's app sessions say when it ran there with the
     *    device unlocked, so its OS record counts only before the first of them: the app never ran there yet, and only looks at
     *    the record.
     *
     * Not a stretch the window starts inside when nothing is known before it.
     */
    fun awayStretches(counted: List<ActiveSessionRecord>, sinceMillis: Long, untilMillis: Long): List<TaskTimeRange> {
        if (counted.isEmpty()) return emptyList()
        val firstRun = HashMap<String, Long>()
        for (r in counted) if (!r.deviceId.endsWith(OS_UNLOCK_SUFFIX)) firstRun[r.deviceId] = minOf(firstRun[r.deviceId] ?: Long.MAX_VALUE, r.startMillis)
        val awake = counted.mapNotNull { r ->
            val end = if (r.deviceId.endsWith(OS_UNLOCK_SUFFIX)) minOf(r.endMillis, firstRun[deviceOf(r.deviceId)] ?: Long.MAX_VALUE) else r.endMillis
            TaskTimeRange(r.startMillis, end).takeIf { end >= r.startMillis }
        }
        val knownBefore = awake.any { it.endEpochMillis <= sinceMillis }
        return SchedulerDomain.derivePauses(awake, sinceMillis, untilMillis).filter { it.startEpochMillis > sinceMillis || knownBefore }
    }

    /** The device id a device's "user actions" are kept under ([UserActions]). */
    fun actionsDeviceId(deviceId: String): String = deviceId + ACTIONS_SUFFIX

    /** Whether a row of [deviceId] is one of [UserActions], not a stretch of activity. */
    fun isActions(deviceId: String): Boolean = deviceId.endsWith(ACTIONS_SUFFIX)

    private const val ACTIONS_SUFFIX = "/act"

    /**
     * Where this device was associated with [accountId], as half-open stretches; the first and last are open
     * (`Long.MIN_VALUE`, `Long.MAX_VALUE`). An empty [log] (a store that keeps none) is the account signed in now over the
     * whole time.
     */
    fun associatedStretches(log: List<DeviceAccountEntry>, accountId: String): List<TaskTimeRange> {
        if (log.isEmpty()) return listOf(TaskTimeRange(Long.MIN_VALUE, Long.MAX_VALUE))
        val sorted = log.sortedBy { it.sinceMillis }
        val out = ArrayList<TaskTimeRange>()
        for ((i, e) in sorted.withIndex()) {
            if (e.accountId != accountId) continue
            val from = if (i == 0) Long.MIN_VALUE else e.sinceMillis
            val to = sorted.getOrNull(i + 1)?.sinceMillis ?: Long.MAX_VALUE
            if (to <= from) continue
            val last = out.lastOrNull()
            if (last != null && last.endEpochMillis == from) out[out.size - 1] = TaskTimeRange(last.startEpochMillis, to)
            else out += TaskTimeRange(from, to)
        }
        return out
    }

    /**
     * This device's rows ([deviceId]'s app sessions, its OS records, its user actions) as far as they fall where it was associated with
     * [accountId]: a row inside such a stretch as it is, one across its edge cut there. Peers' rows are left out.
     */
    fun ownRowsFor(
        records: List<ActiveSessionRecord>,
        deviceId: String,
        log: List<DeviceAccountEntry>,
        accountId: String,
    ): List<ActiveSessionRecord> {
        val stretches = associatedStretches(log, accountId)
        return records.filter { deviceOf(it.deviceId) == deviceId }.flatMap { r ->
            stretches.mapNotNull { s ->
                val a = maxOf(r.startMillis, s.startEpochMillis)
                val b = minOf(r.endMillis, s.endEpochMillis)
                when {
                    b < a || (b == a && r.endMillis > r.startMillis) -> null
                    a == r.startMillis && b == r.endMillis -> r
                    else -> r.copy(startMillis = a, endMillis = b)
                }
            }
        }
    }

    /**
     * The rows the account's pauses are derived from on this device: this device's own as far as it was associated with
     * [accountId] ([ownRowsFor]), and every peer's row the account's reconcile pulled.
     */
    fun rowsForAccount(
        records: List<ActiveSessionRecord>,
        deviceId: String,
        log: List<DeviceAccountEntry>,
        accountId: String?,
    ): List<ActiveSessionRecord> {
        if (accountId == null) return records
        return records.filter { deviceOf(it.deviceId) != deviceId } + ownRowsFor(records, deviceId, log, accountId)
    }

    /** The layer a row of device kind [kind] speaks for: a phone's, else a computer's (`layerForDeviceKind`). */
    fun layerOfKind(kind: String): SchedulerDomain.ActivityLayer =
        if (kind.equals("phone", ignoreCase = true)) SchedulerDomain.ActivityLayer.NoPhoneUnlocked
        else SchedulerDomain.ActivityLayer.NoComputerUnlocked

    /**
     * **What one of the calendar's two layers reads as LOCKED over `[sinceMillis, untilMillis]`** (`docs/scheduler/
     * scheduler_requirements.md`: *"Each device recorded to have been using this account is associated with a period, to
     * show in the timeline which was unlocked and when"*; the user, 2026-09-12: the two layers answer which devices were
     * unlocked). The layer is every device of its kind associated with the account: this device by its OS record
     * ([ownLocked], `null` when it cannot be asked) where it was associated ([ownAssociated]), every other device by the
     * rows the account holds of it ([rows]: its app sessions and its OS record, each unlocked time).
     *
     * `null` — nothing can tell, so the layer hatches the whole window — only where no device of the kind left a row and
     * this device is not of the kind or cannot be asked. This device of the kind and its record not read yet: nothing is
     * known locked (`emptyList`), as before.
     */
    fun layerLocked(
        layer: SchedulerDomain.ActivityLayer,
        ownLayer: SchedulerDomain.ActivityLayer,
        ownLocked: List<TaskTimeRange>?,
        ownScanned: Boolean,
        ownAssociated: List<TaskTimeRange>,
        rows: List<ActiveSessionRecord>,
        ownDeviceId: String,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange>? {
        if (layer == ownLayer && !ownScanned) return emptyList()
        val window = listOf(TaskTimeRange(sinceMillis, untilMillis))
        val peers = rows.filter { deviceOf(it.deviceId) != ownDeviceId && layerOfKind(it.kind) == layer && it.endMillis >= it.startMillis }
        val ownUnlocked =
            if (layer != ownLayer || ownLocked == null) null
            else SchedulerDomain.intersectRegions(
                SchedulerDomain.knownUnlockedRegions(ownLocked, sinceMillis, untilMillis),
                ownAssociated,
            )
        if (ownUnlocked == null && peers.isEmpty()) return if (layer == ownLayer && ownLocked != null) window else null
        val unlocked = SchedulerDomain.mergeOccupied(
            ownUnlocked.orEmpty() + SchedulerDomain.intersectRegions(peers.map { TaskTimeRange(it.startMillis, it.endMillis) }, window),
        )
        return SchedulerDomain.subtractRegions(window, unlocked).filter { it.endEpochMillis > it.startEpochMillis }
    }

    /**
     * The stretches of `[sinceMillis, untilMillis)` the OS recorded this device unlocked: the complement of [locked]
     * (`deviceLockedIntervals`, whose null — the platform cannot tell — the caller keeps as "nothing recorded").
     */
    fun unlockedStretches(locked: List<DeviceSleepGap>, sinceMillis: Long, untilMillis: Long): List<TaskTimeRange> {
        if (untilMillis <= sinceMillis) return emptyList()
        val out = ArrayList<TaskTimeRange>()
        var at = sinceMillis
        for (l in locked.sortedBy { it.startMillis }) {
            val a = maxOf(l.startMillis, sinceMillis)
            val b = minOf(l.endMillis, untilMillis)
            if (b <= a) continue
            if (a > at) out += TaskTimeRange(at, a)
            at = maxOf(at, b)
        }
        if (at < untilMillis) out += TaskTimeRange(at, untilMillis)
        return out
    }
}
