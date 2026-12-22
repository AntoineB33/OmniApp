package org.example.project.scheduler.persistence

/**
 * From [sinceMillis] on, this device was logged to [accountId], until the next entry of the log
 * (`docs/scheduler/scheduler_requirements.md`: *"A device is associated with the account at t if there exist $t_a$
 * such that the device was logged to the account at $t_a > t$ and there is no $t_b$ such that the device was logged to
 * another account at $t_b$ and $t < t_b < t_a$."*). The app is always in an account (a guest is one), so at every
 * instant the device is associated with the account of the entry in force there — and before the first entry, with
 * the first entry's account.
 */
data class DeviceAccountEntry(val sinceMillis: Long, val accountId: String)

/**
 * Optional capability of a platform store: the DEVICE-level, LOCAL-ONLY log of the accounts this device was logged
 * to ([DeviceAccountEntry]). Written by the store itself whenever [SyncMetaStore.saveSyncMeta] changes the account,
 * so no caller can switch accounts without it. Detected with `store as? DeviceAccountLogStore`; a store without it
 * (web) knows only the account signed in now, which then covers the whole past.
 */
interface DeviceAccountLogStore {
    /** The log, oldest first. Empty before the device had any account. */
    fun loadDeviceAccountLog(): List<DeviceAccountEntry>

    /** This device is on [accountId] from now on, where it was not already: "" is the device's own data, in no server account. */
    fun logDeviceAccount(accountId: String)
}
