package org.example.project.scheduler.platform

import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.example.project.scheduler.persistence.stateDirectory
import org.example.project.scheduler.sync.startOfflineRequested

/**
 * Opens the app again once the sleep it closed for is over: one task given to Windows' Task Scheduler, which runs it once —
 * when the computer wakes, if it was asleep — and then removes it. Only for an installed app, which has a program to start: a
 * development run leaves nothing behind it.
 */
object DesktopReopen {
    private const val TASK = "OmniApp after sleep"
    private const val STATE_DIR = "--state-dir="
    private const val OFFLINE = "--offline"
    private const val AFTER_SLEEP = "--after-sleep"
    private const val SOONEST_MILLIS = 60_000L

    private val program: String? get() = System.getProperty("jpackage.app-path")

    val possible: Boolean get() = onWindows && program != null

    /**
     * What the task started this with, read before anything else of the app: the same state, as its launcher would have named
     * it. False where this start is not to go on: the app is already open.
     */
    fun begin(arguments: Array<String>): Boolean {
        arguments.firstOrNull { it.startsWith(STATE_DIR) }?.let { System.setProperty("omniapp.stateDir", it.removePrefix(STATE_DIR)) }
        if (OFFLINE in arguments) System.setProperty("omniapp.startOffline", "true")
        return AFTER_SLEEP !in arguments || !alreadyOpen()
    }

    private fun alreadyOpen(): Boolean {
        val me = ProcessHandle.current()
        // An installed app may be two processes: what starts it, and itself.
        val mine = setOfNotNull(me.pid(), me.parent().map { it.pid() }.orElse(null))
        return ProcessHandle.allProcesses().anyMatch { it.pid() !in mine && it.info().command().orElse("").equals(program, ignoreCase = true) }
    }

    /** One that would be past — an alarm rings at the hour of sleep itself — is for when this one has had the time to close. */
    fun arm(atMillis: Long) {
        if (!possible) return
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(maxOf(atMillis, System.currentTimeMillis() + SOONEST_MILLIS)), ZoneId.systemDefault())
        val file = File.createTempFile("omniapp-reopen", ".xml")
        val done = runCatching {
            file.writeText(task(program!!, stateDirectory().path, startOfflineRequested(), at), Charsets.UTF_16)
            DesktopTools.run(listOf("schtasks", "/Create", "/TN", TASK, "/XML", file.path, "/F"), minutes = 1)
        }
        file.delete()
        val failure = done.exceptionOrNull()?.message ?: done.getOrNull()?.takeIf { it.exit != 0 }?.lastLine()
        Diagnostics.log(if (failure == null) "opens again at $at" else "will not open again by itself: $failure")
    }

    internal fun task(program: String, stateDir: String, offline: Boolean, at: LocalDateTime): String {
        fun text(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val start = at.truncatedTo(ChronoUnit.SECONDS)
        val seconds = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
        // A backslash before the closing quote would be read as part of a quoted quote.
        val arguments = listOfNotNull("\"$STATE_DIR${stateDir.trimEnd('\\', '/')}\"", OFFLINE.takeIf { offline }, AFTER_SLEEP).joinToString(" ")
        return """
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <RegistrationInfo><Description>Opens OmniApp again at the end of the sleep it closed for.</Description></RegistrationInfo>
              <Triggers><TimeTrigger><StartBoundary>${seconds.format(start)}</StartBoundary><EndBoundary>${seconds.format(start.plusDays(1))}</EndBoundary></TimeTrigger></Triggers>
              <Principals><Principal id="Author"><LogonType>InteractiveToken</LogonType><RunLevel>LeastPrivilege</RunLevel></Principal></Principals>
              <Settings>
                <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
                <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
                <StartWhenAvailable>true</StartWhenAvailable>
                <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
                <DeleteExpiredTaskAfter>PT0S</DeleteExpiredTaskAfter>
                <Priority>5</Priority>
              </Settings>
              <Actions Context="Author"><Exec><Command>${text(program)}</Command><Arguments>${text(arguments)}</Arguments></Exec></Actions>
            </Task>
        """.trimIndent()
    }
}
