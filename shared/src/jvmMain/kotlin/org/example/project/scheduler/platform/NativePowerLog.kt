package org.example.project.scheduler.platform

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.Wevtapi
import com.sun.jna.platform.win32.WevtapiUtil
import com.sun.jna.platform.win32.Winevt
import com.sun.jna.ptr.IntByReference

/**
 * **The System event log's power history read in-process** (Windows Event Log API, `wevtapi.dll`, through JNA) — the
 * same query [WindowsPowerLog.script] asks `powershell` for, answered as the same lines, so [WindowsPowerLog.transitions]
 * reads both and nothing about which events mean what is written twice.
 *
 * Why (R86, 2026-12-11): a launch's walk through the stretch the app was closed waits for this device's lock history
 * ([org.example.project.scheduler.engine.SchedulerEngine]'s catch-up), and the `powershell` launch answered 3.3–5 s
 * after the engine started on the release machine — the instantaneous scheduler's first script waited all that time.
 * Read here it is a few milliseconds.
 *
 * Returns **null** wherever the API cannot answer as the script would (not Windows, no `wevtapi.dll`, a query or a
 * render that fails): the caller then asks `powershell` as before. An empty match is an answer (`OK` and no event).
 */
internal object NativePowerLog {
    private val utc = java.time.format.DateTimeFormatter.ISO_INSTANT

    fun lines(maxEvents: Int, sinceMillis: Long?, untilMillis: Long?): List<String>? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
        return runCatching {
            val out = ArrayList<String>()
            fun time(op: String, millis: Long) = "@SystemTime$op'${utc.format(java.time.Instant.ofEpochMilli(millis))}'"
            for ((provider, ids) in WindowsPowerLog.PROVIDERS) {
                if (sinceMillis == null || untilMillis == null) {
                    out += read(provider, ids, null, maxEvents) ?: return@runCatching null
                } else {
                    // As `Get-WinEvent -FilterHashtable @{ StartTime; EndTime }`: both ends included.
                    out += read(provider, ids, "${time(">=", sinceMillis)} and ${time("<=", untilMillis)}", maxEvents) ?: return@runCatching null
                    out += read(provider, ids, time("<=", sinceMillis), WindowsPowerLog.PRIOR_EVENTS) ?: return@runCatching null
                }
            }
            listOf("OK") + out
        }.getOrNull()
    }

    /** The newest [max] events of [provider] with one of [ids] (and inside [timeFilter]), as `<millis>,<id>[,<bytes>]`. */
    private fun read(provider: String, ids: List<Int>, timeFilter: String?, max: Int): List<String>? {
        val idFilter = ids.joinToString(" or ") { "EventID=$it" }
        val query =
            "*[System[Provider[@Name='$provider'] and ($idFilter)" + (timeFilter?.let { " and TimeCreated[$it]" } ?: "") + "]]"
        val api = Wevtapi.INSTANCE
        // Newest first, as `Get-WinEvent -MaxEvents` keeps the newest.
        val results = api.EvtQuery(null, "System", query, Winevt.EVT_QUERY_FLAGS.EvtQueryChannelPath or Winevt.EVT_QUERY_FLAGS.EvtQueryReverseDirection)
            ?: return null
        try {
            val out = ArrayList<String>()
            val batch = arrayOfNulls<Winevt.EVT_HANDLE>(64)
            val returned = IntByReference()
            while (out.size < max) {
                if (!api.EvtNext(results, minOf(batch.size, max - out.size), batch, 2_000, 0, returned)) {
                    return if (Kernel32.INSTANCE.GetLastError() == WinError.ERROR_NO_MORE_ITEMS) out else null
                }
                for (i in 0 until returned.value) {
                    val event = batch[i] ?: continue
                    try {
                        val xml = WevtapiUtil.EvtRender(null, event, Winevt.EVT_RENDER_FLAGS.EvtRenderEventXml, IntByReference()).getWideString(0)
                        out += line(xml) ?: return null
                    } finally {
                        api.EvtClose(event)
                    }
                }
            }
            return out
        } finally {
            api.EvtClose(results)
        }
    }

    private val eventId = Regex("<EventID(?:\\s[^>]*)?>(\\d+)</EventID>")
    private val created = Regex("<TimeCreated SystemTime='([^']+)'")
    private val binary = Regex("<Binary>([0-9A-Fa-f]+)</Binary>")

    /**
     * One event as the script prints it. A `6008` carries the bytes of its binary data (the `SYSTEMTIME` of the power
     * loss, [WindowsPowerLog.powerLossMillis]) as decimal bytes, as the script's `Properties[last]` prints them.
     */
    internal fun line(xml: String): String? {
        val id = eventId.find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val millis = created.find(xml)?.groupValues?.get(1)?.let { java.time.Instant.parse(it).toEpochMilli() } ?: return null
        if (id != 6008) return "$millis,$id"
        val hex = binary.find(xml)?.groupValues?.get(1)?.takeIf { it.length >= 32 } ?: return "$millis,$id"
        return "$millis,$id," + (0 until 16).joinToString(" ") { hex.substring(2 * it, 2 * it + 2).toInt(16).toString() }
    }
}
