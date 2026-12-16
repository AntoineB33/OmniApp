package org.example.project.scheduler.domain

/**
 * User rule 2026-12-16: *"As much information as possible is synced between devices. The user must be able to do
 * anything, so they can see which window is currently open in this account, its position etc..."*
 *
 * **One window of one device, as the account's other devices see it** — a mirror of that device's `window_placement`
 * row ([org.example.project.scheduler.persistence.WindowPlacement]): its position and size, whether it is open,
 * reduced or filled, and its own configuration (a Search window's query, types, filters and added elements; for a row
 * that is no window, what it keeps: the names given to windows, their colours, the global windows, the lateral menu's
 * items…). [id] is `<device tag>/<window or row id>` ([DeviceWindows.idOf]); the device tag is the one the device mints
 * ids with ([org.example.project.scheduler.state.SchedulerState.deviceIdTag]).
 *
 * Authoritative and synced, one row each (`persistence.md` § *State*), and written by ITS device alone: the device's
 * `window_placement` table stays what it draws, and `App` publishes it here ([DeviceWindows.publish]) at the write
 * every placement goes through. Never a History Unit (the layout's own unit is `App`'s `ExternalDelta`), and never
 * applied to another device's screen: another device SHOWS it (the Search window's window rows,
 * [SearchDomain.WindowEntry.device]).
 *
 * [atMillis] is when its device last changed it.
 */
data class DeviceWindow(
    val id: String,
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val visible: Boolean = false,
    val fillWidth: Boolean = false,
    val fillHeight: Boolean = false,
    val minimized: Boolean = false,
    val config: String? = null,
    val atMillis: Long = 0,
) {
    /** The device tag the row belongs to. */
    val device: String get() = id.substringBefore('/')

    /** The window's frame id (or the view row's id) on that device. */
    val window: String get() = id.substringAfter('/', "")

    /** The same window as it stands, without when it was written: what tells a publish that changes nothing. */
    fun sameAs(other: DeviceWindow): Boolean = copy(atMillis = 0) == other.copy(atMillis = 0)
}

object DeviceWindows {
    /**
     * The row each device publishes about itself, not a window: its [config] is its kind
     * ([org.example.project.scheduler.platform.DeviceKind]'s name), [DeviceWindow.atMillis] when it last published.
     */
    const val DEVICE_ROW: String = "@device"

    fun idOf(device: String, window: String): String = "$device/$window"

    /**
     * [rows] with [device]'s own rows replaced by [published]: a row that is the same as before is kept as it was (its
     * date included, so a publish that changes nothing changes nothing); with [whole], a row of [device] that
     * [published] does not name is taken out (a window that closed, a row of a frame id the device no longer has).
     * Another device's rows are never touched. Rows of [published] not of [device] are ignored.
     */
    fun publish(rows: List<DeviceWindow>, device: String, published: List<DeviceWindow>, whole: Boolean): List<DeviceWindow> {
        if (device.isEmpty()) return rows
        val mine = published.filter { it.device == device && it.window.isNotEmpty() }.associateBy { it.id }
        val out = ArrayList<DeviceWindow>(rows.size + mine.size)
        val seen = HashSet<String>()
        for (row in rows) {
            if (row.device != device) {
                out += row
                continue
            }
            val next = mine[row.id]
            when {
                next == null -> if (!whole) out += row
                next.sameAs(row) -> out += row
                else -> out += next
            }
            seen += row.id
        }
        for ((id, row) in mine) if (id !in seen) out += row
        return out
    }

    /** The devices other than [me] that have published rows, each with its own rows. */
    fun peersOf(rows: List<DeviceWindow>, me: String): Map<String, List<DeviceWindow>> =
        rows.filter { it.device != me && it.device.isNotEmpty() }.groupBy { it.device }

    /** What a device row says of its device, for a label: its kind's name, else "device". */
    fun deviceLabel(rows: List<DeviceWindow>, device: String): String {
        val kind = rows.firstOrNull { it.id == idOf(device, DEVICE_ROW) }?.config
        return (kind?.lowercase()?.takeIf { it.isNotBlank() && it != "other" } ?: "device") + " " + device
    }
}
