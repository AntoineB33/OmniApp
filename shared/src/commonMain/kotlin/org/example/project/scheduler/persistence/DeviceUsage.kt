package org.example.project.scheduler.persistence

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/**
 * Optional capability of a platform store: **how much this device's database holds**, what its memory limit manager
 * ([org.example.project.scheduler.sync.DeviceForgetting]) compares with the device's limit. Detected with
 * `store as? DeviceUsageStore`, like [DeclaredAwayStore]; a store without it (web's localStorage) forgets nothing.
 */
interface DeviceUsageStore {
    /** The bytes the database's live pages hold, or null when it cannot be read. */
    fun usedBytes(): Long?
}

/**
 * The bytes SQLite's LIVE pages hold: `(page_count − freelist_count) × page_size`. Never the file's size — SQLite reuses
 * the pages a delete frees instead of shrinking the file, so read off the file the database would look as full after a
 * forget as before it, and forget again (`server-quota.md`: the same reason the server reads its live rows).
 */
fun sqliteLiveBytes(driver: SqlDriver): Long? =
    runCatching {
        fun pragma(name: String): Long =
            driver.executeQuery(null, "PRAGMA $name", { cursor ->
                QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L)
            }, 0).value
        (pragma("page_count") - pragma("freelist_count")) * pragma("page_size")
    }.getOrNull()
